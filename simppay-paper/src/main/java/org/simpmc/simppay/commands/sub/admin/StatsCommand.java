package org.simpmc.simppay.commands.sub.admin;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.service.AdminStatsService;
import org.simpmc.simppay.util.MessageUtil;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

public final class StatsCommand {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private StatsCommand() {
    }

    public static void execute(CommandSender sender, String modeArg) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getAdminStatsService() == null) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Dịch vụ thống kê chưa sẵn sàng!");
            return;
        }
        boolean forceChat = "chat".equalsIgnoreCase(modeArg);
        boolean forceDialog = "dialog".equalsIgnoreCase(modeArg);

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            AdminStatsService.RevenueStats stats = plugin.getAdminStatsService().computeStats(5, VN_ZONE);

            if (sender instanceof Player player && !forceChat
                    && (forceDialog || PaperDialogSupport.supportsDialog(player))) {
                plugin.getFoliaLib().getScheduler().runAtEntity(player, t -> {
                    if (!openStatsDialog(player, stats)) {
                        sendStatsChat(player, stats);
                    }
                });
                return;
            }
            sendStatsChat(sender, stats);
        });
    }

    private static boolean openStatsDialog(Player player, AdminStatsService.RevenueStats stats) {
        Component title = MessageUtil.getComponentParsed(
                "<gradient:#38BDF8:#22C55E><bold>SimpPay Admin</bold> <white>— Thống Kê Doanh Thu", player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<gold>Hôm nay: <green><bold>" + fmt(stats.dailyVnd()) + "đ</bold> <gray>(" + stats.todayTxCount() + " đơn)"
                        + " <gray>| Tuần: <yellow>" + fmt(stats.weeklyVnd()) + "đ", player));
        body.add(MessageUtil.getComponentParsed(
                "<gold>Tháng này: <green><bold>" + fmt(stats.monthlyVnd()) + "đ</bold>"
                        + " <gray>| Năm: <yellow>" + fmt(stats.yearlyVnd()) + "đ", player));
        body.add(MessageUtil.getComponentParsed(
                "<aqua>Tổng toàn thời gian: <white><bold>" + fmt(stats.allTimeVnd()) + "đ</bold> <gray>("
                        + stats.totalTxCount() + " đơn: Bank " + stats.bankTxCount() + " / Card " + stats.cardTxCount() + ")", player));
        body.add(MessageUtil.getComponentParsed(
                "<gray>Ngân hàng: <green>" + fmt(stats.bankVnd()) + "đ <gray>| Thẻ cào: <yellow>" + fmt(stats.cardVnd()) + "đ", player));
        body.add(MessageUtil.getComponentParsed(
                "<gray>Gói nạp đã bán: <light_purple>" + stats.bundlePurchases() + " gói (" + fmt((long) stats.bundleRevenueVnd())
                        + "đ) <gray>| Lượt dùng mã: <aqua>" + stats.couponUsages(), player));

        if (!stats.topDonors().isEmpty()) {
            StringBuilder top = new StringBuilder("<gold><bold>★ Top 5 người nạp:</bold>");
            int rank = 1;
            for (AdminStatsService.TopDonor d : stats.topDonors()) {
                top.append("\n<gray>#").append(rank++).append(" <white>").append(d.playerName())
                        .append(" <gray>— <green>").append(fmt((long) d.totalVnd())).append("đ <gray>(")
                        .append(d.txCount()).append(" lần)");
            }
            body.add(MessageUtil.getComponentParsed(top.toString(), player));
        }

        List<DialogButtonSpec> buttons = List.of(
                new DialogButtonSpec(
                        MessageUtil.getComponentParsed("<green>📥 Xuất CSV Hôm Nay", player),
                        MessageUtil.getComponentParsed("<gray>Xuất file báo cáo CSV giao dịch hôm nay", player),
                        160,
                        (view, p) -> ExportCommand.execute(p, new String[]{"today"})
                ),
                new DialogButtonSpec(
                        MessageUtil.getComponentParsed("<yellow>📥 Xuất CSV Tháng Này", player),
                        MessageUtil.getComponentParsed("<gray>Xuất file báo cáo CSV giao dịch tháng này", player),
                        160,
                        (view, p) -> ExportCommand.execute(p, new String[]{"month"})
                ),
                new DialogButtonSpec(
                        MessageUtil.getComponentParsed("<aqua>🎬 Doanh Số Creator", player),
                        MessageUtil.getComponentParsed("<gray>Xem bảng thống kê mã Creator/Affiliate", player),
                        160,
                        (view, p) -> CreatorStatsCommand.execute(p, null)
                )
        );

        DialogButtonSpec close = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<gray>Đóng", player), 120);

        return PaperDialogSupport.showMultiAction(player, title, body, buttons, close, 2);
    }

    private static void sendStatsChat(CommandSender sender, AdminStatsService.RevenueStats stats) {
        MessageUtil.sendMessage(sender, "<gold><bold>====== THỐNG KÊ DOANH THU SIMPPAY ======");
        MessageUtil.sendMessage(sender, "<gray>• Hôm nay: <green><bold>" + fmt(stats.dailyVnd()) + "đ</bold> <gray>(" + stats.todayTxCount() + " đơn)");
        MessageUtil.sendMessage(sender, "<gray>• Tuần này: <yellow>" + fmt(stats.weeklyVnd()) + "đ <gray>| Tháng này: <green>" + fmt(stats.monthlyVnd()) + "đ");
        MessageUtil.sendMessage(sender, "<gray>• Năm nay: <yellow>" + fmt(stats.yearlyVnd()) + "đ <gray>| Tổng: <aqua><bold>" + fmt(stats.allTimeVnd()) + "đ");
        MessageUtil.sendMessage(sender, "<gray>• Ngân hàng: <green>" + fmt(stats.bankVnd()) + "đ <gray>(" + stats.bankTxCount()
                + " đơn) | Thẻ cào: <yellow>" + fmt(stats.cardVnd()) + "đ <gray>(" + stats.cardTxCount() + " đơn)");
        MessageUtil.sendMessage(sender, "<gray>• Gói nạp: <light_purple>" + stats.bundlePurchases() + " gói ("
                + fmt((long) stats.bundleRevenueVnd()) + "đ) <gray>| Lượt dùng mã: <aqua>" + stats.couponUsages());
        if (!stats.topDonors().isEmpty()) {
            MessageUtil.sendMessage(sender, "<gold>Top 5 người nạp:");
            int rank = 1;
            for (AdminStatsService.TopDonor d : stats.topDonors()) {
                MessageUtil.sendMessage(sender, "  <gray>#" + (rank++) + " <white>" + d.playerName()
                        + " <gray>— <green>" + fmt((long) d.totalVnd()) + "đ <gray>(" + d.txCount() + " lần)");
            }
        }
    }

    private static String fmt(long v) {
        return String.format("%,d", v);
    }
}
