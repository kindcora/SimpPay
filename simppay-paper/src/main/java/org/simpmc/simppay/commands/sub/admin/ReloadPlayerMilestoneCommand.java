package org.simpmc.simppay.commands.sub.admin;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.StringArgument;
import dev.jorel.commandapi.executors.CommandArguments;
import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.util.MessageUtil;

public class ReloadPlayerMilestoneCommand {
    public static CommandAPICommand commandCreate() {
        return new CommandAPICommand("reloadplayermilestone")
                .withPermission("simppay.admin.reloadplayermilestone")
                .withArguments(
                        new StringArgument("player")
                )
                .executes(ReloadPlayerMilestoneCommand::execute);
    }

    public static void execute(CommandSender sender, CommandArguments args) {
        SPPlugin plugin = SPPlugin.getInstance();

        String playerTarget = (String) args.get("player");
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            SPPlayer spPlayer = plugin.getDatabaseService().getPlayerService().findByName(playerTarget);
            if (spPlayer == null) {
                MessageUtil.sendMessage(sender, "Player not found");
                return;
            }
            plugin.getMilestoneService().loadPlayerMilestone(spPlayer.getUuid());
            MessageUtil.sendMessage(sender, "<color:#B3E664>Đã tải lại mốc nạp cho người chơi <white>" + spPlayer.getName() + "<color:#B3E664>!");
        });
    }
}
