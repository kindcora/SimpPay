package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.service.database.PlayerService;
import org.simpmc.simppay.util.MessageUtil;

public class DeletePlayerCommand {

    public static void execute(CommandSender sender, String playerTarget) {
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            PlayerService.PlayerLookupResult lookup = plugin.getDatabaseService().getPlayerService().findByNameOrUuid(playerTarget);
            if (lookup.ambiguous()) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI (TRÙNG TÊN KHÁC HOA/THƯỜNG): Có "
                        + lookup.candidates().size() + " tài khoản trùng với <white>" + playerTarget
                        + "<color:#ff5555>. Hãy nhập ĐÚNG hoa/thường hoặc truyền thẳng UUID:");
                for (SPPlayer c : lookup.candidates()) {
                    MessageUtil.sendMessage(sender, "<gray> - <yellow>" + c.getName() + " <dark_gray>(" + c.getUuid() + ")");
                }
                return;
            }
            SPPlayer targetPlayer = lookup.player();
            if (targetPlayer == null) {
                MessageConfig messageConfig = plugin.getConfigManager().getConfig(MessageConfig.class);
                MessageUtil.sendMessage(sender, messageConfig.playerNotFound.replace("{name}", playerTarget));
                return;
            }
            plugin.getDatabaseService().getPaymentLogService().resetPlayerPaymentLog(targetPlayer);
            if (plugin.getDatabaseService().getStreakService() != null) {
                plugin.getDatabaseService().getStreakService().resetStreak(targetPlayer.getUuid());
            }
            if (plugin.getBundleService() != null) {
                plugin.getBundleService().deleteAllForPlayer(targetPlayer.getUuid());
            }
            if (plugin.getCouponService() != null) {
                plugin.getCouponService().deleteAllForPlayer(targetPlayer.getUuid());
            }
            if (plugin.getPendingRewardService() != null) {
                plugin.getPendingRewardService().deleteAllForPlayer(targetPlayer.getUuid());
            }
            if (plugin.getMonthlyPassService() != null) {
                plugin.getMonthlyPassService().deleteForPlayer(targetPlayer.getUuid());
            }
            if (plugin.getVipTierService() != null) {
                plugin.getVipTierService().resetPlayerVipClaims(targetPlayer);
            }
            if (plugin.getLeaderboardService() != null) {
                plugin.getLeaderboardService().invalidateAll();
            }
            plugin.getCacheDataService().refreshPlayerCache(targetPlayer.getUuid());
            plugin.getCacheDataService().updateServerDataCache();
            plugin.getMilestoneService().loadPlayerMilestone(targetPlayer.getUuid());
            MessageUtil.sendMessage(sender, "<color:#B3E664>Đã xóa toàn bộ lịch sử nạp, streak, gói nạp, thẻ tháng, hạng VIP, coupon và quà chờ của người chơi <white>"
                    + targetPlayer.getName() + " <gray>(" + targetPlayer.getUuid() + ")<color:#B3E664>!");
        });
    }
}
