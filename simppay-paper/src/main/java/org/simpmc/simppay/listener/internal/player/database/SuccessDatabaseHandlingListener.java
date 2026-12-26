package org.simpmc.simppay.listener.internal.player.database;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.StreakConfig;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.service.database.StreakService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SuccessDatabaseHandlingListener implements Listener {
    private final org.simpmc.simppay.util.BoundedConcurrentSet<UUID> persistedPayments = new org.simpmc.simppay.util.BoundedConcurrentSet<>(20_000);

    public SuccessDatabaseHandlingListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void updateDBz(PaymentSuccessEvent event) {
        UUID paymentID = event.getPaymentID();
        if (paymentID == null || !persistedPayments.add(paymentID)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            try {
                plugin.getDatabaseService().getPaymentLogService().addPayment(event.getPayment());

                // Update daily recharge streak and grant streak milestone rewards if unlocked
                if (plugin.getDatabaseService().getStreakService() != null) {
                    StreakService.StreakUpdateResult streakRes = plugin.getDatabaseService()
                            .getStreakService()
                            .recordPayment(event.getPlayerUUID(), event.getAmount());
                    if (streakRes.updated()) {
                        handleStreakRewards(plugin, event, streakRes);
                    }
                }

                plugin.getCacheDataService().refreshPlayerCache(event.getPlayerUUID());
                plugin.getCacheDataService().updateServerDataCache();
                plugin.getMilestoneService().handlePaymentSuccess(event);
            } catch (Exception e) {
                plugin.getLogger().severe("[SimpPay-Audit] Error persisting/post-processing payment=" + paymentID
                        + ", player=" + event.getPlayerUUID()
                        + ", amount=" + event.getAmount() + ": " + e.getMessage());
                e.printStackTrace();
            }
        });
    }

    private static void handleStreakRewards(SPPlugin plugin, PaymentSuccessEvent event, StreakService.StreakUpdateResult res) {
        UUID playerUUID = event.getPlayerUUID();
        StreakConfig streakConfig = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(StreakConfig.class)
                : null;
        int nextMilestone = streakConfig != null ? streakConfig.findNextMilestone(res.currentStreak()) : 0;

        if (streakConfig != null && streakConfig.streakIncrementMessage != null && !streakConfig.streakIncrementMessage.isBlank()) {
            String msg = streakConfig.streakIncrementMessage
                    .replace("{streak}", String.valueOf(res.currentStreak()))
                    .replace("{next_milestone}", nextMilestone > 0 ? String.valueOf(nextMilestone) : "-");
            MessageUtil.sendMessage(playerUUID, msg);
        }

        if (!res.rewardUnlocked()) {
            return;
        }

        long bonusCoins = Math.max(0L, res.bonusCoins());
        if (bonusCoins > 0L) {
            int toGive = (int) Math.min(bonusCoins, Integer.MAX_VALUE);
            plugin.getLogger().info("[SimpPay-Audit] Granting streak milestone bonus: player=" + playerUUID
                    + ", streak=" + res.currentStreak() + ", bonusCoins=" + toGive);
            try {
                plugin.getPaymentService().getHandlerRegistry().getCoinHandler().give(playerUUID, toGive);
            } catch (Exception e) {
                plugin.getLogger().severe("[SimpPay-Audit] Failed to grant streak bonus coins for player="
                        + playerUUID + ", streak=" + res.currentStreak() + ": " + e.getMessage());
                if (plugin.getDiscordWebhookService() != null) {
                    plugin.getDiscordWebhookService().sendAuditError(
                            "Lỗi cộng xu thưởng chuỗi nạp (Streak)",
                            "Player: `" + playerUUID + "`\nStreak: **" + res.currentStreak() + " ngày**\nXu thưởng: **" + toGive + "**\nLỗi: `" + e.getMessage() + "`"
                    );
                }
            }
        }

        if (streakConfig != null && streakConfig.streakRewardMessage != null && !streakConfig.streakRewardMessage.isBlank()) {
            String rewardMsg = streakConfig.streakRewardMessage
                    .replace("{streak}", String.valueOf(res.currentStreak()))
                    .replace("{bonus_coins}", String.format("%,d", bonusCoins));
            MessageUtil.sendMessage(playerUUID, rewardMsg);
        }

        List<String> commands = res.rewardCommands();
        if (commands != null && !commands.isEmpty()) {
            OfflinePlayer target = Bukkit.getPlayer(playerUUID);
            if (target == null) {
                target = Bukkit.getOfflinePlayer(playerUUID);
            }
            OfflinePlayer finalTarget = target;
            String playerName = finalTarget.getName() != null ? finalTarget.getName() : playerUUID.toString();
            long amountLong = Math.round(event.getAmount());
            List<String> expandedCmds = commands.stream()
                    .filter(c -> c != null && !c.isBlank())
                    .map(cmd -> cmd
                            .replace("{streak}", String.valueOf(res.currentStreak()))
                            .replace("{amount}", String.valueOf(amountLong))
                            .replace("{bonus_coins}", String.valueOf(bonusCoins)))
                    .toList();
            if (plugin.getPendingRewardService() != null) {
                plugin.getPendingRewardService().dispatchOrQueue(
                        event.getPaymentID(), playerUUID, playerName, "STREAK_" + res.currentStreak(), expandedCmds);
            } else {
                plugin.getFoliaLib().getScheduler().runLater(t -> {
                    for (String expanded : expandedCmds) {
                        String parsed = PlaceholderAPI.setPlaceholders(finalTarget, expanded.replace("{player}", playerName));
                        try {
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
                        } catch (Exception ex) {
                            plugin.getLogger().severe("[SimpPay-Audit] Streak command failed for player=" + playerName
                                    + ", streak=" + res.currentStreak() + ", cmd=\"" + parsed + "\": " + ex.getMessage());
                        }
                    }
                }, 1L);
            }
        }
    }
}
