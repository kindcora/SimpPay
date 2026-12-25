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

        // Server totals
        switch (identifier.toLowerCase()) {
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
            default:
                break;
        }

        if (player == null) {
            return null;
        }

        UUID uuid = player.getUniqueId();
        AtomicLong totalValue = cacheDataService.getPlayerTotalValue().get(uuid);
        if (totalValue == null) {
            cacheDataService.addPlayerToQueue(uuid);
            return "Đang load...";
        }

        return switch (identifier.toLowerCase()) {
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
            default -> null;
        };
    }

    private static long getOrZero(AtomicLong value) {
        return value != null ? value.get() : 0L;
    }

    private static String formatAmount(long amount) {
        return String.format("%,d", amount);
    }

}
