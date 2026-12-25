package org.simpmc.simppay.listener.internal.milestone;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.service.MilestoneService;
import org.simpmc.simppay.util.MessageUtil;

public class MilestoneListener implements Listener {
    public MilestoneListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runLater(() -> {
            if (!player.isOnline()) {
                return;
            }
            MilestoneService service = plugin.getMilestoneService();
            MessageUtil.debug("Loading player milestone for " + player.getName());
            service.addServerBossBarsToPlayer(player);
            service.loadPlayerMilestone(player.getUniqueId());
        }, 20);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        MilestoneService service = SPPlugin.getInstance().getMilestoneService();
        service.removePlayerData(event.getPlayer());
        MessageUtil.debug("Cleared cache bossbar and currentmilestones " + event.getPlayer().getName());
    }
}
