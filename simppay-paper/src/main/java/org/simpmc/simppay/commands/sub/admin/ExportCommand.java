package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.service.AdminStatsService;
import org.simpmc.simppay.util.MessageUtil;

import java.io.File;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/**
 * Exports accounting CSV reports into {@code plugins/SimpPay/exports/}.
 * Usage: {@code /simppayadmin export [today|week|month|all|YYYY-MM-DD YYYY-MM-DD]}
 */
public final class ExportCommand {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private ExportCommand() {
    }

    public static void execute(CommandSender sender, String[] rangeArgs) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getAdminStatsService() == null) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Dịch vụ xuất báo cáo chưa sẵn sàng!");
            return;
        }

        LocalDate today = LocalDate.now(VN_ZONE);
        LocalDate fromDate;
        LocalDate toDate;

        if (rangeArgs == null || rangeArgs.length == 0 || "month".equalsIgnoreCase(rangeArgs[0])) {
            fromDate = today.withDayOfMonth(1);
            toDate = today;
        } else {
            String first = rangeArgs[0].toLowerCase(Locale.ROOT);
            switch (first) {
                case "today" -> {
                    fromDate = today;
                    toDate = today;
                }
                case "week" -> {
                    fromDate = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                    toDate = today;
                }
                case "all" -> {
                    fromDate = null;
                    toDate = null;
                }
                default -> {
                    try {
                        fromDate = LocalDate.parse(rangeArgs[0].trim());
                        toDate = (rangeArgs.length >= 2) ? LocalDate.parse(rangeArgs[1].trim()) : today;
                        if (toDate.isBefore(fromDate)) {
                            MessageUtil.sendMessage(sender, "<color:#ff5555>Ngày kết thúc phải lớn hơn hoặc bằng ngày bắt đầu!");
                            return;
                        }
                    } catch (Exception e) {
                        MessageUtil.sendMessage(sender, "<color:#ff5555>Cách dùng: <white>/simppayadmin export <today|week|month|all|YYYY-MM-DD YYYY-MM-DD>");
                        return;
                    }
                }
            }
        }

        LocalDate finalFrom = fromDate;
        LocalDate finalTo = toDate;
        File exportDir = new File(plugin.getDataFolder(), "exports");

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            try {
                AdminStatsService.ExportResult res = plugin.getAdminStatsService().exportCsv(exportDir, finalFrom, finalTo, VN_ZONE);
                MessageUtil.sendMessage(sender, "<green><bold>✔ Xuất CSV thành công!</bold> <gray>File: <white>plugins/SimpPay/exports/"
                        + res.file().getName() + " <gray>| <yellow>" + res.rowCount() + " giao dịch <gray>| Tổng: <green>"
                        + String.format("%,dđ", Math.round(res.totalVnd())));
            } catch (Exception e) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>Lỗi khi xuất file CSV: <white>" + e.getMessage());
                e.printStackTrace();
            }
        });
    }
}
