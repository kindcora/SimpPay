package org.simpmc.simppay.commands.sub.admin;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.StringArgument;
import dev.jorel.commandapi.executors.CommandArguments;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.menu.PaymentHistoryView;
import org.simpmc.simppay.menu.ServerPaymentHistoryView;
import org.simpmc.simppay.util.MessageUtil;

public class ViewHistoryCommand {
    public static CommandAPICommand commandCreate() {
        return new CommandAPICommand("viewhistory")
                .withPermission("simppay.admin.viewhistory")
                .withAliases("lichsu", "lichsunap")
                .withOptionalArguments(
                        new StringArgument("player")
                )
                .executesPlayer(ViewHistoryCommand::execute);
    }

    public static void execute(Player player, CommandArguments args) {
        SPPlugin plugin = SPPlugin.getInstance();
        String playerName = (String) args.getOptional("player").orElse(null);
        if (playerName == null) {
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
