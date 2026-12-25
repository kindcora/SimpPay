package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.util.MessageUtil;

public class ReloadServerMilestoneCommand {

    public static void execute(CommandSender sender) {
        SPPlugin plugin = SPPlugin.getInstance();

        plugin.getMilestoneService().loadServerMilestone();
        MessageUtil.sendMessage(sender, "<color:#B3E664>Đã tải lại mốc nạp toàn server!");
    }
}
