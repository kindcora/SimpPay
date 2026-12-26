package org.simpmc.simppay.listener.internal.player;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.NaplandauConfig;
import org.simpmc.simppay.config.types.SecurityConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.service.database.PlayerService;
import org.simpmc.simppay.util.IpSecurityUtil;

import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class NaplandauListener implements Listener {
    private final Set<UUID> processingFirstCharge = ConcurrentHashMap.newKeySet();
    private final Object firstChargeIpLock = new Object();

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
                    // Optional cracked-server Anti-Alt IP limit on First-Charge bonus.
                    // Synchronized across all accounts so two alts on the same IP cannot race past maxFirstChargePerIp,
                    // and checks BOTH recipient IP and gift-buyer IP so gifting cannot bypass IP limits.
                    SecurityConfig secCfg = ConfigManager.getInstance() != null
                            ? ConfigManager.getInstance().getConfig(SecurityConfig.class)
                            : null;
                    Player onlineNow = Bukkit.getPlayer(playerUUID);
                    String recipientIpHash = onlineNow != null
                            ? IpSecurityUtil.resolveTrackedIpHash(onlineNow)
                            : player.getLastIpHash();

                    String buyerIpHash = null;
                    if (event.getPaymentDetail() instanceof org.simpmc.simppay.model.detail.BankingDetail bd && bd.isGift()) {
                        UUID buyerUuid = bd.getGiftSenderUUID();
                        Player onlineBuyer = Bukkit.getPlayer(buyerUuid);
                        if (onlineBuyer != null) {
                            buyerIpHash = IpSecurityUtil.resolveTrackedIpHash(onlineBuyer);
                        } else {
                            SPPlayer dbBuyer = playerService.findByUuid(buyerUuid);
                            if (dbBuyer != null) {
                                buyerIpHash = dbBuyer.getLastIpHash();
                            }
                        }
                    }
                    String trackingIpHash = (buyerIpHash != null && !buyerIpHash.isBlank()) ? buyerIpHash : recipientIpHash;

                    synchronized (firstChargeIpLock) {
                        // Re-read inside lock in case another event just marked first_charge
                        try {
                            if ("true".equalsIgnoreCase(plugin.getDatabaseService().getPlayerDataService().getValue(player, "first_charge"))) {
                                return;
                            }
                        } catch (SQLException e) {
                            e.printStackTrace();
                            return;
                        }

                        if (secCfg != null && secCfg.maxFirstChargePerIp > 0) {
                            try {
                                long recipientIpCount = (recipientIpHash != null && !recipientIpHash.isBlank())
                                        ? plugin.getDatabaseService().getPlayerDataService().countByKeyAndValue("first_charge_ip", recipientIpHash)
                                        : 0L;
                                long buyerIpCount = (buyerIpHash != null && !buyerIpHash.isBlank() && !buyerIpHash.equals(recipientIpHash))
                                        ? plugin.getDatabaseService().getPlayerDataService().countByKeyAndValue("first_charge_ip", buyerIpHash)
                                        : 0L;
                                if (recipientIpCount >= secCfg.maxFirstChargePerIp || buyerIpCount >= secCfg.maxFirstChargePerIp) {
                                    plugin.getDatabaseService().getPlayerDataService().upsertKeyValue(player, "first_charge", "true");
                                    plugin.getLogger().info("[SimpPay-Security] Skipped first-charge bonus for "
                                            + player.getName() + " (" + playerUUID + "): IP limit reached (recipientIp="
                                            + recipientIpCount + ", buyerIp=" + buyerIpCount + ", max=" + secCfg.maxFirstChargePerIp + ").");
                                    return;
                                }
                            } catch (SQLException e) {
                                e.printStackTrace();
                                return;
                            }
                        }

                        try {
                            plugin.getDatabaseService().getPlayerDataService().upsertKeyValue(player, "first_charge", "true");
                            if (trackingIpHash != null && !trackingIpHash.isBlank()) {
                                plugin.getDatabaseService().getPlayerDataService().upsertKeyValue(player, "first_charge_ip", trackingIpHash);
                            }
                        } catch (SQLException e) {
                            plugin.getLogger().severe("[SimpPay-Audit] Failed to persist first_charge flag for player=" + playerUUID + ": " + e.getMessage());
                            e.printStackTrace();
                            return;
                        }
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
                    String playerName = player.getName() != null ? player.getName()
                            : (finalTarget.getName() != null ? finalTarget.getName() : playerUUID.toString());
                    List<String> expanded = naplandauConfig.commands.stream()
                            .filter(c -> c != null && !c.isBlank())
                            .toList();
                    if (plugin.getPendingRewardService() != null) {
                        plugin.getPendingRewardService().dispatchOrQueue(
                                event.getPaymentID(), playerUUID, playerName, "NAPLANDAU", expanded);
                    } else {
                        for (String command : expanded) {
                            plugin.getFoliaLib().getScheduler().runLater(task2 -> {
                                String formattedCommand = PlaceholderAPI.setPlaceholders(finalTarget, command.replace("{player}", playerName));
                                plugin.getServer().dispatchCommand(Bukkit.getServer().getConsoleSender(), formattedCommand);
                            }, 1);
                        }
                    }
                }
            } finally {
                processingFirstCharge.remove(playerUUID);
            }
        });
    }
}
