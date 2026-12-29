package org.simpmc.simppay.service;

import org.bukkit.Bukkit;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.VipTierConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.service.database.PlayerDataService;
import org.simpmc.simppay.service.database.PlayerService;
import org.simpmc.simppay.util.MessageUtil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Automatic cumulative VIP tier progression engine.
 * <p>
 * Computes live progress bars and permanent coin-bonus multipliers in O(N) without hitting the DB on
 * the main thread, and grants one-time rank-up rewards idempotently using {@code player_data} keys
 * guarded by fixed 64-stripe per-UUID locks (zero memory leaks, zero duplicate rank-up execution).
 */
public class VipTierService {
    private static final String CLAIM_KEY_PREFIX = "vip_tier_";
    private static final int LOCK_STRIPES = 64;

    public record VipStatus(
            VipTierConfig.VipTierEntry currentTier,
            VipTierConfig.VipTierEntry nextTier,
            long totalSpentVnd,
            long remainingToNextVnd,
            double progressPercent,
            double bonusPercent
    ) {
        public boolean hasCurrentTier() {
            return currentTier != null;
        }

        public boolean isMaxTier() {
            return currentTier != null && nextTier == null;
        }

        public String currentTierId() {
            return currentTier != null ? currentTier.getId() : "none";
        }

        public String currentTierDisplayName() {
            return currentTier != null && currentTier.getDisplayName() != null
                    ? currentTier.getDisplayName()
                    : "<#94A3B8>Thành Viên";
        }

        public String formattedBonusPercent() {
            if (bonusPercent <= 0.0 || !Double.isFinite(bonusPercent)) {
                return "0";
            }
            return BigDecimal.valueOf(bonusPercent).stripTrailingZeros().toPlainString();
        }
    }

    private final PlayerService playerService;
    private final PlayerDataService playerDataService;
    private final PendingRewardService pendingRewardService;
    private final Supplier<VipTierConfig> configSupplier;
    private final Object[] stripeLocks = new Object[LOCK_STRIPES];

    public VipTierService(
            PlayerService playerService,
            PlayerDataService playerDataService,
            PendingRewardService pendingRewardService
    ) {
        this(
                playerService,
                playerDataService,
                pendingRewardService,
                () -> ConfigManager.getInstance() != null
                        ? ConfigManager.getInstance().getConfig(VipTierConfig.class)
                        : null
        );
    }

    public VipTierService(
            PlayerService playerService,
            PlayerDataService playerDataService,
            PendingRewardService pendingRewardService,
            Supplier<VipTierConfig> configSupplier
    ) {
        this.playerService = playerService;
        this.playerDataService = playerDataService;
        this.pendingRewardService = pendingRewardService;
        this.configSupplier = configSupplier;
        for (int i = 0; i < LOCK_STRIPES; i++) {
            stripeLocks[i] = new Object();
        }
    }

    private Object lockFor(UUID playerUuid) {
        int idx = Math.floorMod(playerUuid != null ? playerUuid.hashCode() : 0, LOCK_STRIPES);
        return stripeLocks[idx];
    }

    public boolean isEnabled() {
        VipTierConfig cfg = configSupplier != null ? configSupplier.get() : null;
        return cfg != null && cfg.enabled && !cfg.getSortedValidTiers().isEmpty();
    }

    public VipStatus resolveStatus(long totalSpentVnd) {
        long safeSpent = Math.max(0L, totalSpentVnd);
        VipTierConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null || !cfg.enabled) {
            return new VipStatus(null, null, safeSpent, 0L, 0.0, 0.0);
        }
        List<VipTierConfig.VipTierEntry> tiers = cfg.getSortedValidTiers();
        if (tiers.isEmpty()) {
            return new VipStatus(null, null, safeSpent, 0L, 0.0, 0.0);
        }

        VipTierConfig.VipTierEntry current = null;
        VipTierConfig.VipTierEntry next = null;
        for (VipTierConfig.VipTierEntry entry : tiers) {
            if (safeSpent >= entry.getRequiredVnd()) {
                current = entry;
            } else {
                next = entry;
                break;
            }
        }

        double bonus = (current != null && Double.isFinite(current.getBonusPercent()) && current.getBonusPercent() > 0.0)
                ? current.getBonusPercent()
                : 0.0;

        if (next == null) {
            return new VipStatus(current, null, safeSpent, 0L, 100.0, bonus);
        }

        long floor = current != null ? current.getRequiredVnd() : 0L;
        long span = Math.max(1L, next.getRequiredVnd() - floor);
        long progressed = Math.max(0L, safeSpent - floor);
        double pct = Math.min(100.0, Math.max(0.0, (progressed * 100.0) / span));
        long remaining = Math.max(0L, next.getRequiredVnd() - safeSpent);
        return new VipStatus(current, next, safeSpent, remaining, pct, bonus);
    }

    public static long computeVipBonusCoins(long baseCoins, double bonusPercent) {
        if (baseCoins <= 0L || !Double.isFinite(bonusPercent) || bonusPercent <= 0.0) {
            return 0L;
        }
        return BigDecimal.valueOf(baseCoins)
                .multiply(BigDecimal.valueOf(bonusPercent))
                .divide(BigDecimal.valueOf(100L), 10, RoundingMode.HALF_UP)
                .longValue();
    }

    public static String buildProgressBar(double progressPercent, int segments) {
        int safeSeg = Math.max(4, Math.min(20, segments));
        double clamped = Double.isFinite(progressPercent) ? Math.max(0.0, Math.min(100.0, progressPercent)) : 0.0;
        int filled = (int) Math.round((clamped / 100.0) * safeSeg);
        StringBuilder sb = new StringBuilder();
        if (filled > 0) {
            sb.append("<#FBBF24>");
            for (int i = 0; i < filled; i++) {
                sb.append('━');
            }
        }
        if (filled < safeSeg) {
            sb.append("<#334155>");
            for (int i = filled; i < safeSeg; i++) {
                sb.append('━');
            }
        }
        return sb.toString();
    }

    /**
     * Checks whether the player crossed one or more new VIP thresholds after a completed deposit.
     * Grants each newly unlocked tier's commands idempotently (persisted in {@code player_data})
     * via {@link PendingRewardService} so offline or unauthenticated cracked players never lose rewards.
     */
    public List<VipTierConfig.VipTierEntry> evaluateAndGrantNewTiers(
            UUID paymentId,
            UUID playerUuid,
            String playerName,
            long newTotalSpentVnd
    ) {
        if (playerUuid == null || newTotalSpentVnd <= 0L || playerService == null || playerDataService == null) {
            return Collections.emptyList();
        }
        VipTierConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null || !cfg.enabled) {
            return Collections.emptyList();
        }
        List<VipTierConfig.VipTierEntry> tiers = cfg.getSortedValidTiers();
        if (tiers.isEmpty()) {
            return Collections.emptyList();
        }

        List<VipTierConfig.VipTierEntry> newlyUnlocked = new ArrayList<>();
        synchronized (lockFor(playerUuid)) {
            SPPlayer spPlayer = playerService.findOrCreateByUuid(playerUuid);
            if (spPlayer == null) {
                return Collections.emptyList();
            }
            for (VipTierConfig.VipTierEntry tier : tiers) {
                if (newTotalSpentVnd < tier.getRequiredVnd()) {
                    break;
                }
                String normalizedId = tier.getId().trim().toLowerCase(Locale.ROOT);
                String dataKey = CLAIM_KEY_PREFIX + normalizedId;
                try {
                    String existing = playerDataService.getValue(spPlayer, dataKey);
                    if ("true".equalsIgnoreCase(existing)) {
                        continue;
                    }
                    playerDataService.upsertKeyValue(spPlayer, dataKey, "true");
                    newlyUnlocked.add(tier);
                } catch (SQLException e) {
                    e.printStackTrace();
                }
            }
        }

        if (newlyUnlocked.isEmpty()) {
            return Collections.emptyList();
        }

        String safeName = (playerName != null && !playerName.isBlank()) ? playerName : playerUuid.toString();
        for (VipTierConfig.VipTierEntry tier : newlyUnlocked) {
            String bonusStr = BigDecimal.valueOf(Math.max(0.0, tier.getBonusPercent())).stripTrailingZeros().toPlainString();
            String requiredStr = String.format("%,d", tier.getRequiredVnd());
            String displayName = tier.getDisplayName() != null ? tier.getDisplayName() : tier.getId();

            if (tier.getCommands() != null && !tier.getCommands().isEmpty() && pendingRewardService != null) {
                List<String> expanded = tier.getCommands().stream()
                        .filter(c -> c != null && !c.isBlank())
                        .map(cmd -> cmd
                                .replace("{tier_id}", tier.getId().trim())
                                .replace("{tier_name}", displayName)
                                .replace("{required}", requiredStr)
                                .replace("{bonus_percent}", bonusStr))
                        .toList();
                if (!expanded.isEmpty()) {
                    pendingRewardService.dispatchOrQueue(
                            paymentId,
                            playerUuid,
                            safeName,
                            "VIP_" + tier.getId().trim().toUpperCase(Locale.ROOT),
                            expanded
                    );
                }
            }

            if (SPPlugin.getInstance() != null) {
                MessageUtil.sendMessage(playerUuid, "<#FBBF24><bold>★ THĂNG HẠNG VIP!</bold> <gray>Bạn vừa đạt "
                        + displayName + " <gray>(<#34D399><bold>+" + bonusStr + "% xu vĩnh viễn</bold><gray>)!");
                if (cfg.broadcastRankUp && Bukkit.getServer() != null) {
                    String safePlayerName = MessageUtil.escapeUserInput(safeName);
                    String broadcast = "<#FBBF24><bold>✦ CHÚC MỪNG!</bold> <white><bold>" + safePlayerName
                            + "</bold> <gray>vừa thăng hạng " + displayName
                            + " <gray>(mốc <#34D399>" + requiredStr + "đ<gray>)!";
                    for (org.bukkit.entity.Player online : Bukkit.getOnlinePlayers()) {
                        MessageUtil.sendMessage(online, broadcast);
                    }
                }
            }
        }
        return newlyUnlocked;
    }

    /**
     * Deletes claimed VIP tier markers for a player (used by {@code /simppayadmin deleteplayer}).
     */
    public int resetPlayerVipClaims(SPPlayer player) {
        if (player == null || playerDataService == null) {
            return 0;
        }
        VipTierConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg == null) {
            return 0;
        }
        int cleared = 0;
        for (VipTierConfig.VipTierEntry tier : cfg.getSortedValidTiers()) {
            try {
                playerDataService.upsertKeyValue(player, CLAIM_KEY_PREFIX + tier.getId().trim().toLowerCase(Locale.ROOT), "false");
                cleared++;
            } catch (SQLException ignored) {
            }
        }
        return cleared;
    }
}
