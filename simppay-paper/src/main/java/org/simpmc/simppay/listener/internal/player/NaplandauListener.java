package org.simpmc.simppay.listener.internal.player;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.NaplandauConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.service.database.PlayerService;

import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;


public class NaplandauListener implements Listener {
    private final Set<UUID> processingFirstCharge = ConcurrentHashMap.newKeySet();

    public NaplandauListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void onFirstPayment(PaymentSuccessEvent event) {
        UUID playerUUID = event.getPlayerUUID();
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            if (!processingFirstCharge.add(playerUUID)) {
                return;
            }
            try {
                PlayerService playerService = plugin.getDatabaseService().getPlayerService();
                SPPlayer player = playerService.findOrCreateByUuid(playerUUID);
                if (player == null) {
                    return;
                }
                String value;
                try {
                    value = plugin.getDatabaseService().getPlayerDataService().getValue(player, "first_charge");
                } catch (SQLException e) {
                    e.printStackTrace();
                    return;
                }
                if (!"true".equalsIgnoreCase(value)) {
                    try {
                        plugin.getDatabaseService().getPlayerDataService().upsertKeyValue(player, "first_charge", "true");
                    } catch (SQLException e) {
                        plugin.getLogger().severe("[SimpPay-Audit] Failed to persist first_charge flag for player=" + playerUUID + ": " + e.getMessage());
                        e.printStackTrace();
                        return;
                    }
                    NaplandauConfig naplandauConfig = plugin.getConfigManager().getConfig(NaplandauConfig.class);
                    if (naplandauConfig == null || naplandauConfig.commands == null || naplandauConfig.commands.isEmpty()) {
                        return;
                    }
                    OfflinePlayer target = Bukkit.getPlayer(playerUUID);
                    if (target == null) {
                        target = Bukkit.getOfflinePlayer(playerUUID);
                    }
                    OfflinePlayer finalTarget = target;
                    for (String command : naplandauConfig.commands) {
                        plugin.getFoliaLib().getScheduler().runLater(task2 -> {
                            String formattedCommand = PlaceholderAPI.setPlaceholders(finalTarget, command);
                            plugin.getServer().dispatchCommand(Bukkit.getServer().getConsoleSender(), formattedCommand);
                        }, 1);
                    }
                }
            } finally {
                processingFirstCharge.remove(playerUUID);
            }
        });
    }
}
