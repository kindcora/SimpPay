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
import org.simpmc.simppay.service.HappyHourService;
import org.simpmc.simppay.util.MessageUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Modern Minecraft Native Dialog GUI for VietQR bank deposits (Paper/Purpur/Folia 1.21.7+ / 26.x).
 */
public final class BankDialog {
    private static final List<Long> FALLBACK_AMOUNTS = List.of(10_000L, 20_000L, 50_000L, 100_000L, 200_000L, 500_000L);
    private static final String CUSTOM_AMOUNT_KEY = "amount";
    private static final String COUPON_CODE_KEY = "coupon_code";

    private BankDialog() {
    }

    public static boolean openMainDialog(Player player) {
        if (player == null || !org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
        String provider = bankingConfig != null && bankingConfig.bankApi != null ? bankingConfig.bankApi.name() : "PAYOS";
        double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
        String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
        double promoRate = coinsConfig != null ? coinsConfig.getEffectivePromoRate() : 0.0;

        List<Long> amounts = (bankingConfig != null && bankingConfig.suggestedAmounts != null && !bankingConfig.suggestedAmounts.isEmpty())
                ? bankingConfig.suggestedAmounts.stream().filter(a -> a != null && a >= 1000L).toList()
                : FALLBACK_AMOUNTS;

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#E34949:#D8DB5C><bold>SimpPay</bold> <white>— Nạp VietQR", player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<gray>Cổng thanh toán: <aqua><bold>" + provider
                        + "</bold></aqua> <gray>| Tỷ lệ: <green><bold>1.000đ = " + rateStr + " xu</bold></green>", player));

        // Happy Hour / Promo live banner
        Optional<HappyHourService.ActiveHappyHour> hh = (plugin != null && plugin.getHappyHourService() != null)
                ? plugin.getHappyHourService().getCurrentActive()
                : Optional.empty();
        if (hh.isPresent()) {
            HappyHourService.ActiveHappyHour active = hh.get();
            body.add(MessageUtil.getComponentParsed(
                    "<gold><bold>★ GIỜ VÀNG " + active.name() + " (+" + active.formattedPercent()
                            + "% xu)</bold> <gray>— Còn <yellow>" + active.formattedRemaining(), player));
        } else if (promoRate > 0.0) {
            String promoPct = BigDecimal.valueOf(promoRate * 100.0).stripTrailingZeros().toPlainString();
            body.add(MessageUtil.getComponentParsed(
                    "<gold><bold>★ Đang có khuyến mãi +" + promoPct + "% xu!</bold></gold>", player));
        }

        // Streak & Active Coupon status line
        long streak = 0L;
        if (plugin != null && plugin.getCacheDataService() != null) {
            AtomicLong cached = plugin.getCacheDataService().getPlayerStreakValue().get(player.getUniqueId());
            if (cached != null) {
                streak = cached.get();
            }
        }
        String activeCode = (plugin != null && plugin.getCouponService() != null)
                ? plugin.getCouponService().getActiveCode(player.getUniqueId())
                : null;
        if (streak > 0 || (activeCode != null && !activeCode.isBlank())) {
            StringBuilder statusLine = new StringBuilder();
            if (streak > 0) {
                statusLine.append("<gold>🔥 Chuỗi nạp: <yellow><bold>").append(streak).append(" ngày</bold>");
            }
            if (activeCode != null && !activeCode.isBlank()) {
                if (statusLine.length() > 0) {
                    statusLine.append(" <gray>| ");
                }
                statusLine.append("<light_purple>🏷 Mã đang dùng: <yellow><bold>").append(activeCode);
            }
            body.add(MessageUtil.getComponentParsed(statusLine.toString(), player));
        }

        body.add(MessageUtil.getComponentParsed(
                "<gray>Chọn mệnh giá bên dưới, mua <gold>Gói Nạp</gold> hoặc nhập <yellow>số tiền tùy ý</yellow> (tối thiểu <white>"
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

        // Bundle Store shortcut
        if (plugin != null && plugin.getBundleService() != null && plugin.getBundleService().isEnabled()) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<gold><bold>🎁 Gói Nạp Đặc Biệt", player),
                    MessageUtil.getComponentParsed("<gray>Mua thẳng gói Tân Thủ, VIP, Combo Key bằng VietQR", player),
                    160,
                    (view, p) -> BankingCommand.openBundlesGui(p, org.simpmc.simppay.data.GuiType.DIALOG)
            ));
        }

        // Coupon / Creator code input dialog
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed(
                        activeCode != null ? "<light_purple><bold>🏷 Đổi mã (" + activeCode + ")" : "<light_purple><bold>🏷 Nhập mã giảm giá / Creator",
                        player),
                MessageUtil.getComponentParsed("<gray>Áp dụng mã khuyến mãi hoặc mã ủng hộ YouTuber/TikToker", player),
                160,
                (view, p) -> openCouponDialog(p)
        ));

        // Custom amount button opens Confirmation Dialog with TextDialogInput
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

    public static boolean openCouponDialog(Player player) {
        if (player == null) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        String existing = (plugin != null && plugin.getCouponService() != null)
                ? plugin.getCouponService().getActiveCode(player.getUniqueId())
                : "";

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#A855F7:#EC4899><bold>SimpPay</bold> <white>— Mã Khuyến Mãi / Creator", player);
        List<Component> body = List.of(
                MessageUtil.getComponentParsed(
                        "<gray>Nhập mã khuyến mãi hoặc mã Creator (nhập <white>clear <gray>để gỡ mã hiện tại).", player)
        );
        List<TextInputSpec> inputs = List.of(
                new TextInputSpec(
                        COUPON_CODE_KEY,
                        MessageUtil.getComponentParsed("<light_purple>Mã khuyến mãi / Creator", player),
                        existing != null ? existing : "",
                        220,
                        48
                )
        );

        DialogButtonSpec applyBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<green><bold>✔ Áp dụng mã", player),
                MessageUtil.getComponentParsed("<gray>Kiểm tra và áp dụng mã cho phiên nạp tiếp theo", player),
                140,
                (view, p) -> {
                    String code = view != null ? view.getText(COUPON_CODE_KEY) : "";
                    BankingCommand.applyCouponCode(p, code != null ? code.trim() : "");
                }
        );
        DialogButtonSpec backBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<gray>← Quay lại", player),
                MessageUtil.getComponentParsed("<gray>Quay lại màn hình nạp tiền", player),
                120,
                (view, p) -> openMainDialog(p)
        );

        return PaperDialogSupport.showConfirmationWithInputs(player, title, body, inputs, applyBtn, backBtn);
    }
}
