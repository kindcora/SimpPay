package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.util.MessageUtil;

public class ReloadPlayerMilestoneCommand {

    public static void execute(CommandSender sender, String playerTarget) {
        SPPlugin plugin = SPPlugin.getInstance();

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
