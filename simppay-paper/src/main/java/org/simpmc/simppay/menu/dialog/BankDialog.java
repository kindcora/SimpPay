package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.TextInputSpec;
import org.simpmc.simppay.util.MessageUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Modern Minecraft Native Dialog GUI for VietQR bank deposits (Paper/Purpur/Folia 1.21.7+ / 26.x).
 */
public final class BankDialog {
    private static final List<Long> FALLBACK_AMOUNTS = List.of(10_000L, 20_000L, 50_000L, 100_000L, 200_000L, 500_000L);
    private static final String CUSTOM_AMOUNT_KEY = "amount";

    private BankDialog() {
    }

    public static boolean openMainDialog(Player player) {
        if (player == null) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
        String provider = bankingConfig != null && bankingConfig.bankApi != null ? bankingConfig.bankApi.name() : "PAYOS";
        double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
        String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
        double promoRate = coinsConfig != null ? coinsConfig.getPromoRate() : 0.0;

        List<Long> amounts = (bankingConfig != null && bankingConfig.suggestedAmounts != null && !bankingConfig.suggestedAmounts.isEmpty())
                ? bankingConfig.suggestedAmounts.stream().filter(a -> a != null && a >= 1000L).toList()
                : FALLBACK_AMOUNTS;

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#E34949:#D8DB5C><bold>SimpPay</bold> <white>— Nạp VietQR", player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<gray>Cổng thanh toán: <aqua><bold>" + provider
                        + "</bold></aqua> <gray>| Tỷ lệ: <green><bold>1.000đ = " + rateStr + " xu</bold></green>", player));
        if (promoRate > 0.0) {
            String promoPct = BigDecimal.valueOf(promoRate * 100.0).stripTrailingZeros().toPlainString();
            body.add(MessageUtil.getComponentParsed(
                    "<gold><bold>★ Đang có khuyến mãi +" + promoPct + "% xu!</bold></gold>", player));
        }
        body.add(MessageUtil.getComponentParsed(
                "<gray>Chọn nhanh mệnh giá bên dưới hoặc bấm <yellow>Nhập số tiền khác</yellow> (tối thiểu <white>"
                        + String.format("%,dđ", minBanking) + "<gray>).", player));

        List<DialogButtonSpec> buttons = new ArrayList<>();
        for (long amt : amounts) {
            long coins = coinsConfig != null ? coinsConfig.calculateBankCoins(amt) : amt / 1000L;
            String amtText = String.format("%,dđ", amt);
            String coinsText = String.format("%,d xu", coins);
            Component label = MessageUtil.getComponentParsed(
                    "<green><bold>" + amtText + "</bold> <gray>(<yellow>+" + coinsText + "<gray>)", player);
            Component tooltip = MessageUtil.getComponentParsed(
                    "<gray>Nạp <white>" + amtText + " <gray>qua <aqua>" + provider + "\n<gray>Nhận ngay: <yellow>" + coinsText, player);
            buttons.add(new DialogButtonSpec(label, tooltip, 160, (view, p) ->
                    BankingCommand.initiateDeposit(p, amt)
            ));
        }

        // Custom amount button opens a second native Confirmation Dialog with TextDialogInput
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<yellow><bold>✎ Nhập số tiền khác...", player),
                MessageUtil.getComponentParsed("<gray>Tự nhập số tiền tùy ý (chia hết cho 1.000đ)", player),
                160,
                (view, p) -> openCustomAmountDialog(p)
        ));

        // History shortcut
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<aqua>📜 Xem lịch sử nạp", player),
                MessageUtil.getComponentParsed("<gray>Xem các giao dịch nạp tiền của bạn", player),
                160,
                (view, p) -> HistoryDialog.openAsync(p, 0)
        ));

        // Cancel active banking session button (only when player currently has one)
        if (plugin != null && plugin.getPaymentService() != null
                && plugin.getPaymentService().getPlayerBankingSessionPayment().containsKey(player.getUniqueId())) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<red><bold>✖ Hủy phiên nạp đang chờ", player),
                    MessageUtil.getComponentParsed("<gray>Hủy mã VietQR hiện tại để tạo phiên mới", player),
                    160,
                    (view, p) -> CancelCommand.execute(p)
            ));
        }

        DialogButtonSpec exitButton = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<gray>Đóng", player), 120);

        return PaperDialogSupport.showMultiAction(player, title, body, buttons, exitButton, 2);
    }

    public static boolean openCustomAmountDialog(Player player) {
        if (player == null) {
            return false;
        }
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#E34949:#D8DB5C><bold>SimpPay</bold> <white>— Nhập Số Tiền", player);
        List<Component> body = List.of(
                MessageUtil.getComponentParsed(
                        "<gray>Nhập số tiền muốn nạp bằng VND (phải chia hết cho <white>1.000<gray>, tối thiểu <white>"
                                + String.format("%,dđ", minBanking) + "<gray>).", player)
        );
        List<TextInputSpec> inputs = List.of(
                new TextInputSpec(
                        CUSTOM_AMOUNT_KEY,
                        MessageUtil.getComponentParsed("<yellow>Số tiền nạp (VND)", player),
                        String.valueOf(minBanking),
                        220,
                        15
                )
        );

        DialogButtonSpec confirmBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<green><bold>✔ Tạo mã VietQR", player),
                MessageUtil.getComponentParsed("<gray>Xác nhận và nhận mã QR trên tay", player),
                140,
                (view, p) -> {
                    String raw = view != null ? view.getText(CUSTOM_AMOUNT_KEY) : null;
                    String cleaned = raw != null ? raw.replaceAll("[,._\\s]", "") : "";
                    BankingCommand.initiateDepositFromInput(p, cleaned);
                }
        );

        DialogButtonSpec backBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<gray>← Quay lại", player),
                MessageUtil.getComponentParsed("<gray>Quay lại màn hình chọn mệnh giá", player),
                120,
                (view, p) -> openMainDialog(p)
        );

        return PaperDialogSupport.showConfirmationWithInputs(player, title, body, inputs, confirmBtn, backBtn);
    }
}
