package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.menu.PaymentHistoryView;
import org.simpmc.simppay.menu.ServerPaymentHistoryView;
import org.simpmc.simppay.util.MessageUtil;

public class ViewHistoryCommand {

    public static void execute(Player player, String playerName) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (playerName == null || playerName.isBlank()) {
            // view entire server history
            plugin.getViewFrame().open(ServerPaymentHistoryView.class, player);
            return;
        }
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            SPPlayer targetPlayer = plugin.getDatabaseService().getPlayerService().findByName(playerName);
            if (targetPlayer == null) {
                MessageConfig messageConfig = plugin.getConfigManager().getConfig(MessageConfig.class);
                MessageUtil.sendMessage(player, messageConfig.playerNotFound.replace("{name}", playerName));
                return;
            }
            plugin.getFoliaLib().getScheduler().runAtEntity(player, entityTask -> {
                if (player.isOnline()) {
                    plugin.getViewFrame().open(PaymentHistoryView.class, player, playerName);
                }
            });
        });
    }
}
