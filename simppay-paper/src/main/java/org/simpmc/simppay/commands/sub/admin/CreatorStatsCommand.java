package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.service.CouponService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.List;

/**
 * Displays affiliate/creator code revenue and commission reports.
 * Usage: {@code /simppayadmin creator [creatorName|all]}
 */
public final class CreatorStatsCommand {
    private CreatorStatsCommand() {
    }

    public static void execute(CommandSender sender, String creatorFilter) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getCouponService() == null) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Hệ thống mã Creator chưa sẵn sàng!");
            return;
        }
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            List<CouponService.CreatorSummary> summaries = plugin.getCouponService().getCreatorSummaries(creatorFilter);
            if (summaries.isEmpty()) {
                MessageUtil.sendMessage(sender, "<yellow>Chưa có dữ liệu doanh số cho mã Creator"
                        + (creatorFilter != null && !creatorFilter.isBlank() ? " <white>" + creatorFilter : "") + "<yellow>.");
                return;
            }
            MessageUtil.sendMessage(sender, "<gold><bold>====== THỐNG KÊ DOANH SỐ CREATOR / AFFILIATE ======");
            int rank = 1;
            for (CouponService.CreatorSummary s : summaries) {
                MessageUtil.sendMessage(sender, String.format(
                        "<gray>#%d <aqua><bold>%s</bold> <gray>| Lượt: <white>%d <gray>| Doanh thu: <green>%,dđ <gray>| Hoa hồng: <gold>%,dđ <gray>| Xu bonus khách: <yellow>%,d",
                        rank++,
                        s.creatorName(),
                        s.usesCount(),
                        Math.round(s.totalRevenueVnd()),
                        Math.round(s.totalCommissionVnd()),
                        s.totalBonusCoins()
                ));
            }
        });
    }
}
