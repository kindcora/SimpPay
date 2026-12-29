package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.config.types.MonthlyPassConfig;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.service.MonthlyPassService;
import org.simpmc.simppay.service.MonthlyPassService.PassStatus;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * Paper Native Dialog UI for the 30-day Monthly Pass ({@code /bank pass}).
 */
public final class PassDialog {
    private PassDialog() {
    }

    public static boolean open(Player player, PassStatus status) {
        if (player == null) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        MonthlyPassService svc = plugin != null ? plugin.getMonthlyPassService() : null;
        MonthlyPassConfig cfg = svc != null && svc.getConfig() != null ? svc.getConfig() : new MonthlyPassConfig();
        PassStatus s = status != null ? status : PassStatus.INACTIVE;
        long totalValueCoins = Math.max(0L, cfg.instantCoins) + (Math.max(0L, cfg.dailyCoins) * Math.max(1L, cfg.durationDays));

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FBBF24:#F472B6><bold>🌟 Thẻ Tháng VIP</bold></gradient> <#64748B>┃ <white>" + cfg.durationDays + " Ngày",
                player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<#94A3B8>▸ Trạng thái: " + (s.active()
                        ? "<#34D399><bold>ĐANG KÍCH HOẠT</bold> <gray>(còn <#38BDF8>" + s.daysRemaining() + " ngày<gray>)"
                        : "<#F87171>Chưa kích hoạt"),
                player));
        body.add(MessageUtil.getComponentParsed(
                "<#94A3B8>▸ Giá: <#34D399><bold>" + String.format("%,dđ", cfg.priceVnd)
                        + "</bold> <#475569>┃ <#94A3B8>Nhận ngay: <#FBBF24>+" + String.format("%,d xu", cfg.instantCoins)
                        + " <#475569>┃ <#94A3B8>Mỗi ngày: <#FBBF24>+" + String.format("%,d xu", cfg.dailyCoins),
                player));
        body.add(MessageUtil.getComponentParsed(
                "<#F472B6><bold>✦ Tổng giá trị " + cfg.durationDays + " ngày: " + String.format("%,d xu", totalValueCoins)
                        + "</bold> <gray>(tiết kiệm nhất server!)",
                player));

        List<DialogButtonSpec> buttons = new ArrayList<>();
        if (s.active() && s.canClaimToday() && svc != null) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#34D399><bold>🎁 Nhận Quà Hôm Nay (+" + String.format("%,d xu", cfg.dailyCoins) + ")", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Điểm danh nhận quà Thẻ Tháng ngày hôm nay", player),
                    200,
                    (v, pl) -> svc.handlePlayerClaimCommand(pl)
            ));
        }

        String buyLabel = s.active()
                ? "<#FBBF24><bold>✦ Gia Hạn Thêm " + cfg.durationDays + " Ngày (" + String.format("%,dđ", cfg.priceVnd) + ")"
                : "<#34D399><bold>✦ Mua Thẻ Tháng (" + String.format("%,dđ", cfg.priceVnd) + ")";
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed(buyLabel, player),
                MessageUtil.getComponentParsed("<#94A3B8>Tạo mã VietQR mua/gia hạn Thẻ Tháng (tự cộng dồn ngày)", player),
                200,
                (v, pl) -> BankingCommand.initiateMonthlyPassPurchase(pl)
        ));

        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#38BDF8>← Quay Lại Nạp VietQR", player),
                MessageUtil.getComponentParsed("<#94A3B8>Trở về giao diện nạp chính", player),
                160,
                (v, pl) -> BankingCommand.openBankGui(pl, "bank", GuiType.DIALOG)
        ));

        DialogButtonSpec closeBtn = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120);
        return PaperDialogSupport.showMultiAction(player, title, body, buttons, closeBtn, 1);
    }
}
