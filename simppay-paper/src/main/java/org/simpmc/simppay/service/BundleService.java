package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.database.entities.BundlePurchase;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Manages direct-purchase VietQR bundles/packages with per-player lifetime or rolling-window limits
 * and idempotent purchase recording keyed by {@code paymentId}.
 */
public class BundleService {
    private static final long MILLIS_PER_DAY = 86_400_000L;

    public record BundleCheckResult(
            boolean allowed,
            String bundleId,
            BundlesConfig.BundleEntry bundle,
            long usedCount,
            long remainingCount,
            String errorMessage
    ) {
        public static BundleCheckResult ok(String id, BundlesConfig.BundleEntry entry, long used, long remaining) {
            return new BundleCheckResult(true, id, entry, used, remaining, null);
        }

        public static BundleCheckResult fail(String message) {
            return new BundleCheckResult(false, null, null, 0L, 0L, message);
        }
    }

    public record BundleStats(long totalPurchases, double totalRevenueVnd) {
    }

    private final Dao<BundlePurchase, UUID> purchaseDao;
    private final Supplier<BundlesConfig> configSupplier;
    private final java.util.concurrent.ConcurrentHashMap<UUID, CachedHistory> historyCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long CACHE_TTL_MILLIS = 30_000L;

    private record CachedHistory(long fetchedAtMillis, List<BundlePurchase> purchases) {
    }

    public BundleService(Dao<BundlePurchase, UUID> purchaseDao) {
        this(purchaseDao, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(BundlesConfig.class)
                : null);
    }

    public BundleService(Dao<BundlePurchase, UUID> purchaseDao, Supplier<BundlesConfig> configSupplier) {
        this.purchaseDao = purchaseDao;
        this.configSupplier = configSupplier;
    }

    public boolean isEnabled() {
        BundlesConfig cfg = configSupplier != null ? configSupplier.get() : null;
        return cfg != null && cfg.enabled && !getEnabledBundles().isEmpty();
    }

    public Map<String, BundlesConfig.BundleEntry> getEnabledBundles() {
        BundlesConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null || !cfg.enabled || cfg.bundles == null) {
            return Map.of();
        }
        Map<String, BundlesConfig.BundleEntry> out = new LinkedHashMap<>();
        for (Map.Entry<String, BundlesConfig.BundleEntry> e : cfg.bundles.entrySet()) {
            if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null
                    && e.getValue().isEnabled() && e.getValue().getPriceVnd() >= 1000L
                    && e.getValue().getPriceVnd() % 1000L == 0L) {
                out.put(e.getKey().trim(), e.getValue());
            }
        }
        return out;
    }

    public BundlesConfig.BundleEntry findEnabledBundle(String bundleId) {
        BundlesConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null || !cfg.enabled) {
            return null;
        }
        Map.Entry<String, BundlesConfig.BundleEntry> found = cfg.findBundle(bundleId);
        if (found == null || found.getValue() == null || !found.getValue().isEnabled()) {
            return null;
        }
        return found.getValue();
    }

    /**
     * Fetches all bundle purchases for a player in a single DB query (call from an async thread)
     * so UI renderers can read remaining limits with zero main-thread JDBC blocking.
     */
    public void preloadPlayerHistory(UUID playerUUID) {
        if (playerUUID == null || purchaseDao == null) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            if (historyCache.size() > 500) {
                historyCache.entrySet().removeIf(e -> (now - e.getValue().fetchedAtMillis()) > CACHE_TTL_MILLIS);
            }
            List<BundlePurchase> list = purchaseDao.queryBuilder()
                    .where()
                    .eq("player_uuid", playerUUID)
                    .query();
            historyCache.put(playerUUID, new CachedHistory(now, list));
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    /**
     * Non-blocking count lookup for GUI rendering (returns 0 if cache not yet warmed; authoritative
     * DB verification still runs asynchronously in {@link #checkPurchaseAllowed} before creating any order).
     */
    public long getCachedPlayerPurchaseCount(UUID playerUUID, String bundleId, int cooldownDays, long nowMillis) {
        if (playerUUID == null || bundleId == null || bundleId.isBlank()) {
            return 0L;
        }
        CachedHistory cached = historyCache.get(playerUUID);
        if (cached == null || (nowMillis - cached.fetchedAtMillis()) > CACHE_TTL_MILLIS) {
            return 0L;
        }
        long cutoff = cooldownDays > 0 ? (nowMillis - cooldownDays * MILLIS_PER_DAY) : Long.MIN_VALUE;
        long count = 0L;
        for (BundlePurchase p : cached.purchases()) {
            if (bundleId.equals(p.getBundleId()) && p.getTimestamp() >= cutoff) {
                count++;
            }
        }
        return count;
    }

    public BundleCheckResult checkPurchaseAllowed(UUID playerUUID, String rawBundleId) {
        return checkPurchaseAllowed(playerUUID, null, rawBundleId, System.currentTimeMillis());
    }

    public BundleCheckResult checkPurchaseAllowed(UUID playerUUID, String rawBundleId, long nowMillis) {
        return checkPurchaseAllowed(playerUUID, null, rawBundleId, nowMillis);
    }

    public BundleCheckResult checkPurchaseAllowed(UUID playerUUID, String ipHash, String rawBundleId, long nowMillis) {
        BundlesConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null || !cfg.enabled) {
            return BundleCheckResult.fail("<color:#ff5555>Cửa hàng Gói Nạp hiện đang tạm tắt!");
        }
        Map.Entry<String, BundlesConfig.BundleEntry> found = cfg.findBundle(rawBundleId);
        if (found == null || found.getValue() == null || !found.getValue().isEnabled()) {
            String safeId = org.simpmc.simppay.util.MessageUtil.escapeUserInput(rawBundleId);
            return BundleCheckResult.fail("<color:#ff5555>Không tìm thấy gói nạp <white>" + safeId + "<color:#ff5555>!");
        }
        String bundleId = found.getKey();
        BundlesConfig.BundleEntry entry = found.getValue();
        if (entry.getPriceVnd() < 1000L || entry.getPriceVnd() % 1000L != 0L) {
            return BundleCheckResult.fail("<color:#ff5555>Cấu hình giá của gói <white>" + bundleId + " <color:#ff5555>không hợp lệ!");
        }

        int maxPerPlayer = entry.getMaxPurchasesPerPlayer();
        long used = getPlayerPurchaseCount(playerUUID, bundleId, entry.getCooldownDays(), nowMillis);
        if (maxPerPlayer > 0 && used >= maxPerPlayer) {
            String periodText = entry.getCooldownDays() > 0
                    ? (" trong " + entry.getCooldownDays() + " ngày qua")
                    : "";
            return BundleCheckResult.fail("<color:#ff5555>Bạn đã đạt giới hạn mua gói này (<white>"
                    + used + "/" + maxPerPlayer + "<color:#ff5555>" + periodText + ")!");
        }

        int maxPerIp = entry.getMaxPurchasesPerIp();
        if (maxPerIp > 0 && ipHash != null && !ipHash.isBlank()) {
            long ipUsed = getIpPurchaseCount(ipHash, bundleId, entry.getCooldownDays(), nowMillis);
            if (ipUsed >= maxPerIp) {
                String periodText = entry.getCooldownDays() > 0
                        ? (" trong " + entry.getCooldownDays() + " ngày qua")
                        : "";
                return BundleCheckResult.fail("<color:#ff5555>Địa chỉ IP này đã đạt giới hạn mua gói này (<white>"
                        + ipUsed + "/" + maxPerIp + "<color:#ff5555>" + periodText + ")!");
            }
        }

        long remaining = maxPerPlayer > 0 ? Math.max(0L, maxPerPlayer - used) : -1L;
        return BundleCheckResult.ok(bundleId, entry, used, remaining);
    }

    public long getPlayerPurchaseCount(UUID playerUUID, String bundleId, int cooldownDays, long nowMillis) {
        if (playerUUID == null || bundleId == null || bundleId.isBlank() || purchaseDao == null) {
            return 0L;
        }
        try {
            var where = purchaseDao.queryBuilder().where()
                    .eq("player_uuid", playerUUID).and()
                    .eq("bundle_id", bundleId);
            if (cooldownDays > 0) {
                long cutoff = nowMillis - (cooldownDays * MILLIS_PER_DAY);
                where.and().ge("timestamp", cutoff);
            }
            return where.countOf();
        } catch (SQLException e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getIpPurchaseCount(String ipHash, String bundleId, int cooldownDays, long nowMillis) {
        if (ipHash == null || ipHash.isBlank() || bundleId == null || bundleId.isBlank() || purchaseDao == null) {
            return 0L;
        }
        try {
            var where = purchaseDao.queryBuilder().where()
                    .eq("ip_hash", ipHash).and()
                    .eq("bundle_id", bundleId);
            if (cooldownDays > 0) {
                long cutoff = nowMillis - (cooldownDays * MILLIS_PER_DAY);
                where.and().ge("timestamp", cutoff);
            }
            return where.countOf();
        } catch (SQLException e) {
            e.printStackTrace();
            return 0L;
        }
    }

    /**
     * Atomically validates bundle eligibility (enabled, paid amount >= bundle price, per-player & per-IP limits,
     * paymentId idempotency) AND persists the {@link BundlePurchase} row under one synchronized lock.
     * Closes the TOCTOU race where two concurrent orders (e.g., self + gift) could both pass limit checks.
     */
    public synchronized BundleCheckResult tryClaimPurchase(
            UUID paymentId,
            UUID playerUUID,
            String playerName,
            String rawBundleId,
            double paidVnd,
            String ipHash,
            long nowMillis
    ) {
        if (paymentId == null || playerUUID == null || rawBundleId == null || rawBundleId.isBlank()) {
            return BundleCheckResult.fail("<color:#ff5555>Thông tin gói nạp không hợp lệ!");
        }
        if (purchaseDao != null) {
            try {
                if (purchaseDao.idExists(paymentId)) {
                    return BundleCheckResult.fail("<color:#ff5555>Giao dịch gói nạp này đã được ghi nhận trước đó!");
                }
            } catch (SQLException e) {
                e.printStackTrace();
                return BundleCheckResult.fail("<color:#ff5555>Không thể kiểm tra lịch sử gói nạp lúc này!");
            }
        }
        BundleCheckResult eligibility = checkPurchaseAllowed(playerUUID, ipHash, rawBundleId, nowMillis);
        if (!eligibility.allowed() || eligibility.bundle() == null) {
            return eligibility;
        }
        long paidLong = Math.round(paidVnd);
        if (paidLong < eligibility.bundle().getPriceVnd()) {
            return BundleCheckResult.fail("Paid " + paidLong + "đ < bundle price " + eligibility.bundle().getPriceVnd() + "đ");
        }
        boolean recorded = recordPurchase(paymentId, playerUUID, playerName, eligibility.bundleId(), paidVnd, ipHash, nowMillis);
        if (!recorded) {
            return BundleCheckResult.fail("Could not persist bundle purchase for payment=" + paymentId);
        }
        return eligibility;
    }

    /**
     * Records a completed bundle purchase idempotently by paymentId.
     * Returns {@code true} if recorded now, {@code false} if already recorded or error.
     */
    public synchronized boolean recordPurchase(UUID paymentId, UUID playerUUID, String playerName, String bundleId, double paidVnd) {
        return recordPurchase(paymentId, playerUUID, playerName, bundleId, paidVnd, null, System.currentTimeMillis());
    }

    public synchronized boolean recordPurchase(UUID paymentId, UUID playerUUID, String playerName, String bundleId, double paidVnd, long nowMillis) {
        return recordPurchase(paymentId, playerUUID, playerName, bundleId, paidVnd, null, nowMillis);
    }

    public synchronized boolean recordPurchase(UUID paymentId, UUID playerUUID, String playerName, String bundleId, double paidVnd, String ipHash, long nowMillis) {
        if (paymentId == null || playerUUID == null || bundleId == null || bundleId.isBlank()) {
            return false;
        }
        if (purchaseDao == null) {
            return true;
        }
        try {
            if (purchaseDao.idExists(paymentId)) {
                return false;
            }
            BundlePurchase purchase = new BundlePurchase(
                    paymentId,
                    bundleId.trim(),
                    playerUUID,
                    playerName != null ? playerName : playerUUID.toString(),
                    paidVnd,
                    nowMillis,
                    (ipHash != null && !ipHash.isBlank()) ? ipHash : null
            );
            purchaseDao.create(purchase);
            historyCache.remove(playerUUID);
            return true;
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public int deleteAllForPlayer(UUID playerUUID) {
        if (purchaseDao == null || playerUUID == null) {
            return 0;
        }
        try {
            var db = purchaseDao.deleteBuilder();
            db.where().eq("player_uuid", playerUUID);
            int deleted = db.delete();
            historyCache.remove(playerUUID);
            return deleted;
        } catch (SQLException e) {
            e.printStackTrace();
            return 0;
        }
    }

    public void invalidatePlayerCache(UUID playerUUID) {
        if (playerUUID != null) {
            historyCache.remove(playerUUID);
        }
    }

    public BundleStats getBundleStats() {
        if (purchaseDao == null) {
            return new BundleStats(0L, 0.0);
        }
        try {
            var qb = purchaseDao.queryBuilder();
            qb.selectRaw("COUNT(*)", "COALESCE(SUM(price_vnd), 0)");
            try (var results = qb.queryRaw()) {
                String[] row = results.getFirstResult();
                if (row != null && row.length >= 2) {
                    long count = row[0] != null ? Long.parseLong(row[0]) : 0L;
                    double sum = row[1] != null ? Double.parseDouble(row[1]) : 0.0;
                    return new BundleStats(count, sum);
                }
            }
            return new BundleStats(0L, 0.0);
        } catch (Exception e) {
            e.printStackTrace();
            return new BundleStats(0L, 0.0);
        }
    }
}
