package org.simpmc.simppay.commands.sub.admin;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.StringArgument;
import dev.jorel.commandapi.executors.CommandArguments;
import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.util.MessageUtil;

public class DeletePlayerCommand {
    public static CommandAPICommand commandCreate() {
        return new CommandAPICommand("deleteplayer")
                .withPermission("simppay.admin.deleteplayer")
                .withArguments(
                        new StringArgument("player")
                )
                .executes(DeletePlayerCommand::execute);
    }

    public static void execute(CommandSender sender, CommandArguments args) {
        SPPlugin plugin = SPPlugin.getInstance();

        String playerTarget = (String) args.get("player");
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            SPPlayer targetPlayer = plugin.getDatabaseService().getPlayerService().findByName(playerTarget);
            if (targetPlayer == null) {
                MessageConfig messageConfig = plugin.getConfigManager().getConfig(MessageConfig.class);
                MessageUtil.sendMessage(sender, messageConfig.playerNotFound.replace("{name}", playerTarget));
                return;
            }
            plugin.getDatabaseService().getPaymentLogService().resetPlayerPaymentLog(targetPlayer);
            plugin.getCacheDataService().refreshPlayerCache(targetPlayer.getUuid());
            plugin.getCacheDataService().updateServerDataCache();
            plugin.getMilestoneService().loadPlayerMilestone(targetPlayer.getUuid());
            MessageUtil.sendMessage(sender, "<color:#B3E664>Đã xóa toàn bộ lịch sử nạp của người chơi <white>" + targetPlayer.getName() + "<color:#B3E664>!");
        });
    }
}
