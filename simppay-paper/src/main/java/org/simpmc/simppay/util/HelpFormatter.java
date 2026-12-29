package org.simpmc.simppay.util;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CardConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.hook.AuthGuardHook;
import org.simpmc.simppay.service.HappyHourService;
import org.simpmc.simppay.service.PaymentService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Renders sleek, clickable, categorized Vietnamese help panels for {@code /bank help}
 * and {@code /simppayadmin help} (both in-game MiniMessage with hover/click shortcuts and clean Console output).
 */
public final class HelpFormatter {
    private static final String HEADER_BAR = "<#334155><st>━━━━━━━━━━</st> <gradient:#FF5F6D:#FFC371><bold>✦ SimpPay VietQR</bold></gradient> <#334155><st>━━━━━━━━━━</st>";
    private static final String ADMIN_BAR = "<#334155><st>━━━━━━━━</st> <gradient:#FF5F6D:#FFC371><bold>✦ SimpPay Admin</bold></gradient> <#334155><st>━━━━━━━━</st>";
    private static final String FOOTER_BAR = "<#334155><st>━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━</st>";

    private HelpFormatter() {
    }

    /**
     * Builds the player-facing {@code /bank help} MiniMessage lines (unit-testable without Bukkit runtime).
     */
    public static List<String> buildPlayerHelpLines(
            String label,
            String provider,
            long minVnd,
            String rateStr,
            String happyHourText,
            String activeCode,
            long pendingRewards,
            boolean cardEnabled
    ) {
        String cmd = (label != null && !label.isBlank()) ? label : "bank";
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add(HEADER_BAR);
        lines.add(" <#94A3B8>▸ Cổng: <#38BDF8><bold>" + provider
                + "</bold> <#475569>┃ <#94A3B8>Tỷ lệ: <#34D399><bold>1.000đ = " + rateStr + " xu</bold>"
                + " <#475569>┃ <#94A3B8>Tối thiểu: <white>" + String.format("%,dđ", minVnd));

        if (happyHourText != null && !happyHourText.isBlank()) {
            lines.add(" <#FBBF24><bold>★ GIỜ VÀNG:</bold> " + happyHourText);
        }
        if ((activeCode != null && !activeCode.isBlank()) || pendingRewards > 0) {
            StringBuilder status = new StringBuilder(" ");
            if (activeCode != null && !activeCode.isBlank()) {
                status.append("<#C084FC>🏷 Mã đang dùng: <#FBBF24><bold>").append(activeCode).append("</bold>");
            }
            if (pendingRewards > 0) {
                if (status.length() > 1) {
                    status.append(" <#475569>┃ ");
                }
                status.append("<click:run_command:'/" + cmd + " claim'><hover:show_text:'<green>Bấm để nhận ngay quà nạp đang chờ'>"
                        + "<#FBBF24><bold>🎁 " + pendingRewards + " quà chờ nhận</bold> <#34D399>[Nhận ngay]</hover></click>");
            }
            lines.add(status.toString());
        }

        lines.add("");
        lines.add(playerCmdLine("/" + cmd, "run_command", "/" + cmd, "Mở giao diện nạp VietQR đẹp nhất (tự nhận diện client)"));
        lines.add(playerCmdLine("/" + cmd + " <số tiền>", "suggest_command", "/" + cmd + " 50000", "Tạo nhanh mã VietQR nạp xu"));
        lines.add(playerCmdLine("/" + cmd + " goi [id]", "run_command", "/" + cmd + " goi", "Mở Cửa hàng Gói Nạp Đặc Biệt (Tân Thủ, VIP...)"));
        lines.add(playerCmdLine("/" + cmd + " pass [claim|buy]", "run_command", "/" + cmd + " pass", "Thẻ Tháng 30 Ngày — mua 1 lần nhận quà mỗi ngày"));
        lines.add(playerCmdLine("/" + cmd + " top [month|week|day|all]", "run_command", "/" + cmd + " top", "Bảng Xếp Hạng Top Nạp & khoảng cách leo hạng"));
        lines.add(playerCmdLine("/" + cmd + " code <mã|clear>", "suggest_command", "/" + cmd + " code ", "Nhập mã khuyến mãi hoặc mã ủng hộ Creator"));
        lines.add(playerCmdLine("/" + cmd + " gift <tên> <tiền|gói>", "suggest_command", "/" + cmd + " gift ", "Tặng xu hoặc tặng Gói Nạp cho bạn bè"));
        lines.add(playerCmdLine("/" + cmd + " claim", "run_command", "/" + cmd + " claim", "Nhận vật phẩm nạp tiền đang chờ (offline/đầy túi)"));
        lines.add(playerCmdLine("/" + cmd + " cancel", "run_command", "/" + cmd + " cancel", "Hủy phiên mã VietQR đang chờ thanh toán"));
        lines.add(playerCmdLine("/" + cmd + " menu <#475569>| <#38BDF8>/" + cmd + " dialog", "run_command", "/" + cmd + " menu", "Chọn nhanh GUI Menu rương hoặc Dialog mới"));
        lines.add(playerCmdLine("/lichsunapthe", "run_command", "/lichsunapthe", "Xem lại lịch sử nạp tiền của bạn"));
        if (cardEnabled) {
            lines.add(playerCmdLine("/napthe", "run_command", "/napthe", "Mở giao diện nạp thẻ cào điện thoại"));
        }

        lines.add("");
        lines.add(" <#64748B>Thao tác nhanh: "
                + quickPill("<#34D399>", "✦ Mở GUI", "/" + cmd, "Mở giao diện nạp VietQR")
                + " " + quickPill("<#FBBF24>", "🎁 Gói Nạp", "/" + cmd + " goi", "Mở Cửa hàng Gói Nạp")
                + " " + quickPill("<#F472B6>", "🌟 Thẻ Tháng", "/" + cmd + " pass", "Mở Thẻ Tháng 30 Ngày")
                + " " + quickPill("<#F59E0B>", "🏆 Top Nạp", "/" + cmd + " top", "Xem Bảng Xếp Hạng Top Nạp")
                + " " + quickPill("<#C084FC>", "🏷 Nhập Mã", "/" + cmd + " code ", true, "Nhập mã khuyến mãi / Creator"));
        lines.add(FOOTER_BAR);
        return lines;
    }

    public static void sendPlayerHelp(Player player, String label) {
        SPPlugin plugin = SPPlugin.getInstance();
        BankingConfig bankCfg = ConfigManager.getInstance() != null ? ConfigManager.getInstance().getConfig(BankingConfig.class) : null;
        CoinsConfig coinsCfg = ConfigManager.getInstance() != null ? ConfigManager.getInstance().getConfig(CoinsConfig.class) : null;
        CardConfig cardCfg = ConfigManager.getInstance() != null ? ConfigManager.getInstance().getConfig(CardConfig.class) : null;

        String provider = (bankCfg != null && bankCfg.bankApi != null) ? bankCfg.bankApi.name() : "PAYOS";
        long minVnd = bankCfg != null ? Math.max(1000L, bankCfg.minBanking) : 10_000L;
        double rate = coinsCfg != null ? coinsCfg.getEffectiveBankRatePer1000() : 1.0;
        String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();

        String hhText = null;
        if (plugin != null && plugin.getHappyHourService() != null) {
            Optional<HappyHourService.ActiveHappyHour> hh = plugin.getHappyHourService().getCurrentActive();
            if (hh.isPresent()) {
                hhText = "<white>" + hh.get().name() + " <#34D399>(+" + hh.get().formattedPercent()
                        + "% xu) <#94A3B8>— Còn <#FBBF24>" + hh.get().formattedRemaining();
            }
        }
        String activeCode = (plugin != null && plugin.getCouponService() != null && player != null)
                ? plugin.getCouponService().getActiveCode(player.getUniqueId())
                : null;
        long pending = 0L;
        if (plugin != null && plugin.getCacheDataService() != null && player != null) {
            AtomicLong cached = plugin.getCacheDataService().getPlayerPendingRewards().get(player.getUniqueId());
            if (cached != null) {
                pending = cached.get();
            }
        }
        boolean cardEnabled = cardCfg != null && cardCfg.enabled;

        for (String line : buildPlayerHelpLines(label, provider, minVnd, rateStr, hhText, activeCode, pending, cardEnabled)) {
            MessageUtil.sendRawMessage(player, line);
        }
    }

    /**
     * Builds the admin-facing {@code /simppayadmin help} MiniMessage lines (unit-testable without Bukkit runtime).
     */
    public static List<String> buildAdminHelpLines(String label, String version, String provider, String authProvider) {
        String cmd = (label != null && !label.isBlank()) ? label : "simppayadmin";
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add(ADMIN_BAR);
        lines.add(" <#94A3B8>▸ Phiên bản: <white>v" + version
                + " <#475569>┃ <#94A3B8>Cổng: <#38BDF8>" + provider
                + " <#475569>┃ <#94A3B8>AuthGuard: <#34D399>" + authProvider);
        lines.add("");

        lines.add(" <#FBBF24><bold>📊 Thống Kê & Báo Cáo</bold>");
        lines.add(adminCmdLine("/" + cmd + " stats [dialog|chat]", "run_command", "/" + cmd + " stats", "Bảng thống kê doanh thu, top nạp, gói & coupon"));
        lines.add(adminCmdLine("/" + cmd + " export [today|week|month|all]", "suggest_command", "/" + cmd + " export ", "Xuất báo cáo kế toán CSV UTF-8 BOM"));
        lines.add(adminCmdLine("/" + cmd + " creator [tên|all]", "run_command", "/" + cmd + " creator all", "Thống kê doanh số & hoa hồng Creator/Affiliate"));
        lines.add(adminCmdLine("/" + cmd + " viewhistory [tên]", "suggest_command", "/" + cmd + " viewhistory ", "Xem lịch sử nạp toàn server hoặc của 1 người chơi"));

        lines.add("");
        lines.add(" <#38BDF8><bold>🛡 Đối Soát & Bảo Mật (Server Crack)</bold>");
        lines.add(adminCmdLine("/" + cmd + " reconcile <refId> <tên|uuid> [tiền]", "suggest_command", "/" + cmd + " reconcile ", "Truy vấn PayOS/SePay xác thực & bù đơn quá hạn"));
        lines.add(adminCmdLine("/" + cmd + " migrateuuid <cũ> <mới> <#F87171>[🔒]", "suggest_command", "/" + cmd + " migrateuuid ", "Gộp toàn bộ dữ liệu nạp sang UUID mới (Console/WL)"));
        lines.add(adminCmdLine("/" + cmd + " deleteplayer <tên|uuid> <#F87171>[🔒]", "suggest_command", "/" + cmd + " deleteplayer ", "Xóa lịch sử, streak, gói & quà chờ (Console/WL)"));

        lines.add("");
        lines.add(" <#34D399><bold>⚙ Hệ Thống & Kiểm Thử</bold>");
        lines.add(adminCmdLine("/" + cmd + " reload", "run_command", "/" + cmd + " reload", "Tải lại config, cổng thanh toán, Giờ Vàng & đồng bộ"));
        lines.add(adminCmdLine("/" + cmd + " reloadservermilestone", "run_command", "/" + cmd + " reloadservermilestone", "Tải lại mốc nạp toàn server & BossBar"));
        lines.add(adminCmdLine("/" + cmd + " reloadplayermilestone <tên>", "suggest_command", "/" + cmd + " reloadplayermilestone ", "Tải lại mốc nạp cá nhân của 1 người chơi"));
        lines.add(adminCmdLine("/" + cmd + " fakebank <tiền> [tên] <#F87171>[🔒]", "suggest_command", "/" + cmd + " fakebank 50000 ", "Giả lập nạp VietQR thành công (Console/WL)"));
        lines.add(adminCmdLine("/" + cmd + " fakecard <true|false> [tên] <#F87171>[🔒]", "suggest_command", "/" + cmd + " fakecard false ", "Giả lập nạp thẻ cào thành công (Console/WL)"));

        lines.add("");
        lines.add(" <#64748B>Nhanh: "
                + quickPill("<#FBBF24>", "📊 Thống Kê", "/" + cmd + " stats", "Mở bảng thống kê doanh thu")
                + " " + quickPill("<#34D399>", "🔄 Reload", "/" + cmd + " reload", "Tải lại toàn bộ cấu hình")
                + " " + quickPill("<#38BDF8>", "📁 Export CSV", "/" + cmd + " export month", "Xuất báo cáo tháng này ra file CSV")
                + " " + quickPill("<#C084FC>", "⭐ Creator", "/" + cmd + " creator all", "Xem bảng hoa hồng Creator"));
        lines.add(" <#64748B>Ghi chú: <#F87171>[🔒] <#64748B>= Lệnh nhạy cảm, mặc định chỉ chạy từ Console hoặc whitelist.");
        lines.add(FOOTER_BAR);
        return lines;
    }

    public static void sendAdminHelp(CommandSender sender, String label) {
        SPPlugin plugin = SPPlugin.getInstance();
        String version = (plugin != null && plugin.getDescription() != null) ? plugin.getDescription().getVersion() : "1.8.0";
        String provider = String.valueOf(PaymentService.getBankAPI());
        String auth = String.valueOf(AuthGuardHook.getDetectedProvider());
        for (String line : buildAdminHelpLines(label, version, provider, auth)) {
            MessageUtil.sendRawMessage(sender, line);
        }
    }

    private static String playerCmdLine(String displayCmd, String clickType, String clickVal, String desc) {
        String hover = "run_command".equals(clickType) ? "<green>▸ Bấm để chạy ngay" : "<yellow>▸ Bấm để điền sẵn lệnh";
        return " <#FBBF24>▸ <click:" + clickType + ":'" + clickVal + "'><hover:show_text:'" + hover
                + "'><#38BDF8>" + displayCmd + "</hover></click> <#475569>— <#CBD5E1>" + desc;
    }

    private static String adminCmdLine(String displayCmd, String clickType, String clickVal, String desc) {
        String hover = "run_command".equals(clickType) ? "<green>▸ Bấm để chạy ngay" : "<yellow>▸ Bấm để điền sẵn lệnh";
        return " <#64748B>▪ <click:" + clickType + ":'" + clickVal + "'><hover:show_text:'" + hover
                + "'><white>" + displayCmd + "</hover></click> <#475569>— <#94A3B8>" + desc;
    }

    private static String quickPill(String colorTag, String text, String command, String hover) {
        return quickPill(colorTag, text, command, false, hover);
    }

    private static String quickPill(String colorTag, String text, String command, boolean suggest, String hover) {
        String action = suggest ? "suggest_command" : "run_command";
        return "<click:" + action + ":'" + command + "'><hover:show_text:'<gray>" + hover + "'>"
                + colorTag + "<bold>[" + text + "]</bold></hover></click>";
    }
}
