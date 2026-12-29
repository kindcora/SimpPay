package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.CelebrationConfig;
import org.simpmc.simppay.database.entities.NetworkCounter;
import org.simpmc.simppay.hook.AuthGuardHook;
import org.simpmc.simppay.util.BoundedConcurrentSet;
import org.simpmc.simppay.util.IpSecurityUtil;
import org.simpmc.simppay.util.MessageUtil;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Handles Big Donor Celebrations (zero-damage cosmetic fireworks, Title, interactive clickable
 * {@code [👏 Cảm ơn]} button with anti-self/anti-IP-alt cap) and persistent rolling Community Donation Goals.
 */
public class CelebrationService implements Listener {
    public static final String GOAL_COUNTER_KEY = "community_goal_progress_vnd";
    private static final String COSMETIC_FIREWORK_META = "simppay_cosmetic_fw";
    private static final int MAX_THANK_SESSIONS = 200;
    private static final String TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record GoalProgress(
            boolean enabled,
            long currentVnd,
            long targetVnd,
            long remainingVnd,
            double percent,
            int triggersCompletedNow
    ) {
        public static final GoalProgress DISABLED = new GoalProgress(false, 0L, 0L, 0L, 0.0, 0);
    }

    public record ThankResult(
            boolean accepted,
            String donorName,
            UUID donorUuid,
            long thankerCoins,
            long donorCoins,
            List<String> thankerCommands,
            String message
    ) {
        public static ThankResult fail(String msg) {
            return new ThankResult(false, null, null, 0L, 0L, List.of(), msg);
        }
    }

    private static final class ThankSession {
        final String token;
        final UUID donorUuid;
        final String donorName;
        final long amountVnd;
        final long expiresAtMillis;
        final int maxRewards;
        final Set<UUID> thankedPlayers = ConcurrentHashMap.newKeySet();
        final Set<String> thankedIpHashes = ConcurrentHashMap.newKeySet();
        final AtomicInteger rewardCount = new AtomicInteger(0);

        ThankSession(String token, UUID donorUuid, String donorName, long amountVnd, long expiresAtMillis, int maxRewards) {
            this.token = token;
            this.donorUuid = donorUuid;
            this.donorName = donorName;
            this.amountVnd = amountVnd;
            this.expiresAtMillis = expiresAtMillis;
            this.maxRewards = maxRewards;
        }
    }

    private final Dao<NetworkCounter, String> counterDao;
    private final Supplier<CelebrationConfig> configSupplier;
    private final ConcurrentHashMap<String, ThankSession> thankSessions = new ConcurrentHashMap<>();
    private final BoundedConcurrentSet<UUID> recordedGoalPayments = new BoundedConcurrentSet<>(20_000);
    private final Object goalLock = new Object();
    private volatile long cachedGoalProgressVnd = 0L;
    private volatile BossBar goalBossBar;

    public CelebrationService(Dao<NetworkCounter, String> counterDao) {
        this(counterDao, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(CelebrationConfig.class)
                : null);
    }

    public CelebrationService(Dao<NetworkCounter, String> counterDao, Supplier<CelebrationConfig> configSupplier) {
        this.counterDao = counterDao;
        this.configSupplier = configSupplier;
    }

    public void init(SPPlugin plugin) {
        if (plugin != null && plugin.getServer() != null) {
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            plugin.getFoliaLib().getScheduler().runAsync(task -> {
                loadGoalProgressFromDb();
                syncBossBar(plugin);
            });
        }
    }

    public void reload() {
        SPPlugin plugin = SPPlugin.getInstance();
        loadGoalProgressFromDb();
        if (plugin != null) {
            syncBossBar(plugin);
        }
    }

    public void shutdown() {
        thankSessions.clear();
        BossBar bar = goalBossBar;
        goalBossBar = null;
        if (bar != null && Bukkit.getServer() != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bar);
            }
        }
    }

    public CelebrationConfig getConfig() {
        return configSupplier != null ? configSupplier.get() : null;
    }

    public GoalProgress getCachedGoalProgress() {
        CelebrationConfig cfg = getConfig();
        if (cfg == null || !cfg.communityGoalEnabled || cfg.communityGoalTargetVnd <= 0L) {
            return GoalProgress.DISABLED;
        }
        long current = Math.max(0L, cachedGoalProgressVnd);
        long target = cfg.communityGoalTargetVnd;
        long remaining = Math.max(0L, target - current);
        double pct = Math.min(100.0, (current * 100.0) / target);
        return new GoalProgress(true, current, target, remaining, pct, 0);
    }

    public void loadGoalProgressFromDb() {
        if (counterDao == null) {
            return;
        }
        synchronized (goalLock) {
            try {
                NetworkCounter row = counterDao.queryForId(GOAL_COUNTER_KEY);
                cachedGoalProgressVnd = row != null ? Math.max(0L, row.getCounterValue()) : 0L;
            } catch (SQLException e) {
                e.printStackTrace();
            }
        }
    }

    /**
     * Records a completed real-money deposit into the persistent rolling Community Donation Goal.
     * Preserves overflow across goal completions and is strictly idempotent by {@code paymentId}.
     */
    public GoalProgress recordDepositForCommunityGoal(UUID paymentId, long amountVnd) {
        CelebrationConfig cfg = getConfig();
        if (cfg == null || !cfg.communityGoalEnabled || cfg.communityGoalTargetVnd <= 0L || amountVnd <= 0L) {
            return GoalProgress.DISABLED;
        }
        if (paymentId != null && !recordedGoalPayments.add(paymentId)) {
            return getCachedGoalProgress();
        }

        long target = cfg.communityGoalTargetVnd;
        long newProgress;
        int completions = 0;

        synchronized (goalLock) {
            long current = cachedGoalProgressVnd;
            if (counterDao != null) {
                try {
                    NetworkCounter row = counterDao.queryForId(GOAL_COUNTER_KEY);
                    if (row != null) {
                        current = Math.max(0L, row.getCounterValue());
                    }
                } catch (SQLException e) {
                    e.printStackTrace();
                }
            }
            newProgress = current + amountVnd;
            while (newProgress >= target) {
                newProgress -= target;
                completions++;
            }
            cachedGoalProgressVnd = newProgress;
            if (counterDao != null) {
                try {
                    counterDao.createOrUpdate(new NetworkCounter(GOAL_COUNTER_KEY, newProgress));
                } catch (SQLException e) {
                    e.printStackTrace();
                }
            }
        }

        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            syncBossBar(plugin);
            if (completions > 0) {
                dispatchCommunityGoalRewards(plugin, cfg, completions, target);
            }
        }

        long remaining = Math.max(0L, target - newProgress);
        double pct = Math.min(100.0, (newProgress * 100.0) / target);
        return new GoalProgress(true, newProgress, target, remaining, pct, completions);
    }

    private void dispatchCommunityGoalRewards(SPPlugin plugin, CelebrationConfig cfg, int completions, long target) {
        String targetStr = String.format("%,d", target);
        if (Bukkit.getServer() != null) {
            String banner = "<gradient:#F59E0B:#F43F5E><bold>★ MỤC TIÊU CỘNG ĐỒNG ĐÃ CHẠM MỐC "
                    + targetStr + "đ!</bold></gradient> <gray>Cảm ơn toàn thể người chơi đã ủng hộ server!";
            for (Player online : Bukkit.getOnlinePlayers()) {
                MessageUtil.sendMessage(online, banner);
            }
        }
        if (cfg.communityGoalCommands == null || cfg.communityGoalCommands.isEmpty()) {
            return;
        }
        List<String> cmds = cfg.communityGoalCommands.stream()
                .filter(c -> c != null && !c.isBlank())
                .toList();
        if (cmds.isEmpty()) {
            return;
        }
        plugin.getFoliaLib().getScheduler().runNextTick(task -> {
            for (int i = 0; i < completions; i++) {
                for (String cmd : cmds) {
                    String expanded = cmd.replace("{target}", targetStr);
                    try {
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), expanded);
                    } catch (Exception ex) {
                        plugin.getLogger().severe("[SimpPay-Audit] Community Goal command failed (\"" + expanded + "\"): " + ex.getMessage());
                    }
                }
            }
        });
    }

    /**
     * Triggers Big Donor celebration effects (safe cosmetic fireworks, Title, broadcast + interactive Thank button).
     */
    public String triggerBigDepositCelebration(UUID donorUuid, String donorName, long amountVnd, long nowMillis) {
        CelebrationConfig cfg = getConfig();
        if (cfg == null || !cfg.enabled || amountVnd < cfg.minCelebrateAmountVnd || donorUuid == null) {
            return null;
        }
        String safeDonor = MessageUtil.escapeUserInput(donorName != null ? donorName : donorUuid.toString());
        String formattedAmount = String.format("%,dđ", amountVnd);

        String token = null;
        if (cfg.thankButtonEnabled && cfg.thankWindowSeconds > 0) {
            pruneExpiredThankSessions(nowMillis);
            token = generateToken();
            ThankSession session = new ThankSession(
                    token,
                    donorUuid,
                    donorName != null ? donorName : donorUuid.toString(),
                    amountVnd,
                    nowMillis + (cfg.thankWindowSeconds * 1000L),
                    Math.max(1, cfg.maxThankRewardsPerDeposit)
            );
            thankSessions.put(token, session);
        }

        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && Bukkit.getServer() != null) {
            Player onlineDonor = Bukkit.getPlayer(donorUuid);
            if (onlineDonor != null && onlineDonor.isOnline()) {
                if (cfg.showTitleToDonor) {
                    plugin.getFoliaLib().getScheduler().runAtEntity(onlineDonor, task -> {
                        Component mainTitle = MessageUtil.getComponentParsed(
                                "<gradient:#FBBF24:#F472B6><bold>✦ CẢM ƠN ỦNG HỘ!</bold></gradient>", onlineDonor);
                        Component subTitle = MessageUtil.getComponentParsed(
                                "<#34D399><bold>+" + formattedAmount + "</bold> <gray>— Chúc bạn chơi game vui vẻ!", onlineDonor);
                        onlineDonor.showTitle(Title.title(
                                mainTitle, subTitle,
                                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2600), Duration.ofMillis(600))
                        ));
                    });
                }
                if (cfg.spawnFireworks) {
                    spawnSafeCosmeticFirework(plugin, onlineDonor);
                }
            }

            if (cfg.broadcastBigDeposit) {
                StringBuilder msg = new StringBuilder("<gradient:#F59E0B:#F43F5E><bold>★ ĐẠI GIA NẠP LỚN!</bold></gradient> ")
                        .append("<white><bold>").append(safeDonor).append("</bold> <gray>vừa ủng hộ server ")
                        .append("<#34D399><bold>").append(formattedAmount).append("</bold><gray>!");
                if (token != null) {
                    msg.append(" <click:run_command:'/bank thank ").append(token)
                            .append("'><hover:show_text:'<#FBBF24>Bấm để gửi lời cảm ơn tới ").append(safeDonor)
                            .append("!'><#FBBF24><bold>[👏 Cảm ơn ")
                            .append(safeDonor).append("]</bold></hover></click>");
                }
                String finalMsg = msg.toString();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    MessageUtil.sendMessage(online, finalMsg);
                }
            }
        }
        return token;
    }

    /**
     * Validates and claims a one-time thank interaction for a given deposit token.
     * Blocks self-thanking, duplicate player clicks, alt-account same-IP clicks, and enforces max cap atomically.
     */
    public ThankResult processThank(String rawToken, UUID thankerUuid, String thankerName, String thankerIpHash, long nowMillis) {
        CelebrationConfig cfg = getConfig();
        if (cfg == null || !cfg.enabled || !cfg.thankButtonEnabled) {
            return ThankResult.fail("<color:#ff5555>Tính năng Cảm Ơn hiện đang tắt!");
        }
        if (rawToken == null || rawToken.isBlank() || thankerUuid == null) {
            return ThankResult.fail("<color:#ff5555>Mã cảm ơn không hợp lệ hoặc đã hết hạn!");
        }
        String token = rawToken.trim().toUpperCase();
        ThankSession session = thankSessions.get(token);
        if (session == null || nowMillis > session.expiresAtMillis) {
            thankSessions.remove(token);
            return ThankResult.fail("<yellow>Nút cảm ơn này đã hết thời gian hiệu lực!");
        }
        if (thankerUuid.equals(session.donorUuid)) {
            return ThankResult.fail("<yellow>Bạn không thể tự bấm cảm ơn giao dịch của chính mình!");
        }
        if (!session.thankedPlayers.add(thankerUuid)) {
            return ThankResult.fail("<yellow>Bạn đã gửi lời cảm ơn cho giao dịch này rồi!");
        }
        if (thankerIpHash != null && !thankerIpHash.isBlank() && !session.thankedIpHashes.add(thankerIpHash)) {
            return ThankResult.fail("<yellow>Địa chỉ IP này đã bấm cảm ơn cho giao dịch này rồi!");
        }

        int currentCount = session.rewardCount.incrementAndGet();
        boolean eligibleForReward = currentCount <= session.maxRewards;
        long thankerCoins = eligibleForReward ? Math.max(0L, cfg.thankerBonusCoins) : 0L;
        long donorCoins = eligibleForReward ? Math.max(0L, cfg.donorBonusCoinsPerThank) : 0L;
        List<String> cmds = (eligibleForReward && cfg.thankerCommands != null)
                ? cfg.thankerCommands.stream()
                .filter(c -> c != null && !c.isBlank())
                .map(c -> c.replace("{donor}", session.donorName)
                        .replace("{amount_formatted}", String.format("%,d", session.amountVnd)))
                .toList()
                : List.of();
        return new ThankResult(true, session.donorName, session.donorUuid, thankerCoins, donorCoins, cmds, null);
    }

    public void handlePlayerThankCommand(Player player, String rawToken) {
        if (player == null || !AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        String ipHash = IpSecurityUtil.resolveTrackedIpHash(player);
        ThankResult res = processThank(rawToken, uuid, name, ipHash, System.currentTimeMillis());
        if (!res.accepted()) {
            MessageUtil.sendMessage(player, res.message());
            return;
        }

        String safeDonor = MessageUtil.escapeUserInput(res.donorName());
        String safeThanker = MessageUtil.escapeUserInput(name);
        MessageUtil.sendMessage(player, "<#34D399>👏 Bạn đã gửi lời cảm ơn tới <#FBBF24><bold>" + safeDonor + "</bold><#34D399>!");
        MessageUtil.sendMessage(res.donorUuid(), "<#FBBF24>👏 <white>" + safeThanker + " <#94A3B8>vừa gửi lời cảm ơn bạn đã ủng hộ server!");

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            if (plugin.getPaymentService() != null && plugin.getPaymentService().getHandlerRegistry() != null
                    && plugin.getPaymentService().getHandlerRegistry().getCoinHandler() != null) {
                if (res.thankerCoins() > 0L) {
                    try {
                        plugin.getPaymentService().getHandlerRegistry().getCoinHandler()
                                .give(uuid, (int) Math.min(res.thankerCoins(), Integer.MAX_VALUE));
                    } catch (Exception ignored) {
                    }
                }
                if (res.donorCoins() > 0L) {
                    try {
                        plugin.getPaymentService().getHandlerRegistry().getCoinHandler()
                                .give(res.donorUuid(), (int) Math.min(res.donorCoins(), Integer.MAX_VALUE));
                    } catch (Exception ignored) {
                    }
                }
            }
            if (!res.thankerCommands().isEmpty() && plugin.getPendingRewardService() != null) {
                plugin.getPendingRewardService().dispatchOrQueue(
                        UUID.randomUUID(), uuid, name, "THANK_REWARD", res.thankerCommands());
            }
        });
    }

    private void spawnSafeCosmeticFirework(SPPlugin plugin, Player player) {
        plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
            if (!player.isOnline()) {
                return;
            }
            try {
                Location loc = player.getLocation().add(0, 1.0, 0);
                if (loc.getWorld() == null) {
                    return;
                }
                Firework fw = loc.getWorld().spawn(loc, Firework.class, entity -> {
                    entity.setMetadata(COSMETIC_FIREWORK_META, new FixedMetadataValue(plugin, Boolean.TRUE));
                    FireworkMeta meta = entity.getFireworkMeta();
                    meta.addEffect(FireworkEffect.builder()
                            .with(FireworkEffect.Type.STAR)
                            .withColor(Color.fromRGB(0xFF5F6D), Color.fromRGB(0xFFC371))
                            .withFade(Color.fromRGB(0x34D399))
                            .flicker(true)
                            .trail(true)
                            .build());
                    meta.setPower(1);
                    entity.setFireworkMeta(meta);
                });
                fw.setSilent(false);
            } catch (Throwable ignored) {
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCosmeticFireworkDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Firework fw && fw.hasMetadata(COSMETIC_FIREWORK_META)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onJoinSyncGoalBossBar(PlayerJoinEvent event) {
        BossBar bar = goalBossBar;
        if (bar != null) {
            event.getPlayer().showBossBar(bar);
        }
    }

    private void syncBossBar(SPPlugin plugin) {
        if (Bukkit.getServer() == null) {
            return;
        }
        CelebrationConfig cfg = getConfig();
        GoalProgress progress = getCachedGoalProgress();
        if (cfg == null || !progress.enabled() || !cfg.communityGoalShowBossBar) {
            BossBar existing = goalBossBar;
            goalBossBar = null;
            if (existing != null) {
                plugin.getFoliaLib().getScheduler().runNextTick(t -> {
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        p.hideBossBar(existing);
                    }
                });
            }
            return;
        }

        String titleRaw = (cfg.communityGoalTitle != null ? cfg.communityGoalTitle : "Mục tiêu cộng đồng: {current}đ / {target}đ")
                .replace("{current}", String.format("%,d", progress.currentVnd()))
                .replace("{target}", String.format("%,d", progress.targetVnd()))
                .replace("{remaining}", String.format("%,d", progress.remainingVnd()))
                .replace("{percent}", String.format("%.0f", progress.percent()));
        float frac = (float) Math.max(0.0, Math.min(1.0, progress.percent() / 100.0));
        Component titleComp = MessageUtil.getComponentParsed(titleRaw, null);

        plugin.getFoliaLib().getScheduler().runNextTick(t -> {
            BossBar bar = goalBossBar;
            if (bar == null) {
                bar = BossBar.bossBar(titleComp, frac, BossBar.Color.YELLOW, BossBar.Overlay.NOTCHED_10);
                goalBossBar = bar;
            } else {
                bar.name(titleComp);
                bar.progress(frac);
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.showBossBar(bar);
            }
        });
    }

    private void pruneExpiredThankSessions(long nowMillis) {
        thankSessions.entrySet().removeIf(e -> nowMillis > e.getValue().expiresAtMillis);
        if (thankSessions.size() >= MAX_THANK_SESSIONS) {
            thankSessions.clear();
        }
    }

    private static String generateToken() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(TOKEN_ALPHABET.charAt(RANDOM.nextInt(TOKEN_ALPHABET.length())));
        }
        return sb.toString();
    }
}
