package org.simpmc.simppay.commands.sub.admin;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.executors.CommandArguments;
import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.util.MessageUtil;

public class ReloadServerMilestoneCommand {
    public static CommandAPICommand commandCreate() {
        return new CommandAPICommand("reloadservermilestone")
                .withPermission("simppay.admin.reloadservermilestone")
                .executes(ReloadServerMilestoneCommand::execute);
    }

    public static void execute(CommandSender sender, CommandArguments args) {
        SPPlugin plugin = SPPlugin.getInstance();

        plugin.getMilestoneService().loadServerMilestone();
        MessageUtil.sendMessage(sender, "<color:#B3E664>Đã tải lại mốc nạp toàn server!");
    }
}
