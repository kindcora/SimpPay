package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.CouponConfig;
import org.simpmc.simppay.database.entities.CouponUsage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Manages promo coupons & creator/affiliate referral codes with DB-backed usage limits,
 * idempotent redemption recording per paymentID, and creator commission reporting.
 */
public class CouponService {
    private static final DateTimeFormatter EXPIRY_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    public record ValidationResult(
            boolean valid,
            String normalizedCode,
            CouponConfig.CouponEntry entry,
            String errorMessage
    ) {
        public static ValidationResult ok(String code, CouponConfig.CouponEntry entry) {
            return new ValidationResult(true, code, entry, null);
        }

        public static ValidationResult fail(String message) {
            return new ValidationResult(false, null, null, message);
        }
    }

    public record RedemptionResult(
            boolean applied,
            String code,
            String creatorName,
            long bonusCoins,
            double commissionVnd,
            List<String> bonusCommands
    ) {
        public static RedemptionResult none() {
            return new RedemptionResult(false, null, null, 0L, 0.0, Collections.emptyList());
        }
    }

    public record CreatorSummary(
            String creatorName,
            long usesCount,
            double totalRevenueVnd,
            double totalCommissionVnd,
            long totalBonusCoins
    ) {
    }

    private final Dao<CouponUsage, UUID> usageDao;
    private final Supplier<CouponConfig> configSupplier;
    private final Supplier<org.simpmc.simppay.config.types.SecurityConfig> securityConfigSupplier;
    private final java.util.function.Function<String, String> creatorIpHashLookup;
    private final ConcurrentHashMap<UUID, String> activePlayerCodes = new ConcurrentHashMap<>();

    public CouponService(Dao<CouponUsage, UUID> usageDao) {
        this(
                usageDao,
                () -> ConfigManager.getInstance() != null
                        ? ConfigManager.getInstance().getConfig(CouponConfig.class)
                        : null,
                () -> ConfigManager.getInstance() != null
                        ? ConfigManager.getInstance().getConfig(org.simpmc.simppay.config.types.SecurityConfig.class)
                        : null,
                CouponService::lookupCreatorLastIpHash
        );
    }

    public CouponService(Dao<CouponUsage, UUID> usageDao, Supplier<CouponConfig> configSupplier) {
        this(usageDao, configSupplier, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(org.simpmc.simppay.config.types.SecurityConfig.class)
                : null, CouponService::lookupCreatorLastIpHash);
    }

    public CouponService(
            Dao<CouponUsage, UUID> usageDao,
            Supplier<CouponConfig> configSupplier,
            Supplier<org.simpmc.simppay.config.types.SecurityConfig> securityConfigSupplier,
            java.util.function.Function<String, String> creatorIpHashLookup
    ) {
        this.usageDao = usageDao;
        this.configSupplier = configSupplier;
        this.securityConfigSupplier = securityConfigSupplier;
        this.creatorIpHashLookup = creatorIpHashLookup;
    }

    private static String lookupCreatorLastIpHash(String creatorName) {
        if (creatorName == null || creatorName.isBlank()) {
            return null;
        }
        org.simpmc.simppay.SPPlugin plugin = org.simpmc.simppay.SPPlugin.getInstance();
        if (plugin == null || plugin.getDatabaseService() == null || plugin.getDatabaseService().getPlayerService() == null) {
            return null;
        }
        org.simpmc.simppay.database.entities.SPPlayer creatorPlayer =
                plugin.getDatabaseService().getPlayerService().findByName(creatorName.trim());
        return creatorPlayer != null ? creatorPlayer.getLastIpHash() : null;
    }

    public String getActiveCode(UUID playerUUID) {
        return playerUUID != null ? activePlayerCodes.get(playerUUID) : null;
    }

    public void clearActiveCode(UUID playerUUID) {
        if (playerUUID != null) {
            activePlayerCodes.remove(playerUUID);
        }
    }

    /**
     * Checks whether an actor (such as a gift buyer) is attempting to self-refer their own Creator code.
     */
    public boolean isCreatorSelfReferral(String rawCode, String actorName) {
        if (rawCode == null || rawCode.isBlank() || actorName == null || actorName.isBlank()) {
            return false;
        }
        CouponConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null) {
            return false;
        }
        Map.Entry<String, CouponConfig.CouponEntry> found = cfg.findCode(rawCode);
        if (found == null || found.getValue() == null || !found.getValue().isCreatorCode()) {
            return false;
        }
        org.simpmc.simppay.config.types.SecurityConfig secCfg = securityConfigSupplier != null
                ? securityConfigSupplier.get()
                : null;
        boolean blockSelf = secCfg == null || secCfg.blockCreatorSelfReferralSameIp;
        return blockSelf && actorName.trim().equalsIgnoreCase(found.getValue().getCreatorName().trim());
    }

    /**
     * Clears a buyer's active coupon code after a gift redemption if the code has usage limits
     * (keeps unlimited Creator referral codes sticky).
     */
    public void clearActiveCodeIfLimited(UUID buyerUUID, String rawCode) {
        if (buyerUUID == null || rawCode == null || rawCode.isBlank()) {
            return;
        }
        CouponConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null) {
            return;
        }
        Map.Entry<String, CouponConfig.CouponEntry> found = cfg.findCode(rawCode);
        if (found != null && found.getValue() != null
                && (found.getValue().getMaxUsesPerPlayer() > 0 || found.getValue().getMaxUsesPerIp() > 0)) {
            activePlayerCodes.remove(buyerUUID, found.getKey());
        }
    }

    /**
     * Validates and binds a coupon/creator code to the player's next deposit session.
     * Passing amountVnd <= 0 skips the minAmount check (so a player can apply a code before picking an amount).
     */
    public ValidationResult selectCodeForPlayer(UUID playerUUID, String rawCode) {
        return selectCodeForPlayer(playerUUID, null, null, rawCode, 0.0, ZonedDateTime.now());
    }

    public ValidationResult selectCodeForPlayer(UUID playerUUID, String rawCode, double previewAmountVnd, ZonedDateTime now) {
        return selectCodeForPlayer(playerUUID, null, null, rawCode, previewAmountVnd, now);
    }

    public ValidationResult selectCodeForPlayer(
            UUID playerUUID,
            String playerName,
            String ipHash,
            String rawCode,
            double previewAmountVnd,
            ZonedDateTime now
    ) {
        ValidationResult validation = validate(playerUUID, playerName, ipHash, rawCode, previewAmountVnd, now);
        if (validation.valid() && playerUUID != null) {
            if (activePlayerCodes.size() > 5_000) {
                activePlayerCodes.keySet().removeIf(uid -> {
                    try {
                        return org.bukkit.Bukkit.getServer() != null && org.bukkit.Bukkit.getPlayer(uid) == null;
                    } catch (Throwable ignored) {
                        return false;
                    }
                });
            }
            activePlayerCodes.put(playerUUID, validation.normalizedCode());
        }
        return validation;
    }

    public ValidationResult validate(UUID playerUUID, String rawCode, double amountVnd) {
        return validate(playerUUID, null, null, rawCode, amountVnd, ZonedDateTime.now());
    }

    public ValidationResult validate(UUID playerUUID, String rawCode, double amountVnd, ZonedDateTime now) {
        return validate(playerUUID, null, null, rawCode, amountVnd, now);
    }

    public ValidationResult validate(
            UUID playerUUID,
            String playerName,
            String ipHash,
            String rawCode,
            double amountVnd,
            ZonedDateTime now
    ) {
        CouponConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null || !cfg.enabled) {
            return ValidationResult.fail("<color:#ff5555>Hệ thống mã khuyến mãi hiện đang tạm tắt!");
        }
        if (rawCode == null || rawCode.isBlank()) {
            return ValidationResult.fail("<color:#ff5555>Vui lòng nhập mã khuyến mãi hợp lệ!");
        }
        Map.Entry<String, CouponConfig.CouponEntry> found = cfg.findCode(rawCode);
        if (found == null || found.getValue() == null || !found.getValue().isEnabled()) {
            String safeCode = org.simpmc.simppay.util.MessageUtil.escapeUserInput(rawCode.trim().toUpperCase(Locale.ROOT));
            return ValidationResult.fail("<color:#ff5555>Mã <white>" + safeCode + " <color:#ff5555>không tồn tại hoặc đã tắt!");
        }
        String code = found.getKey();
        CouponConfig.CouponEntry entry = found.getValue();

        // Creator self-referral anti-abuse check (name match + same-IP alt match on cracked servers)
        if (entry.isCreatorCode()) {
            org.simpmc.simppay.config.types.SecurityConfig secCfg = securityConfigSupplier != null
                    ? securityConfigSupplier.get()
                    : null;
            boolean blockSelf = secCfg == null || secCfg.blockCreatorSelfReferralSameIp;
            if (blockSelf) {
                String creatorName = entry.getCreatorName().trim();
                if (playerName != null && !playerName.isBlank() && playerName.trim().equalsIgnoreCase(creatorName)) {
                    return ValidationResult.fail("<color:#ff5555>Bạn không thể tự sử dụng mã Creator của chính mình!");
                }
                if (ipHash != null && !ipHash.isBlank() && creatorIpHashLookup != null) {
                    String creatorIpHash = creatorIpHashLookup.apply(creatorName);
                    if (creatorIpHash != null && !creatorIpHash.isBlank() && creatorIpHash.equals(ipHash)) {
                        return ValidationResult.fail("<color:#ff5555>Không thể sử dụng mã Creator <white>" + code
                                + " <color:#ff5555>từ cùng địa chỉ IP với Creator!");
                    }
                }
            }
        }

        // Expiration check
        if (entry.getExpiresAt() != null && !entry.getExpiresAt().isBlank()) {
            try {
                LocalDateTime expiryLocal = LocalDateTime.parse(entry.getExpiresAt().trim(), EXPIRY_FMT);
                ZonedDateTime expiryZoned = expiryLocal.atZone(cfg.resolveZoneId());
                ZonedDateTime checkNow = (now != null ? now : ZonedDateTime.now()).withZoneSameInstant(cfg.resolveZoneId());
                if (checkNow.isAfter(expiryZoned)) {
                    return ValidationResult.fail("<color:#ff5555>Mã <white>" + code + " <color:#ff5555>đã hết hạn sử dụng!");
                }
            } catch (Exception ignored) {
                // Invalid date format -> treat as expired for safety
                return ValidationResult.fail("<color:#ff5555>Mã <white>" + code + " <color:#ff5555>có định dạng hạn sử dụng không hợp lệ!");
            }
        }

        // Minimum amount check (when deposit amount is known)
        if (amountVnd > 0.0 && entry.getMinAmount() > 0L && Math.round(amountVnd) < entry.getMinAmount()) {
            return ValidationResult.fail("<color:#ff5555>Mã <white>" + code + " <color:#ff5555>chỉ áp dụng cho giao dịch tối thiểu <yellow>"
                    + String.format("%,dđ", entry.getMinAmount()) + "<color:#ff5555>!");
        }

        // DB usage limits
        if (usageDao != null) {
            try {
                if (entry.getMaxTotalUses() > 0) {
                    long totalUses = usageDao.queryBuilder().where().eq("code", code).countOf();
                    if (totalUses >= entry.getMaxTotalUses()) {
                        return ValidationResult.fail("<color:#ff5555>Mã <white>" + code + " <color:#ff5555>đã hết lượt sử dụng toàn server!");
                    }
                }
                if (playerUUID != null && entry.getMaxUsesPerPlayer() > 0) {
                    long playerUses = usageDao.queryBuilder().where()
                            .eq("code", code).and()
                            .eq("player_uuid", playerUUID).countOf();
                    if (playerUses >= entry.getMaxUsesPerPlayer()) {
                        return ValidationResult.fail("<color:#ff5555>Bạn đã dùng hết lượt cho mã <white>" + code + "<color:#ff5555>!");
                    }
                }
                if (ipHash != null && !ipHash.isBlank() && entry.getMaxUsesPerIp() > 0) {
                    long ipUses = usageDao.queryBuilder().where()
                            .eq("code", code).and()
                            .eq("ip_hash", ipHash).countOf();
                    if (ipUses >= entry.getMaxUsesPerIp()) {
                        return ValidationResult.fail("<color:#ff5555>Địa chỉ IP này đã dùng hết lượt cho mã <white>" + code + "<color:#ff5555>!");
                    }
                }
            } catch (SQLException e) {
                e.printStackTrace();
                return ValidationResult.fail("<color:#ff5555>Không thể kiểm tra lượt sử dụng mã lúc này, vui lòng thử lại!");
            }
        }

        return ValidationResult.ok(code, entry);
    }

    public static long computeBonusCoins(long baseCoins, CouponConfig.CouponEntry entry) {
        if (entry == null) {
            return 0L;
        }
        long pctBonus = 0L;
        if (baseCoins > 0L && Double.isFinite(entry.getBonusPercent()) && entry.getBonusPercent() > 0.0) {
            pctBonus = BigDecimal.valueOf(baseCoins)
                    .multiply(BigDecimal.valueOf(entry.getBonusPercent()))
                    .divide(BigDecimal.valueOf(100L), 10, RoundingMode.HALF_UP)
                    .longValue();
        }
        long flatBonus = Math.max(0L, entry.getBonusCoins());
        return Math.max(0L, pctBonus + flatBonus);
    }

    public static double computeCommissionVnd(double amountVnd, CouponConfig.CouponEntry entry) {
        if (entry == null || !entry.isCreatorCode() || !Double.isFinite(amountVnd) || amountVnd <= 0.0) {
            return 0.0;
        }
        if (!Double.isFinite(entry.getCreatorCommissionPercent()) || entry.getCreatorCommissionPercent() <= 0.0) {
            return 0.0;
        }
        return BigDecimal.valueOf(amountVnd)
                .multiply(BigDecimal.valueOf(entry.getCreatorCommissionPercent()))
                .divide(BigDecimal.valueOf(100L), 2, RoundingMode.HALF_UP)
                .doubleValue();
    }

    /**
     * Atomically validates and records a coupon/creator redemption for a COMPLETED payment.
     * Idempotent by {@code paymentID} so duplicate calls can never grant duplicate bonuses.
     */
    public RedemptionResult redeemOnSuccess(
            UUID paymentID,
            UUID playerUUID,
            String playerName,
            String rawCode,
            double paidAmountVnd,
            long baseCoins
    ) {
        return redeemOnSuccess(paymentID, playerUUID, playerName, null, rawCode, paidAmountVnd, baseCoins, ZonedDateTime.now());
    }

    public synchronized RedemptionResult redeemOnSuccess(
            UUID paymentID,
            UUID playerUUID,
            String playerName,
            String rawCode,
            double paidAmountVnd,
            long baseCoins,
            ZonedDateTime now
    ) {
        return redeemOnSuccess(paymentID, playerUUID, playerName, null, rawCode, paidAmountVnd, baseCoins, now);
    }

    public synchronized RedemptionResult redeemOnSuccess(
            UUID paymentID,
            UUID playerUUID,
            String playerName,
            String ipHash,
            String rawCode,
            double paidAmountVnd,
            long baseCoins,
            ZonedDateTime now
    ) {
        if (paymentID == null || playerUUID == null || rawCode == null || rawCode.isBlank()) {
            return RedemptionResult.none();
        }
        try {
            if (usageDao != null && usageDao.idExists(paymentID)) {
                return RedemptionResult.none();
            }
        } catch (SQLException e) {
            e.printStackTrace();
            return RedemptionResult.none();
        }

        ValidationResult validation = validate(playerUUID, playerName, ipHash, rawCode, paidAmountVnd, now);
        if (!validation.valid()) {
            return RedemptionResult.none();
        }
        CouponConfig.CouponEntry entry = validation.entry();
        long bonusCoins = computeBonusCoins(baseCoins, entry);
        double commissionVnd = computeCommissionVnd(paidAmountVnd, entry);
        String creator = entry.isCreatorCode() ? entry.getCreatorName().trim() : null;
        List<String> commands = entry.getBonusCommands() != null
                ? entry.getBonusCommands().stream().filter(c -> c != null && !c.isBlank()).toList()
                : Collections.emptyList();

        if (usageDao != null) {
            try {
                CouponUsage usage = new CouponUsage(
                        paymentID,
                        validation.normalizedCode(),
                        creator,
                        playerUUID,
                        playerName != null ? playerName : playerUUID.toString(),
                        paidAmountVnd,
                        bonusCoins,
                        commissionVnd,
                        now != null ? now.toInstant().toEpochMilli() : System.currentTimeMillis(),
                        (ipHash != null && !ipHash.isBlank()) ? ipHash : null
                );
                usageDao.create(usage);
            } catch (SQLException e) {
                e.printStackTrace();
                return RedemptionResult.none();
            }
        }

        // Clear player's active code if it has a per-player limit and is now exhausted (keep unlimited Creator codes sticky!)
        if (entry.getMaxUsesPerPlayer() > 0 && usageDao != null) {
            try {
                long playerUses = usageDao.queryBuilder().where()
                        .eq("code", validation.normalizedCode()).and()
                        .eq("player_uuid", playerUUID).countOf();
                if (playerUses >= entry.getMaxUsesPerPlayer()) {
                    activePlayerCodes.remove(playerUUID, validation.normalizedCode());
                }
            } catch (SQLException ignored) {
            }
        }

        return new RedemptionResult(true, validation.normalizedCode(), creator, bonusCoins, commissionVnd, commands);
    }

    public int deleteAllForPlayer(UUID playerUUID) {
        if (usageDao == null || playerUUID == null) {
            return 0;
        }
        try {
            var db = usageDao.deleteBuilder();
            db.where().eq("player_uuid", playerUUID);
            activePlayerCodes.remove(playerUUID);
            return db.delete();
        } catch (SQLException e) {
            e.printStackTrace();
            return 0;
        }
    }

    public List<CreatorSummary> getCreatorSummaries(String filterCreatorName) {
        if (usageDao == null) {
            return List.of();
        }
        try {
            String filterLower = (filterCreatorName != null && !filterCreatorName.isBlank()
                    && !"all".equalsIgnoreCase(filterCreatorName.trim()))
                    ? filterCreatorName.trim().toLowerCase(Locale.ROOT)
                    : null;

            var qb = usageDao.queryBuilder();
            qb.selectRaw(
                    "creator_name",
                    "COUNT(*)",
                    "COALESCE(SUM(amount_vnd), 0)",
                    "COALESCE(SUM(commission_vnd), 0)",
                    "COALESCE(SUM(bonus_coins), 0)"
            );
            qb.where().isNotNull("creator_name").and().ne("creator_name", "");
            qb.groupBy("creator_name");

            Map<String, double[]> sums = new LinkedHashMap<>();
            Map<String, long[]> counts = new LinkedHashMap<>();
            try (var results = qb.queryRaw()) {
                for (String[] row : results) {
                    if (row == null || row.length < 5 || row[0] == null || row[0].isBlank()) {
                        continue;
                    }
                    String creator = row[0].trim();
                    if (filterLower != null && !creator.toLowerCase(Locale.ROOT).equals(filterLower)) {
                        continue;
                    }
                    long uses = row[1] != null ? Long.parseLong(row[1]) : 0L;
                    double rev = row[2] != null ? Double.parseDouble(row[2]) : 0.0;
                    double comm = row[3] != null ? Double.parseDouble(row[3]) : 0.0;
                    long bonus = row[4] != null ? (long) Double.parseDouble(row[4]) : 0L;

                    sums.computeIfAbsent(creator, k -> new double[2]);
                    counts.computeIfAbsent(creator, k -> new long[2]);
                    sums.get(creator)[0] += rev;
                    sums.get(creator)[1] += comm;
                    counts.get(creator)[0] += uses;
                    counts.get(creator)[1] += bonus;
                }
            }

            List<CreatorSummary> out = new ArrayList<>();
            for (String creator : sums.keySet()) {
                double[] s = sums.get(creator);
                long[] c = counts.get(creator);
                out.add(new CreatorSummary(creator, c[0], s[0], s[1], c[1]));
            }
            out.sort(Comparator.comparingDouble(CreatorSummary::totalRevenueVnd).reversed());
            return out;
        } catch (Exception e) {
            e.printStackTrace();
            return List.of();
        }
    }

    public long getTotalUsageCount() {
        if (usageDao == null) {
            return 0L;
        }
        try {
            return usageDao.countOf();
        } catch (SQLException e) {
            return 0L;
        }
    }
}
