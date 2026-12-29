package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MonthlyPassConfig;
import org.simpmc.simppay.database.entities.MonthlyPass;
import org.simpmc.simppay.util.BoundedConcurrentSet;
import org.simpmc.simppay.util.MessageUtil;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Manages 30-day Welkin-style Monthly Passes with atomic stripe-locked activation/extension
 * and strict once-per-day GMT+7 claim idempotency (zero duplicate daily claims even under spam or multi-threading).
 */
public class MonthlyPassService {
    public static final String DEFAULT_PASS_ID = "monthly";
    private static final long MILLIS_PER_DAY = 86_400_000L;
    private static final int LOCK_STRIPES = 64;
    private static final int MAX_CACHE_ENTRIES = 2_000;
    private static final DateTimeFormatter DAY_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

    public record PassStatus(
            boolean active,
            int daysRemaining,
            long expiresAtMillis,
            boolean canClaimToday,
            int totalDaysClaimed,
            int purchasesCount
    ) {
        public static final PassStatus INACTIVE = new PassStatus(false, 0, 0L, false, 0, 0);
    }

    public record PurchaseCheckResult(boolean allowed, String errorMessage) {
        public static PurchaseCheckResult ok() {
            return new PurchaseCheckResult(true, null);
        }

        public static PurchaseCheckResult fail(String msg) {
            return new PurchaseCheckResult(false, msg);
        }
    }

    public record ActivationResult(
            boolean activated,
            boolean duplicateSkipped,
            int daysAdded,
            int totalDaysRemaining,
            long instantCoins,
            List<String> instantCommands,
            String errorMessage
    ) {
        public static ActivationResult duplicate() {
            return new ActivationResult(false, true, 0, 0, 0L, List.of(), "Already activated");
        }

        public static ActivationResult fail(String msg) {
            return new ActivationResult(false, false, 0, 0, 0L, List.of(), msg);
        }
    }

    public record DailyClaimResult(
            boolean claimed,
            long coinsGranted,
            List<String> commandsToRun,
            int daysRemaining,
            int totalDaysClaimed,
            String message
    ) {
        public static DailyClaimResult fail(String msg) {
            return new DailyClaimResult(false, 0L, List.of(), 0, 0, msg);
        }
    }

    private final Dao<MonthlyPass, UUID> passDao;
    private final Supplier<MonthlyPassConfig> configSupplier;
    private final Object[] stripeLocks = new Object[LOCK_STRIPES];
    private final ConcurrentHashMap<UUID, MonthlyPass> passCache = new ConcurrentHashMap<>();
    private final BoundedConcurrentSet<UUID> activatedPaymentIds = new BoundedConcurrentSet<>(20_000);

    public MonthlyPassService(Dao<MonthlyPass, UUID> passDao) {
        this(passDao, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(MonthlyPassConfig.class)
                : null);
    }

    public MonthlyPassService(Dao<MonthlyPass, UUID> passDao, Supplier<MonthlyPassConfig> configSupplier) {
        this.passDao = passDao;
        this.configSupplier = configSupplier;
        for (int i = 0; i < LOCK_STRIPES; i++) {
            stripeLocks[i] = new Object();
        }
    }

    private Object lockFor(UUID playerUuid) {
        int idx = Math.floorMod(playerUuid != null ? playerUuid.hashCode() : 0, LOCK_STRIPES);
        return stripeLocks[idx];
    }

    public MonthlyPassConfig getConfig() {
        return configSupplier != null ? configSupplier.get() : null;
    }

    public boolean isEnabled() {
        MonthlyPassConfig cfg = getConfig();
        return cfg != null && cfg.enabled && cfg.priceVnd >= 1000L && cfg.priceVnd % 1000L == 0L && cfg.durationDays > 0;
    }

    public ZoneId resolveZone() {
        MonthlyPassConfig cfg = getConfig();
        if (cfg != null && cfg.timezone != null && !cfg.timezone.isBlank()) {
            try {
                return ZoneId.of(cfg.timezone.trim());
            } catch (Exception ignored) {
            }
        }
        return ZoneId.of("Asia/Ho_Chi_Minh");
    }

    public String currentDayKey(long nowMillis) {
        LocalDate date = Instant.ofEpochMilli(nowMillis).atZone(resolveZone()).toLocalDate();
        return date.format(DAY_FORMATTER);
    }

    public void preloadPlayerPass(UUID playerUuid) {
        if (playerUuid == null || passDao == null) {
            return;
        }
        try {
            if (passCache.size() > MAX_CACHE_ENTRIES) {
                passCache.clear();
            }
            MonthlyPass row = passDao.queryForId(playerUuid);
            if (row != null) {
                passCache.put(playerUuid, row);
            } else {
                passCache.remove(playerUuid);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    public void invalidateCache(UUID playerUuid) {
        if (playerUuid != null) {
            passCache.remove(playerUuid);
        }
    }

    /**
     * Non-blocking status lookup for PlaceholderAPI and GUI headers.
     */
    public PassStatus getCachedStatus(UUID playerUuid, long nowMillis) {
        if (playerUuid == null) {
            return PassStatus.INACTIVE;
        }
        MonthlyPass row = passCache.get(playerUuid);
        return toStatus(row, nowMillis);
    }

    /**
     * Authoritative DB lookup (call from async thread).
     */
    public PassStatus getStatus(UUID playerUuid, long nowMillis) {
        if (playerUuid == null || passDao == null) {
            return PassStatus.INACTIVE;
        }
        try {
            MonthlyPass row = passDao.queryForId(playerUuid);
            if (row != null) {
                passCache.put(playerUuid, row);
            } else {
                passCache.remove(playerUuid);
            }
            return toStatus(row, nowMillis);
        } catch (SQLException e) {
            e.printStackTrace();
            return PassStatus.INACTIVE;
        }
    }

    private PassStatus toStatus(MonthlyPass row, long nowMillis) {
        if (row == null || row.getExpiresAt() <= nowMillis) {
            return new PassStatus(
                    false,
                    0,
                    row != null ? row.getExpiresAt() : 0L,
                    false,
                    row != null ? row.getTotalDaysClaimed() : 0,
                    row != null ? row.getPurchasesCount() : 0
            );
        }
        long remainingMs = row.getExpiresAt() - nowMillis;
        int daysLeft = (int) Math.max(1L, (remainingMs + MILLIS_PER_DAY - 1L) / MILLIS_PER_DAY);
        String today = currentDayKey(nowMillis);
        boolean canClaim = !today.equals(row.getLastClaimDay());
        return new PassStatus(true, daysLeft, row.getExpiresAt(), canClaim, row.getTotalDaysClaimed(), row.getPurchasesCount());
    }

    public PurchaseCheckResult checkPurchaseAllowed(UUID playerUuid, String ipHash, long nowMillis) {
        MonthlyPassConfig cfg = getConfig();
        if (!isEnabled() || cfg == null) {
            return PurchaseCheckResult.fail("<color:#ff5555>Hệ thống Thẻ Tháng hiện đang tạm tắt!");
        }
        if (playerUuid == null) {
            return PurchaseCheckResult.fail("<color:#ff5555>Không xác định được người chơi!");
        }
        if (passDao == null) {
            return PurchaseCheckResult.ok();
        }
        try {
            MonthlyPass existing = passDao.queryForId(playerUuid);
            if (existing != null && existing.getExpiresAt() > nowMillis && cfg.maxStackDays > 0) {
                int currentDays = (int) ((existing.getExpiresAt() - nowMillis) / MILLIS_PER_DAY);
                if (currentDays + cfg.durationDays > cfg.maxStackDays) {
                    return PurchaseCheckResult.fail("<color:#ff5555>Thẻ Tháng của bạn đang còn <white>" + currentDays
                            + " ngày<color:#ff5555>, đạt mức cộng dồn tối đa (<white>" + cfg.maxStackDays + " ngày<color:#ff5555>)!");
                }
            }
            if (cfg.maxActivePerIp > 0 && ipHash != null && !ipHash.isBlank()) {
                long otherActiveOnIp = passDao.queryBuilder()
                        .where()
                        .eq("ip_hash", ipHash).and()
                        .gt("expires_at", nowMillis).and()
                        .ne("player_uuid", playerUuid)
                        .countOf();
                boolean selfActive = existing != null && existing.getExpiresAt() > nowMillis;
                long totalActive = otherActiveOnIp + (selfActive ? 1L : 0L);
                if (!selfActive && totalActive >= cfg.maxActivePerIp) {
                    return PurchaseCheckResult.fail("<color:#ff5555>Địa chỉ IP này đã đạt giới hạn sở hữu Thẻ Tháng (<white>"
                            + totalActive + "/" + cfg.maxActivePerIp + "<color:#ff5555>)!");
                }
            }
            return PurchaseCheckResult.ok();
        } catch (SQLException e) {
            e.printStackTrace();
            return PurchaseCheckResult.fail("<color:#ff5555>Không thể kiểm tra trạng thái Thẻ Tháng lúc này!");
        }
    }

    /**
     * Atomically activates or extends a player's Monthly Pass upon confirmed VietQR payment.
     * Strictly idempotent by {@code paymentId}.
     */
    public ActivationResult activateOrExtendPass(
            UUID paymentId,
            UUID playerUuid,
            String playerName,
            double paidVnd,
            String ipHash,
            long nowMillis
    ) {
        if (paymentId == null || playerUuid == null) {
            return ActivationResult.fail("Missing paymentId or playerUuid");
        }
        MonthlyPassConfig cfg = getConfig();
        if (!isEnabled() || cfg == null) {
            return ActivationResult.fail("Monthly Pass is disabled");
        }
        if (Math.round(paidVnd) < cfg.priceVnd) {
            return ActivationResult.fail("Paid " + Math.round(paidVnd) + "đ < pass price " + cfg.priceVnd + "đ");
        }
        if (!activatedPaymentIds.add(paymentId)) {
            return ActivationResult.duplicate();
        }

        synchronized (lockFor(playerUuid)) {
            try {
                MonthlyPass existing = passDao != null ? passDao.queryForId(playerUuid) : null;
                if (existing != null && paymentId.equals(existing.getLastPaymentId())) {
                    return ActivationResult.duplicate();
                }

                long addMillis = cfg.durationDays * MILLIS_PER_DAY;
                long baseExpiry = (existing != null && existing.getExpiresAt() > nowMillis)
                        ? existing.getExpiresAt()
                        : nowMillis;
                long newExpiry = baseExpiry + addMillis;
                if (cfg.maxStackDays > 0) {
                    long maxCap = nowMillis + (cfg.maxStackDays * MILLIS_PER_DAY);
                    if (newExpiry > maxCap) {
                        newExpiry = maxCap;
                    }
                }

                String safeName = (playerName != null && !playerName.isBlank()) ? playerName : playerUuid.toString();
                String safeIp = (ipHash != null && !ipHash.isBlank()) ? ipHash : (existing != null ? existing.getIpHash() : null);

                MonthlyPass updated;
                if (existing == null) {
                    updated = new MonthlyPass(
                            playerUuid,
                            safeName,
                            newExpiry,
                            null,
                            0,
                            1,
                            paymentId,
                            safeIp,
                            nowMillis
                    );
                } else {
                    existing.setPlayerName(safeName);
                    existing.setExpiresAt(newExpiry);
                    existing.setPurchasesCount(existing.getPurchasesCount() + 1);
                    existing.setLastPaymentId(paymentId);
                    existing.setIpHash(safeIp);
                    existing.setUpdatedAt(nowMillis);
                    updated = existing;
                }

                if (passDao != null) {
                    passDao.createOrUpdate(updated);
                }
                passCache.put(playerUuid, updated);

                int daysLeft = (int) Math.max(1L, ((newExpiry - nowMillis) + MILLIS_PER_DAY - 1L) / MILLIS_PER_DAY);
                List<String> cmds = cfg.instantCommands != null
                        ? cfg.instantCommands.stream()
                        .filter(c -> c != null && !c.isBlank())
                        .map(c -> c.replace("{days}", String.valueOf(cfg.durationDays))
                                .replace("{expires_days}", String.valueOf(daysLeft)))
                        .toList()
                        : List.of();
                return new ActivationResult(
                        true,
                        false,
                        cfg.durationDays,
                        daysLeft,
                        Math.max(0L, cfg.instantCoins),
                        cmds,
                        null
                );
            } catch (SQLException e) {
                activatedPaymentIds.remove(paymentId);
                e.printStackTrace();
                return ActivationResult.fail("DB error: " + e.getMessage());
            }
        }
    }

    /**
     * Atomically claims today's Monthly Pass reward (once per calendar day in configured timezone).
     * Persists {@code last_claim_day} under per-UUID stripe lock BEFORE returning rewards to grant,
     * making duplicate daily claims mathematically impossible.
     */
    public DailyClaimResult claimDaily(UUID playerUuid, String playerName, long nowMillis) {
        if (playerUuid == null) {
            return DailyClaimResult.fail("<color:#ff5555>Không xác định được người chơi!");
        }
        MonthlyPassConfig cfg = getConfig();
        if (!isEnabled() || cfg == null) {
            return DailyClaimResult.fail("<color:#ff5555>Hệ thống Thẻ Tháng hiện đang tạm tắt!");
        }
        if (passDao == null) {
            return DailyClaimResult.fail("<color:#ff5555>Database chưa sẵn sàng!");
        }

        synchronized (lockFor(playerUuid)) {
            try {
                MonthlyPass row = passDao.queryForId(playerUuid);
                if (row == null || row.getExpiresAt() <= nowMillis) {
                    return DailyClaimResult.fail("<color:#ff5555>Bạn chưa kích hoạt Thẻ Tháng hoặc thẻ đã hết hạn! Dùng <yellow>/bank pass <color:#ff5555>để mua.");
                }
                String today = currentDayKey(nowMillis);
                if (today.equals(row.getLastClaimDay())) {
                    return DailyClaimResult.fail("<yellow>Bạn đã nhận quà Thẻ Tháng hôm nay rồi! Hãy quay lại vào ngày mai (00:00 GMT+7).");
                }

                row.setLastClaimDay(today);
                row.setTotalDaysClaimed(row.getTotalDaysClaimed() + 1);
                if (playerName != null && !playerName.isBlank()) {
                    row.setPlayerName(playerName);
                }
                row.setUpdatedAt(nowMillis);
                passDao.update(row);
                passCache.put(playerUuid, row);

                int daysLeft = (int) Math.max(1L, ((row.getExpiresAt() - nowMillis) + MILLIS_PER_DAY - 1L) / MILLIS_PER_DAY);
                long coins = Math.max(0L, cfg.dailyCoins);
                List<String> cmds = cfg.dailyCommands != null
                        ? cfg.dailyCommands.stream()
                        .filter(c -> c != null && !c.isBlank())
                        .map(c -> c.replace("{days_left}", String.valueOf(daysLeft))
                                .replace("{claimed_days}", String.valueOf(row.getTotalDaysClaimed())))
                        .toList()
                        : List.of();
                return new DailyClaimResult(true, coins, cmds, daysLeft, row.getTotalDaysClaimed(), null);
            } catch (SQLException e) {
                e.printStackTrace();
                return DailyClaimResult.fail("<color:#ff5555>Lỗi khi nhận quà Thẻ Tháng, vui lòng thử lại sau!");
            }
        }
    }

    /**
     * Grants the claimed daily reward to the player (coins via configured coin provider + commands via PendingRewardService).
     */
    public void handlePlayerClaimCommand(Player player) {
        if (player == null || !org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            DailyClaimResult res = claimDaily(uuid, name, System.currentTimeMillis());
            if (!res.claimed()) {
                MessageUtil.sendMessage(uuid, res.message());
                return;
            }
            if (res.coinsGranted() > 0L && plugin.getPaymentService() != null
                    && plugin.getPaymentService().getHandlerRegistry() != null
                    && plugin.getPaymentService().getHandlerRegistry().getCoinHandler() != null) {
                int coinsInt = (int) Math.min(res.coinsGranted(), Integer.MAX_VALUE);
                try {
                    plugin.getPaymentService().getHandlerRegistry().getCoinHandler().give(uuid, coinsInt);
                } catch (Exception e) {
                    plugin.getLogger().severe("[SimpPay-Audit] Failed to grant Monthly Pass daily coins to " + name + ": " + e.getMessage());
                }
            }
            if (!res.commandsToRun().isEmpty() && plugin.getPendingRewardService() != null) {
                plugin.getPendingRewardService().dispatchOrQueue(
                        UUID.randomUUID(), uuid, name, "MONTHLY_PASS_DAILY", res.commandsToRun());
            }
            StringBuilder msg = new StringBuilder("<#34D399><bold>✦ Đã nhận quà Thẻ Tháng hôm nay!</bold>");
            if (res.coinsGranted() > 0L) {
                msg.append(" <gray>(<#FBBF24><bold>+").append(String.format("%,d xu", res.coinsGranted())).append("</bold><gray>)");
            }
            msg.append(" <#475569>┃ <gray>Còn <#38BDF8>").append(res.daysRemaining()).append(" ngày");
            MessageUtil.sendMessage(uuid, msg.toString());
        });
    }

    /**
     * Sends a subtle login reminder if the player has an unclaimed daily pass reward or pass is about to expire.
     */
    public void scheduleLoginReminder(Player player) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (player == null || plugin == null || !isEnabled()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        plugin.getFoliaLib().getScheduler().runLaterAsync(() -> {
            if (!player.isOnline() || !org.simpmc.simppay.hook.AuthGuardHook.isAuthenticated(player)) {
                return;
            }
            PassStatus status = getStatus(uuid, System.currentTimeMillis());
            if (!status.active()) {
                return;
            }
            MonthlyPassConfig cfg = getConfig();
            if (status.canClaimToday()) {
                MessageUtil.sendMessage(player,
                        "<#FBBF24><bold>✦ Thẻ Tháng VIP:</bold> <gray>Quà ngày hôm nay đã sẵn sàng! "
                                + "<click:run_command:'/bank pass claim'><hover:show_text:'<green>Bấm để nhận quà Thẻ Tháng ngay'>"
                                + "<#34D399><bold>[🎁 Nhận Ngay]</bold></hover></click>");
            }
            if (cfg != null && cfg.renewalReminderDays > 0 && status.daysRemaining() <= cfg.renewalReminderDays) {
                MessageUtil.sendMessage(player,
                        "<#F59E0B>⏰ Thẻ Tháng của bạn chỉ còn <white><bold>" + status.daysRemaining()
                                + " ngày</bold><#F59E0B>! "
                                + "<click:run_command:'/bank pass'><hover:show_text:'<yellow>Bấm để gia hạn cộng dồn ngày'>"
                                + "<#FBBF24><bold>[Gia Hạn Ngay]</bold></hover></click>");
            }
        }, 60L); // 3 seconds after join/login
    }

    public int deleteForPlayer(UUID playerUuid) {
        if (passDao == null || playerUuid == null) {
            return 0;
        }
        synchronized (lockFor(playerUuid)) {
            try {
                passCache.remove(playerUuid);
                return passDao.deleteById(playerUuid);
            } catch (SQLException e) {
                e.printStackTrace();
                return 0;
            }
        }
    }

    public boolean migrateUuid(UUID oldUuid, UUID newUuid, String newName) {
        if (passDao == null || oldUuid == null || newUuid == null) {
            return false;
        }
        try {
            MonthlyPass oldRow = passDao.queryForId(oldUuid);
            if (oldRow == null) {
                return false;
            }
            MonthlyPass targetRow = passDao.queryForId(newUuid);
            if (targetRow == null) {
                MonthlyPass moved = new MonthlyPass(
                        newUuid,
                        newName != null && !newName.isBlank() ? newName : oldRow.getPlayerName(),
                        oldRow.getExpiresAt(),
                        oldRow.getLastClaimDay(),
                        oldRow.getTotalDaysClaimed(),
                        oldRow.getPurchasesCount(),
                        oldRow.getLastPaymentId(),
                        oldRow.getIpHash(),
                        System.currentTimeMillis()
                );
                passDao.create(moved);
                passCache.put(newUuid, moved);
            } else {
                targetRow.setExpiresAt(Math.max(targetRow.getExpiresAt(), oldRow.getExpiresAt()));
                targetRow.setTotalDaysClaimed(targetRow.getTotalDaysClaimed() + oldRow.getTotalDaysClaimed());
                targetRow.setPurchasesCount(targetRow.getPurchasesCount() + oldRow.getPurchasesCount());
                if (newName != null && !newName.isBlank()) {
                    targetRow.setPlayerName(newName);
                }
                if (targetRow.getLastClaimDay() == null || (oldRow.getLastClaimDay() != null
                        && oldRow.getLastClaimDay().compareTo(targetRow.getLastClaimDay()) > 0)) {
                    targetRow.setLastClaimDay(oldRow.getLastClaimDay());
                }
                targetRow.setUpdatedAt(System.currentTimeMillis());
                passDao.update(targetRow);
                passCache.put(newUuid, targetRow);
            }
            passDao.deleteById(oldUuid);
            passCache.remove(oldUuid);
            return true;
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }
}
