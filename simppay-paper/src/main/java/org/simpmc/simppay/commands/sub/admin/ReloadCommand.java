package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.util.MessageUtil;

public class ReloadCommand {

    public static void execute(CommandSender sender) {
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            plugin.getConfigManager().reloadAll();
            if (plugin.getMilestoneService() != null) {
                plugin.getMilestoneService().loadAllMilestones();
            }
            MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
            MessageUtil.sendMessage(sender, messageConfig.configReloaded);
        });
    }
}
