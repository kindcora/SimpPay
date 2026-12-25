package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.util.MessageUtil;

public class DeletePlayerCommand {

    public static void execute(CommandSender sender, String playerTarget) {
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            SPPlayer targetPlayer = plugin.getDatabaseService().getPlayerService().findByName(playerTarget);
            if (targetPlayer == null) {
                MessageConfig messageConfig = plugin.getConfigManager().getConfig(MessageConfig.class);
                MessageUtil.sendMessage(sender, messageConfig.playerNotFound.replace("{name}", playerTarget));
                return;
            }
            plugin.getDatabaseService().getPaymentLogService().resetPlayerPaymentLog(targetPlayer);
            if (plugin.getDatabaseService().getStreakService() != null) {
                plugin.getDatabaseService().getStreakService().resetStreak(targetPlayer.getUuid());
            }
            plugin.getCacheDataService().refreshPlayerCache(targetPlayer.getUuid());
            plugin.getCacheDataService().updateServerDataCache();
            plugin.getMilestoneService().loadPlayerMilestone(targetPlayer.getUuid());
            MessageUtil.sendMessage(sender, "<color:#B3E664>Đã xóa toàn bộ lịch sử nạp của người chơi <white>" + targetPlayer.getName() + "<color:#B3E664>!");
        });
    }
}
