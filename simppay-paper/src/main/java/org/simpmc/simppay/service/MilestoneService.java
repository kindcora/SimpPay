package org.simpmc.simppay.service;

import it.unimi.dsi.fastutil.objects.ObjectObjectMutablePair;
import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MocNapConfig;
import org.simpmc.simppay.config.types.MocNapServerConfig;
import org.simpmc.simppay.config.types.data.BossBarConfig;
import org.simpmc.simppay.config.types.data.MilestoneConfig;
import org.simpmc.simppay.data.milestone.MilestoneType;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.event.PlayerMilestoneEvent;
import org.simpmc.simppay.event.ServerMilestoneEvent;
import org.simpmc.simppay.service.database.PaymentLogService;
import org.simpmc.simppay.util.CalendarUtil;
import org.simpmc.simppay.util.MessageUtil;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class MilestoneService {
    private static final int PLAYER_LOCK_STRIPES = 64;

    public ConcurrentHashMap<UUID, List<ObjectObjectMutablePair<MilestoneConfig, BossBar>>> playerBossBars = new ConcurrentHashMap<>();
    public ConcurrentHashMap<UUID, List<MilestoneConfig>> playerCurrentMilestones = new ConcurrentHashMap<>();
    public List<MilestoneConfig> serverCurrentMilestones = new CopyOnWriteArrayList<>();
    public List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> serverBossbars = new CopyOnWriteArrayList<>(); // contains all valid loaded milestones
    private final Object serverMilestoneLock = new Object();
    private final Object[] playerMilestoneLocks = createLockStripes(PLAYER_LOCK_STRIPES);
    private final org.simpmc.simppay.util.BoundedConcurrentSet<String> offlineClaimedMilestones = new org.simpmc.simppay.util.BoundedConcurrentSet<>(10_000);

    public MilestoneService() {
        loadAllMilestones();
    }

    private static Object[] createLockStripes(int count) {
        Object[] locks = new Object[count];
        for (int i = 0; i < count; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private Object playerLock(UUID uuid) {
        return playerMilestoneLocks[Math.floorMod(uuid.hashCode(), playerMilestoneLocks.length)];
    }

    public void loadAllMilestones() {
        clearAllBossBars();
        loadServerMilestone();
        for (Player p : Bukkit.getOnlinePlayers()) { // thread-safe for folia
            loadPlayerMilestone(p.getUniqueId());
        }
    }

    public void clearAllBossBars() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            removePlayerFromServerBossBars(p);
            List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> personalBars = playerBossBars.get(p.getUniqueId());
            if (personalBars != null) {
                removeBarsFromPlayer(p, personalBars);
            }
        }
        playerCurrentMilestones.clear();
        playerBossBars.clear();
        offlineClaimedMilestones.clear();
        synchronized (serverMilestoneLock) {
            serverCurrentMilestones.clear();
            serverBossbars.clear();
        }
    }

    public void removePlayerData(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        removePlayerFromServerBossBars(player);
        synchronized (playerLock(uuid)) {
            List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> personalBars = playerBossBars.remove(uuid);
            if (personalBars != null) {
                removeBarsFromPlayer(player, personalBars);
            }
            playerCurrentMilestones.remove(uuid);
        }
    }

    public void addServerBossBarsToPlayer(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        List<BossBar> bars = serverBossbars.stream()
                .filter(Objects::nonNull)
                .map(ObjectObjectMutablePair::right)
                .filter(Objects::nonNull)
                .toList();
        if (bars.isEmpty()) {
            return;
        }
        SPPlugin.getInstance().getFoliaLib().getScheduler().runAtEntity(player, task -> {
            if (!player.isOnline()) {
                return;
            }
            for (BossBar bar : bars) {
                bar.addViewer(player);
            }
        });
    }

    // all milestones should be reloaded upon a milestone complete event
    public void loadServerMilestone() {
        for (Player online : Bukkit.getOnlinePlayers()) {
            removePlayerFromServerBossBars(online);
        }
        synchronized (serverMilestoneLock) {
            serverCurrentMilestones.clear();
            serverBossbars.clear();
        }

        SPPlugin.getInstance().getFoliaLib().getScheduler().runAsync(task -> {
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin == null || plugin.getDatabaseService() == null) {
                return;
            }
            PaymentLogService paymentLogService = plugin.getDatabaseService().getPaymentLogService();
            MocNapServerConfig mocNapServerConfig = ConfigManager.getInstance().getConfig(MocNapServerConfig.class);
            if (mocNapServerConfig == null || mocNapServerConfig.mocnap == null) {
                return;
            }

            List<MilestoneConfig> loadedMilestones = new ArrayList<>();
            List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> loadedBossBars = new ArrayList<>();

            for (Map.Entry<MilestoneType, List<MilestoneConfig>> entry : mocNapServerConfig.mocnap.entrySet()) {
                MilestoneType type = entry.getKey();
                List<MilestoneConfig> configs = entry.getValue();
                if (type == null || configs == null || configs.isEmpty()) {
                    continue;
                }
                MessageUtil.debug("Loading MocNap Server " + type.name());
                double serverBal = getServerBalance(paymentLogService, type);

                for (MilestoneConfig config : configs) {
                    if (config == null || config.amount <= 0 || config.amount <= serverBal) {
                        continue;
                    }
                    if (config.type != type) {
                        config.setType(type); // auto correct
                    }
                    MessageUtil.debug("Loading MocNap Server " + type.name() + " " + config.amount);
                    BossBarConfig bossBarConfig = config.bossbar;
                    if (bossBarConfig != null && bossBarConfig.enabled) {
                        BossBar bossBar = BossBar.bossBar(
                                MessageUtil.getComponentParsed(bossBarConfig.getTitle(), null),
                                clampProgress(serverBal, config.amount),
                                bossBarConfig.color,
                                bossBarConfig.style
                        );
                        loadedBossBars.add(new ObjectObjectMutablePair<>(config, bossBar));
                        MessageUtil.debug("Loaded MocNap Server BossBar " + type.name() + " " + config.amount);
                    }
                    loadedMilestones.add(config);
                    MessageUtil.debug("Loaded MocNap Server Entry " + type.name() + " " + config.amount);
                }
            }

            synchronized (serverMilestoneLock) {
                serverCurrentMilestones.clear();
                serverCurrentMilestones.addAll(loadedMilestones);
                serverBossbars.clear();
                serverBossbars.addAll(loadedBossBars);
            }

            for (Player online : Bukkit.getOnlinePlayers()) {
                addServerBossBarsToPlayer(online);
            }
        });
    }

    public void loadPlayerMilestone(UUID uuid) {
        if (uuid == null) {
            return;
        }
        Player existingOnline = Bukkit.getPlayer(uuid);
        List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> oldBars;
        synchronized (playerLock(uuid)) {
            oldBars = playerBossBars.remove(uuid);
            playerCurrentMilestones.remove(uuid);
        }
        if (existingOnline != null && oldBars != null) {
            removeBarsFromPlayer(existingOnline, oldBars);
        }

        SPPlugin.getInstance().getFoliaLib().getScheduler().runAsync(task -> {
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin == null || plugin.getDatabaseService() == null) {
                return;
            }
            PaymentLogService paymentLogService = plugin.getDatabaseService().getPaymentLogService();
            SPPlayer player = plugin.getDatabaseService().getPlayerService().findOrCreateByUuid(uuid);
            if (player == null) {
                return;
            }

            MocNapConfig mocNapConfig = ConfigManager.getInstance().getConfig(MocNapConfig.class);
            if (mocNapConfig == null || mocNapConfig.mocnap == null) {
                return;
            }
            MessageUtil.debug("Loading MocNap For Player " + player.getName());

            List<MilestoneConfig> loadedMilestones = new CopyOnWriteArrayList<>();
            List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> loadedBossBars = new CopyOnWriteArrayList<>();
            Player onlinePlayer = Bukkit.getPlayer(uuid);

            for (Map.Entry<MilestoneType, List<MilestoneConfig>> entry : mocNapConfig.mocnap.entrySet()) {
                MilestoneType type = entry.getKey();
                List<MilestoneConfig> configs = entry.getValue();
                if (type == null || configs == null || configs.isEmpty()) {
                    continue;
                }
                MessageUtil.debug("Loading MocNap Entry For Player " + type.name());
                double playerBal = getPlayerBalance(paymentLogService, player, type);

                for (MilestoneConfig config : configs) {
                    if (config == null || config.amount <= 0 || config.amount <= playerBal) {
                        continue;
                    }
                    if (config.type != type) {
                        config.setType(type); // auto correct
                    }
                    MessageUtil.debug("Loading MocNap Entry For Player " + type.name() + " " + config.amount);
                    BossBarConfig bossBarConfig = config.bossbar;
                    if (bossBarConfig != null && bossBarConfig.enabled) {
                        BossBar bossBar = BossBar.bossBar(
                                MessageUtil.getComponentParsed(bossBarConfig.getTitle(), onlinePlayer),
                                clampProgress(playerBal, config.amount),
                                bossBarConfig.color,
                                bossBarConfig.style
                        );
                        loadedBossBars.add(new ObjectObjectMutablePair<>(config, bossBar));
                        MessageUtil.debug("Loaded MocNap BossBar For Player " + type.name() + " " + config.amount);
                    }
                    loadedMilestones.add(config);
                    MessageUtil.debug("Loaded MocNap Entry For Player " + type.name() + " " + config.amount);
                }
            }

            synchronized (playerLock(uuid)) {
                playerBossBars.put(uuid, loadedBossBars);
                playerCurrentMilestones.put(uuid, loadedMilestones);
            }

            Player playerNow = Bukkit.getPlayer(uuid);
            if (playerNow != null && playerNow.isOnline() && !loadedBossBars.isEmpty()) {
                List<BossBar> barsToShow = loadedBossBars.stream().map(ObjectObjectMutablePair::right).toList();
                plugin.getFoliaLib().getScheduler().runAtEntity(playerNow, entityTask -> {
                    if (!playerNow.isOnline()) {
                        return;
                    }
                    for (BossBar bar : barsToShow) {
                        bar.addViewer(playerNow);
                    }
                });
            }
        });
    }

    /**
     * Evaluates personal and server milestones and updates bossbars asynchronously after a payment has been persisted.
     */
    public void handlePaymentSuccess(PaymentSuccessEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getDatabaseService() == null) {
            return;
        }
        PaymentLogService paymentLogService = plugin.getDatabaseService().getPaymentLogService();
        SPPlayer spPlayer = plugin.getDatabaseService().getPlayerService().findOrCreateByUuid(event.getPlayerUUID());
        double charged = event.getAmount();

        if (spPlayer != null) {
            evaluatePersonalMilestones(plugin, paymentLogService, spPlayer, event.getPlayerUUID(), event.getPaymentID(), charged);
        }
        evaluateServerMilestones(plugin, paymentLogService, charged);
    }

    private void evaluatePersonalMilestones(SPPlugin plugin, PaymentLogService paymentLogService, SPPlayer spPlayer, UUID playerUUID, UUID paymentId, double charged) {
        Map<MilestoneType, Double> cachedPlayerBalances = new EnumMap<>(MilestoneType.class);
        List<MilestoneConfig> completedMilestones = new ArrayList<>();
        long now = System.currentTimeMillis();

        synchronized (playerLock(playerUUID)) {
            List<MilestoneConfig> activeList = playerCurrentMilestones.get(playerUUID);
            List<MilestoneConfig> milestonesToCheck;
            boolean trackedOnline = activeList != null;
            if (trackedOnline) {
                milestonesToCheck = new ArrayList<>(activeList);
            } else {
                milestonesToCheck = new ArrayList<>();
                MocNapConfig mocNapConfig = ConfigManager.getInstance().getConfig(MocNapConfig.class);
                if (mocNapConfig != null && mocNapConfig.mocnap != null) {
                    for (Map.Entry<MilestoneType, List<MilestoneConfig>> entry : mocNapConfig.mocnap.entrySet()) {
                        if (entry.getKey() == null || entry.getValue() == null) {
                            continue;
                        }
                        for (MilestoneConfig cfg : entry.getValue()) {
                            if (cfg != null) {
                                if (cfg.type != entry.getKey()) {
                                    cfg.setType(entry.getKey());
                                }
                                milestonesToCheck.add(cfg);
                            }
                        }
                    }
                }
            }

            for (MilestoneConfig config : milestonesToCheck) {
                if (config == null || config.getType() == null || config.amount <= 0) {
                    continue;
                }
                double playerNewBal = cachedPlayerBalances.computeIfAbsent(
                        config.getType(),
                        t -> getPlayerBalance(paymentLogService, spPlayer, t)
                );
                if (trackedOnline) {
                    // Active list only holds uncompleted milestones: atomic removal prevents both
                    // double-triggering and skipped milestones when two payments settle concurrently.
                    if (playerNewBal >= config.amount && activeList.remove(config)) {
                        completedMilestones.add(config);
                    }
                } else {
                    if (playerNewBal >= config.amount && playerNewBal - charged < config.amount) {
                        String claimKey = offlineMilestoneKey(playerUUID, config, now);
                        if (offlineClaimedMilestones.add(claimKey)) {
                            completedMilestones.add(config);
                        }
                    }
                }
            }
        }

        if (!completedMilestones.isEmpty()) {
            OfflinePlayer target = Bukkit.getPlayer(playerUUID);
            if (target == null) {
                target = Bukkit.getOfflinePlayer(playerUUID);
            }
            OfflinePlayer finalTarget = target;
            String playerName = spPlayer.getName() != null ? spPlayer.getName()
                    : (finalTarget.getName() != null ? finalTarget.getName() : playerUUID.toString());
            for (MilestoneConfig config : completedMilestones) {
                if (config.getCommands() != null && !config.getCommands().isEmpty()) {
                    List<String> expanded = config.getCommands().stream()
                            .filter(c -> c != null && !c.isBlank())
                            .toList();
                    if (plugin.getPendingRewardService() != null) {
                        String source = "MS_" + (config.getType() != null ? config.getType().name() : "ALL")
                                + "_" + Math.round(config.amount);
                        plugin.getPendingRewardService().dispatchOrQueue(
                                paymentId, playerUUID, playerName, source, expanded);
                    } else {
                        for (String command : expanded) {
                            plugin.getFoliaLib().getScheduler().runLater(task2 -> {
                                String formattedCommand = PlaceholderAPI.setPlaceholders(finalTarget, command.replace("{player}", playerName));
                                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formattedCommand);
                                MessageUtil.debug("Ran " + formattedCommand);
                            }, 1);
                        }
                    }
                }
                MessageUtil.debug("Player " + spPlayer.getName() + " completed milestone " + config.amount);
                plugin.getFoliaLib().getScheduler().runNextTick(task ->
                        plugin.getServer().getPluginManager().callEvent(new PlayerMilestoneEvent(playerUUID))
                );
            }
        }

        // Update personal bossbars
        List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> bars = playerBossBars.get(playerUUID);
        if (bars != null) {
            for (ObjectObjectMutablePair<MilestoneConfig, BossBar> pair : new ArrayList<>(bars)) {
                if (pair == null || pair.left() == null || pair.right() == null || pair.left().type == null) {
                    continue;
                }
                double playerNewBal = cachedPlayerBalances.computeIfAbsent(
                        pair.left().type,
                        t -> getPlayerBalance(paymentLogService, spPlayer, t)
                );
                BossBar bar = pair.right();
                double milestone = pair.left().amount;
                if (milestone <= 0 || playerNewBal >= milestone) {
                    bars.remove(pair);
                    Player online = Bukkit.getPlayer(playerUUID);
                    if (online != null) {
                        plugin.getFoliaLib().getScheduler().runAtEntity(online, task -> bar.removeViewer(online));
                    }
                } else {
                    float progress = clampProgress(playerNewBal, milestone);
                    plugin.getFoliaLib().getScheduler().runNextTick(task -> bar.progress(progress));
                }
            }
        }
    }

    private void evaluateServerMilestones(SPPlugin plugin, PaymentLogService paymentLogService, double charged) {
        Map<MilestoneType, Double> cachedServerBalances = new EnumMap<>(MilestoneType.class);
        List<MilestoneConfig> completedMilestones = new ArrayList<>();

        synchronized (serverMilestoneLock) {
            for (MilestoneConfig config : new ArrayList<>(serverCurrentMilestones)) {
                if (config == null || config.getType() == null || config.amount <= 0) {
                    continue;
                }
                double serverNewBal = cachedServerBalances.computeIfAbsent(
                        config.getType(),
                        t -> getServerBalance(paymentLogService, t)
                );
                // serverCurrentMilestones only contains uncompleted milestones; atomic removal inside
                // serverMilestoneLock prevents both double-awarding and skipped milestones under concurrent donations.
                if (serverNewBal >= config.amount && serverCurrentMilestones.remove(config)) {
                    completedMilestones.add(config);
                }
            }
        }

        for (MilestoneConfig config : completedMilestones) {
            if (config.getCommands() != null && !config.getCommands().isEmpty()) {
                List<String> rawCommands = new ArrayList<>(config.getCommands());
                plugin.getFoliaLib().getScheduler().runNextTick(task -> {
                    Deque<String> commands = new ArrayDeque<>();
                    for (String command : rawCommands) {
                        for (Player player : Bukkit.getOnlinePlayers()) {
                            String formattedCommand = PlaceholderAPI.setPlaceholders(player, command);
                            commands.add(formattedCommand);
                        }
                    }
                    if (commands.isEmpty()) {
                        return;
                    }
                    plugin.getFoliaLib().getScheduler().runTimer(task2 -> {
                        String command = commands.poll();
                        if (command == null) {
                            task2.cancel();
                            return;
                        }
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
                        MessageUtil.debug("Ran " + command);
                        if (commands.isEmpty()) {
                            task2.cancel();
                        }
                    }, 1, 20);
                });
            }
            MessageUtil.debug("Server completed milestone " + config.amount);
            MessageUtil.debug("Server remaining milestones: " + serverCurrentMilestones.size());
            plugin.getFoliaLib().getScheduler().runNextTick(task ->
                    plugin.getServer().getPluginManager().callEvent(new ServerMilestoneEvent(config))
            );
        }

        // Update server bossbars
        for (ObjectObjectMutablePair<MilestoneConfig, BossBar> pair : new ArrayList<>(serverBossbars)) {
            if (pair == null || pair.left() == null || pair.right() == null || pair.left().type == null) {
                continue;
            }
            double serverNewBal = cachedServerBalances.computeIfAbsent(
                    pair.left().type,
                    t -> getServerBalance(paymentLogService, t)
            );
            BossBar bar = pair.right();
            double milestone = pair.left().amount;
            if (milestone <= 0 || serverNewBal >= milestone) {
                serverBossbars.remove(pair);
                for (Player online : Bukkit.getOnlinePlayers()) {
                    plugin.getFoliaLib().getScheduler().runAtEntity(online, task -> bar.removeViewer(online));
                }
            } else {
                float progress = clampProgress(serverNewBal, milestone);
                plugin.getFoliaLib().getScheduler().runNextTick(task -> bar.progress(progress));
            }
        }
    }

    private double getServerBalance(PaymentLogService paymentLogService, MilestoneType type) {
        return switch (type) {
            case ALL -> paymentLogService.getEntireServerAmount();
            case DAILY -> paymentLogService.getEntireServerDailyAmount();
            case WEEKLY -> paymentLogService.getEntireServerWeeklyAmount();
            case MONTHLY -> paymentLogService.getEntireServerMonthlyAmount();
            case YEARLY -> paymentLogService.getEntireServerYearlyAmount();
        };
    }

    private double getPlayerBalance(PaymentLogService paymentLogService, SPPlayer player, MilestoneType type) {
        return switch (type) {
            case ALL -> paymentLogService.getPlayerTotalAmount(player);
            case DAILY -> paymentLogService.getPlayerDailyAmount(player);
            case WEEKLY -> paymentLogService.getPlayerWeeklyAmount(player);
            case MONTHLY -> paymentLogService.getPlayerMonthlyAmount(player);
            case YEARLY -> paymentLogService.getPlayerYearlyAmount(player);
        };
    }

    private static String offlineMilestoneKey(UUID playerUUID, MilestoneConfig config, long epochMillis) {
        long periodStart = switch (config.getType()) {
            case ALL -> 0L;
            case DAILY -> CalendarUtil.getFirstHourOfDay(epochMillis);
            case WEEKLY -> CalendarUtil.getFirstDayOfWeek(epochMillis);
            case MONTHLY -> CalendarUtil.getFirstDayOfMonth(epochMillis);
            case YEARLY -> CalendarUtil.getFirstDayOfYear(epochMillis);
        };
        return playerUUID + ":" + config.getType().name() + ":" + periodStart + ":" + Double.doubleToLongBits(config.amount);
    }

    private static float clampProgress(double current, double target) {
        if (target <= 0) {
            return 1.0f;
        }
        double ratio = current / target;
        if (Double.isNaN(ratio) || ratio < 0.0) {
            return 0.0f;
        }
        if (ratio > 1.0) {
            return 1.0f;
        }
        return (float) ratio;
    }

    private void removePlayerFromServerBossBars(Player player) {
        if (player == null) {
            return;
        }
        removeBarsFromPlayer(player, serverBossbars);
    }

    private void removeBarsFromPlayer(Player player, List<ObjectObjectMutablePair<MilestoneConfig, BossBar>> bars) {
        if (player == null || bars == null || bars.isEmpty()) {
            return;
        }
        List<BossBar> copy = bars.stream()
                .filter(Objects::nonNull)
                .map(ObjectObjectMutablePair::right)
                .filter(Objects::nonNull)
                .toList();
        if (copy.isEmpty()) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.isEnabled()) {
            plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
                for (BossBar bar : copy) {
                    bar.removeViewer(player);
                }
            });
        } else {
            for (BossBar bar : copy) {
                bar.removeViewer(player);
            }
        }
    }
}
