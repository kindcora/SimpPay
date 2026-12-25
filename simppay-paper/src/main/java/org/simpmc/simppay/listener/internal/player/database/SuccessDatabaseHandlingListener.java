package org.simpmc.simppay.listener.internal.player.database;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.event.PaymentSuccessEvent;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// fking ass class name, longgg
public class SuccessDatabaseHandlingListener implements Listener {
    private final Set<UUID> persistedPayments = ConcurrentHashMap.newKeySet();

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
}
