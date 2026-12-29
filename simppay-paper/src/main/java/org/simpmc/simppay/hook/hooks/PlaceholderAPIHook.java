package org.simpmc.simppay.hook.hooks;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.service.cache.CacheDataService;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class PlaceholderAPIHook extends PlaceholderExpansion {
    private final SPPlugin plugin;

    public PlaceholderAPIHook(SPPlugin plugin) {
        this.plugin = plugin;
        register();
    }

    @Override
    public @NotNull String getIdentifier() {
        return "simppay";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Typical";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }


    @Override
    public String onRequest(OfflinePlayer player, @NotNull String identifier) {

        CacheDataService cacheDataService = plugin.getCacheDataService();
        if (cacheDataService == null) {
            return "0";
        }

        // Server totals & global promo/happy-hour placeholders
        String lower = identifier.toLowerCase(java.util.Locale.ROOT);
        switch (lower) {
            case "server_total":
                return String.valueOf(cacheDataService.getServerTotalValue().get());
            case "server_total_formatted":
                return formatAmount(cacheDataService.getServerTotalValue().get());
            case "server_daily_total":
                return String.valueOf(cacheDataService.getServerDailyTotalValue().get());
            case "server_daily_total_formatted":
                return formatAmount(cacheDataService.getServerDailyTotalValue().get());
            case "server_weekly_total":
                return String.valueOf(cacheDataService.getServerWeeklyTotalValue().get());
            case "server_weekly_total_formatted":
                return formatAmount(cacheDataService.getServerWeeklyTotalValue().get());
            case "server_monthly_total":
                return String.valueOf(cacheDataService.getServerMonthlyTotalValue().get());
            case "server_monthly_total_formatted":
                return formatAmount(cacheDataService.getServerMonthlyTotalValue().get());
            case "server_yearly_total":
                return String.valueOf(cacheDataService.getServerYearlyTotalValue().get());
            case "server_yearly_total_formatted":
                return formatAmount(cacheDataService.getServerYearlyTotalValue().get());
            case "bank_total":
                return String.valueOf(cacheDataService.getBankTotalValue().get());
            case "bank_total_formatted":
                return formatAmount(cacheDataService.getBankTotalValue().get());
            case "card_total":
                return String.valueOf(cacheDataService.getCardTotalValue().get());
            case "card_total_formatted":
                return formatAmount(cacheDataService.getCardTotalValue().get());
            case "happy_hour_active":
                return plugin.getHappyHourService() != null && plugin.getHappyHourService().getCurrentActive().isPresent()
                        ? "true" : "false";
            case "happy_hour_name":
                return plugin.getHappyHourService() != null
                        ? plugin.getHappyHourService().getCurrentActive().map(org.simpmc.simppay.service.HappyHourService.ActiveHappyHour::name).orElse("")
                        : "";
            case "happy_hour_percent":
                return plugin.getHappyHourService() != null
                        ? plugin.getHappyHourService().getCurrentActive().map(org.simpmc.simppay.service.HappyHourService.ActiveHappyHour::formattedPercent).orElse("0")
                        : "0";
            case "happy_hour_remaining":
                return plugin.getHappyHourService() != null
                        ? plugin.getHappyHourService().getCurrentActive().map(org.simpmc.simppay.service.HappyHourService.ActiveHappyHour::formattedRemaining).orElse("")
                        : "";
            case "promo_percent": {
                org.simpmc.simppay.config.types.CoinsConfig cc = org.simpmc.simppay.config.ConfigManager.getInstance() != null
                        ? org.simpmc.simppay.config.ConfigManager.getInstance().getConfig(org.simpmc.simppay.config.types.CoinsConfig.class)
                        : null;
                double promo = cc != null ? cc.getEffectivePromoRate() : 0.0;
                return java.math.BigDecimal.valueOf(promo * 100.0).stripTrailingZeros().toPlainString();
            }
            case "goal_current":
                return plugin.getCelebrationService() != null
                        ? String.valueOf(plugin.getCelebrationService().getCachedGoalProgress().currentVnd())
                        : "0";
            case "goal_current_formatted":
                return plugin.getCelebrationService() != null
                        ? formatAmount(plugin.getCelebrationService().getCachedGoalProgress().currentVnd())
                        : "0";
            case "goal_target":
                return plugin.getCelebrationService() != null
                        ? String.valueOf(plugin.getCelebrationService().getCachedGoalProgress().targetVnd())
                        : "0";
            case "goal_target_formatted":
                return plugin.getCelebrationService() != null
                        ? formatAmount(plugin.getCelebrationService().getCachedGoalProgress().targetVnd())
                        : "0";
            case "goal_remaining":
                return plugin.getCelebrationService() != null
                        ? String.valueOf(plugin.getCelebrationService().getCachedGoalProgress().remainingVnd())
                        : "0";
            case "goal_remaining_formatted":
                return plugin.getCelebrationService() != null
                        ? formatAmount(plugin.getCelebrationService().getCachedGoalProgress().remainingVnd())
                        : "0";
            case "goal_percent":
                return plugin.getCelebrationService() != null
                        ? String.format(java.util.Locale.ROOT, "%.0f", plugin.getCelebrationService().getCachedGoalProgress().percent())
                        : "0";
            default:
                break;
        }

        // Dynamic Leaderboard placeholders (global, zero main-thread DB):
        // %simppay_top_name_<period>_<rank>%, %simppay_top_amount_<period>_<rank>%, %simppay_top_amount_formatted_<period>_<rank>%
        if (lower.startsWith("top_") && plugin.getLeaderboardService() != null) {
            String topVal = resolveTopPlaceholder(lower);
            if (topVal != null) {
                return topVal;
            }
        }

        if (player == null) {
            return null;
        }

        UUID uuid = player.getUniqueId();
        if ("active_code".equals(lower)) {
            String code = plugin.getCouponService() != null ? plugin.getCouponService().getActiveCode(uuid) : null;
            return code != null ? code : "";
        }

        // Monthly Pass placeholders (non-blocking cached lookup)
        if (lower.startsWith("pass_") && plugin.getMonthlyPassService() != null) {
            var passStatus = plugin.getMonthlyPassService().getCachedStatus(uuid, System.currentTimeMillis());
            return switch (lower) {
                case "pass_active" -> passStatus.active() ? "true" : "false";
                case "pass_days_left" -> String.valueOf(passStatus.daysRemaining());
                case "pass_can_claim" -> passStatus.canClaimToday() ? "true" : "false";
                case "pass_total_claimed" -> String.valueOf(passStatus.totalDaysClaimed());
                default -> null;
            };
        }

        // Player Leaderboard rank placeholders: %simppay_rank_<period>%
        if (lower.startsWith("rank_") && plugin.getLeaderboardService() != null) {
            String periodStr = lower.substring("rank_".length());
            var period = org.simpmc.simppay.service.LeaderboardService.Period.parse(periodStr);
            var snap = plugin.getLeaderboardService().getCachedSnapshot(period);
            var info = snap.findPlayerRank(uuid, getOrZero(cacheDataService.getPlayerTotalValue().get(uuid)));
            return info.isRanked() ? String.valueOf(info.rank()) : "-";
        }

        AtomicLong totalValue = cacheDataService.getPlayerTotalValue().get(uuid);
        if (totalValue == null) {
            cacheDataService.addPlayerToQueue(uuid);
            return "Đang load...";
        }

        // VIP Tier placeholders (pure O(N) computation from cached totalValue)
        if (lower.startsWith("vip_") && plugin.getVipTierService() != null) {
            var vip = plugin.getVipTierService().resolveStatus(totalValue.get());
            return switch (lower) {
                case "vip_tier" -> vip.currentTierId();
                case "vip_name" -> net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().stripTags(vip.currentTierDisplayName());
                case "vip_bonus" -> vip.formattedBonusPercent();
                case "vip_next_name" -> vip.nextTier() != null
                        ? net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().stripTags(vip.nextTier().getDisplayName())
                        : "MAX";
                case "vip_next_remaining" -> String.valueOf(vip.remainingToNextVnd());
                case "vip_next_remaining_formatted" -> formatAmount(vip.remainingToNextVnd());
                case "vip_progress_percent" -> String.format(java.util.Locale.ROOT, "%.0f", vip.progressPercent());
                case "vip_progress_bar" -> org.simpmc.simppay.service.VipTierService.buildProgressBar(vip.progressPercent(), 10);
                default -> null;
            };
        }

        int currentStreak = (int) getOrZero(cacheDataService.getPlayerStreakValue().get(uuid));
        return switch (lower) {
            case "total" -> String.valueOf(totalValue.get());
            case "total_formatted" -> formatAmount(totalValue.get());
            case "daily_total" -> String.valueOf(getOrZero(cacheDataService.getPlayerDailyTotalValue().get(uuid)));
            case "daily_total_formatted" -> formatAmount(getOrZero(cacheDataService.getPlayerDailyTotalValue().get(uuid)));
            case "weekly_total" -> String.valueOf(getOrZero(cacheDataService.getPlayerWeeklyTotalValue().get(uuid)));
            case "weekly_total_formatted" -> formatAmount(getOrZero(cacheDataService.getPlayerWeeklyTotalValue().get(uuid)));
            case "monthly_total" -> String.valueOf(getOrZero(cacheDataService.getPlayerMonthlyTotalValue().get(uuid)));
            case "monthly_total_formatted" -> formatAmount(getOrZero(cacheDataService.getPlayerMonthlyTotalValue().get(uuid)));
            case "yearly_total" -> String.valueOf(getOrZero(cacheDataService.getPlayerYearlyTotalValue().get(uuid)));
            case "yearly_total_formatted" -> formatAmount(getOrZero(cacheDataService.getPlayerYearlyTotalValue().get(uuid)));
            case "streak" -> String.valueOf(currentStreak);
            case "streak_next_milestone" -> {
                org.simpmc.simppay.config.types.StreakConfig sc = org.simpmc.simppay.config.ConfigManager.getInstance() != null
                        ? org.simpmc.simppay.config.ConfigManager.getInstance().getConfig(org.simpmc.simppay.config.types.StreakConfig.class)
                        : null;
                yield String.valueOf(sc != null ? sc.findNextMilestone(currentStreak) : 0);
            }
            case "streak_remaining" -> {
                org.simpmc.simppay.config.types.StreakConfig sc = org.simpmc.simppay.config.ConfigManager.getInstance() != null
                        ? org.simpmc.simppay.config.ConfigManager.getInstance().getConfig(org.simpmc.simppay.config.types.StreakConfig.class)
                        : null;
                int next = sc != null ? sc.findNextMilestone(currentStreak) : 0;
                yield String.valueOf(next > currentStreak ? (next - currentStreak) : 0);
            }
            case "pending_rewards" -> String.valueOf(getOrZero(cacheDataService.getPlayerPendingRewards().get(uuid)));
            default -> null;
        };
    }

    private String resolveTopPlaceholder(String lower) {
        // Formats: top_name_<period>_<rank>, top_amount_<period>_<rank>, top_amount_formatted_<period>_<rank>
        String kind;
        String rest;
        if (lower.startsWith("top_amount_formatted_")) {
            kind = "amount_formatted";
            rest = lower.substring("top_amount_formatted_".length());
        } else if (lower.startsWith("top_amount_")) {
            kind = "amount";
            rest = lower.substring("top_amount_".length());
        } else if (lower.startsWith("top_name_")) {
            kind = "name";
            rest = lower.substring("top_name_".length());
        } else {
            return null;
        }
        int sep = rest.lastIndexOf('_');
        if (sep <= 0 || sep >= rest.length() - 1) {
            return null;
        }
        String periodRaw = rest.substring(0, sep);
        int rank;
        try {
            rank = Integer.parseInt(rest.substring(sep + 1));
        } catch (NumberFormatException e) {
            return null;
        }
        if (rank < 1 || rank > 100) {
            return null;
        }
        var period = org.simpmc.simppay.service.LeaderboardService.Period.parse(periodRaw);
        var entry = plugin.getLeaderboardService().getCachedSnapshot(period).getAtRank(rank);
        return switch (kind) {
            case "name" -> entry != null ? entry.playerName() : "---";
            case "amount" -> entry != null ? String.valueOf(entry.totalVnd()) : "0";
            case "amount_formatted" -> entry != null ? formatAmount(entry.totalVnd()) : "0";
            default -> null;
        };
    }

    private static long getOrZero(AtomicLong value) {
        return value != null ? value.get() : 0L;
    }

    /**
     * Fast, zero-Formatter integer comma formatting for high-frequency scoreboard/hologram placeholder updates.
     */
    public static String formatAmount(long amount) {
        String s = Long.toString(amount);
        boolean neg = amount < 0;
        int start = neg ? 1 : 0;
        int len = s.length() - start;
        if (len <= 3) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length() + (len - 1) / 3);
        if (neg) {
            sb.append('-');
        }
        int firstGroup = len % 3;
        if (firstGroup == 0) {
            firstGroup = 3;
        }
        sb.append(s, start, start + firstGroup);
        for (int i = start + firstGroup; i < s.length(); i += 3) {
            sb.append(',').append(s, i, i + 3);
        }
        return sb.toString();
    }

}
