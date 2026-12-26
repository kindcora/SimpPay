package org.simpmc.simppay.listener.internal.cache;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.hook.AuthGuardHook;

public class CacheUpdaterListener implements Listener {
    public CacheUpdaterListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getFoliaLib().getScheduler().runLaterAsync(() ->
                plugin.getCacheDataService().updateServerDataCache(), 1
        );
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        Player player = event.getPlayer();
        plugin.getFoliaLib().getScheduler().runAsync(task2 -> {
            plugin.getDatabaseService().getPlayerService().createPlayer(player);
            plugin.getCacheDataService().refreshPlayerCache(player.getUniqueId());
        });
        // If no backend auth plugin is active (e.g. proxy-side auth or online-mode),
        // schedule pending reward auto-delivery on join. When AuthMe/nLogin/OpeNLogin IS active,
        // AuthGuardHook's LoginEvent callback handles delivery safely AFTER /login completes.
        if (plugin.getPendingRewardService() != null && AuthGuardHook.isAuthenticated(player)) {
            plugin.getPendingRewardService().scheduleAutoDeliver(player);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        java.util.UUID uuid = event.getPlayer().getUniqueId();
        plugin.getCacheDataService().clearPlayerCache(uuid);
        if (plugin.getBundleService() != null) {
            plugin.getBundleService().invalidatePlayerCache(uuid);
        }
        org.simpmc.simppay.util.CommandRateLimiter.clearForPlayer(uuid);
        // Keep active banking session mapping intact across brief disconnects;
        // it is cleaned up on PaymentSuccessEvent, PaymentFailedEvent, or /bank cancel.
    }
}
