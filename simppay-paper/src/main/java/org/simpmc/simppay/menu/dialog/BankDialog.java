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
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Nạp VietQR", player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<#94A3B8>▸ Cổng: <#38BDF8><bold>" + provider
                        + "</bold> <#475569>┃ <#94A3B8>Tỷ lệ: <#34D399><bold>1.000đ = " + rateStr + " xu</bold>"
                        + " <#475569>┃ <#94A3B8>Tối thiểu: <white>" + String.format("%,dđ", minBanking), player));

        // Happy Hour / Promo live banner
        Optional<HappyHourService.ActiveHappyHour> hh = (plugin != null && plugin.getHappyHourService() != null)
                ? plugin.getHappyHourService().getCurrentActive()
                : Optional.empty();
        if (hh.isPresent()) {
            HappyHourService.ActiveHappyHour active = hh.get();
            body.add(MessageUtil.getComponentParsed(
                    "<#FBBF24><bold>★ GIỜ VÀNG " + active.name() + " (+" + active.formattedPercent()
                            + "% xu)</bold> <#475569>┃ <#94A3B8>Còn <#FBBF24>" + active.formattedRemaining(), player));
        } else if (promoRate > 0.0) {
            String promoPct = BigDecimal.valueOf(promoRate * 100.0).stripTrailingZeros().toPlainString();
            body.add(MessageUtil.getComponentParsed(
                    "<#FBBF24><bold>★ Đang có khuyến mãi +" + promoPct + "% xu!</bold>", player));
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
                statusLine.append("<#FBBF24>🔥 Chuỗi nạp: <white><bold>").append(streak).append(" ngày</bold>");
            }
            if (activeCode != null && !activeCode.isBlank()) {
                if (statusLine.length() > 0) {
                    statusLine.append(" <#475569>┃ ");
                }
                statusLine.append("<#C084FC>🏷 Mã đang dùng: <#FBBF24><bold>").append(activeCode);
            }
            body.add(MessageUtil.getComponentParsed(statusLine.toString(), player));
        }

        // VIP Tier live progress bar & Community Donation Goal
        if (plugin != null && plugin.getVipTierService() != null && plugin.getVipTierService().isEnabled()) {
            long totalSpent = 0L;
            if (plugin.getCacheDataService() != null) {
                AtomicLong cachedTot = plugin.getCacheDataService().getPlayerTotalValue().get(player.getUniqueId());
                if (cachedTot != null) {
                    totalSpent = cachedTot.get();
                }
            }
            var vip = plugin.getVipTierService().resolveStatus(totalSpent);
            String bar = org.simpmc.simppay.service.VipTierService.buildProgressBar(vip.progressPercent(), 10);
            if (vip.isMaxTier()) {
                body.add(MessageUtil.getComponentParsed(
                        "<#FBBF24>✦ Hạng: " + vip.currentTierDisplayName() + " <#475569>┃ <#34D399><bold>+"
                                + vip.formattedBonusPercent() + "% xu vĩnh viễn</bold> <gray>(MAX)", player));
            } else if (vip.nextTier() != null) {
                body.add(MessageUtil.getComponentParsed(
                        "<#FBBF24>✦ Hạng: " + vip.currentTierDisplayName() + " " + bar + " <#94A3B8>Thiếu <#FBBF24><bold>"
                                + String.format("%,dđ", vip.remainingToNextVnd()) + "</bold> <#94A3B8>→ " + vip.nextTier().getDisplayName(), player));
            }
        }
        if (plugin != null && plugin.getCelebrationService() != null) {
            var goal = plugin.getCelebrationService().getCachedGoalProgress();
            if (goal.enabled()) {
                body.add(MessageUtil.getComponentParsed(
                        "<#F59E0B>★ Mục tiêu cộng đồng: <white>" + String.format("%,dđ", goal.currentVnd())
                                + " <#475569>/ <#34D399>" + String.format("%,dđ", goal.targetVnd())
                                + " <#94A3B8>(" + String.format("%.0f%%", goal.percent()) + ")", player));
            }
        }

        body.add(MessageUtil.getComponentParsed(
                "<#94A3B8>Chọn mệnh giá bên dưới, mua <#FBBF24>Gói Nạp / Thẻ Tháng<#94A3B8> hoặc xem <#F59E0B>Top Nạp<#94A3B8>.", player));

        List<DialogButtonSpec> buttons = new ArrayList<>();

        long pendingCount = 0L;
        if (plugin != null && plugin.getCacheDataService() != null) {
            AtomicLong cachedPending = plugin.getCacheDataService().getPlayerPendingRewards().get(player.getUniqueId());
            if (cachedPending != null) {
                pendingCount = cachedPending.get();
            }
        }
        if (pendingCount > 0 && plugin != null && plugin.getPendingRewardService() != null) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#FBBF24><bold>🎁 Nhận Quà Chờ (" + pendingCount + ")", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Nhận ngay <#FBBF24>" + pendingCount + " <#94A3B8>phần thưởng nạp tiền đang chờ (/bank claim)", player),
                    200,
                    (view, p) -> plugin.getPendingRewardService().tryDeliverForPlayer(p, true)
            ));
        }

        for (long amt : amounts) {
            long coins = coinsConfig != null ? coinsConfig.calculateBankCoins(amt) : amt / 1000L;
            String amtText = String.format("%,dđ", amt);
            String coinsText = String.format("%,d xu", coins);
            Component label = MessageUtil.getComponentParsed(
                    "<#34D399><bold>✦ " + amtText + "</bold> <#64748B>(<#FBBF24>+" + coinsText + "<#64748B>)", player);
            Component tooltip = MessageUtil.getComponentParsed(
                    "<#94A3B8>▸ Nạp <white>" + amtText + " <#94A3B8>qua <#38BDF8>" + provider + "\n<#94A3B8>▸ Nhận ngay: <#FBBF24><bold>+" + coinsText, player);
            buttons.add(new DialogButtonSpec(label, tooltip, 165, (view, p) ->
                    BankingCommand.initiateDeposit(p, amt)
            ));
        }

        // Bundle Store shortcut
        if (plugin != null && plugin.getBundleService() != null && plugin.getBundleService().isEnabled()) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#FBBF24><bold>🎁 Gói Nạp Đặc Biệt", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Mua thẳng gói Tân Thủ, VIP, Combo Key bằng VietQR", player),
                    165,
                    (view, p) -> BankingCommand.openBundlesGui(p, org.simpmc.simppay.data.GuiType.DIALOG)
            ));
        }

        // Monthly Pass shortcut (shows ready badge when daily reward can be claimed!)
        if (plugin != null && plugin.getMonthlyPassService() != null && plugin.getMonthlyPassService().isEnabled()) {
            var passSt = plugin.getMonthlyPassService().getCachedStatus(player.getUniqueId(), System.currentTimeMillis());
            String passBtnText = passSt.active()
                    ? (passSt.canClaimToday() ? "<#34D399><bold>🌟 Thẻ Tháng [Nhận Quà!]" : "<#F472B6><bold>🌟 Thẻ Tháng (" + passSt.daysRemaining() + "d)")
                    : "<#F472B6><bold>🌟 Thẻ Tháng 30 Ngày";
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed(passBtnText, player),
                    MessageUtil.getComponentParsed("<#94A3B8>Mua 1 lần nhận quà mỗi ngày trong 30 ngày (/bank pass)", player),
                    165,
                    (view, p) -> BankingCommand.openMonthlyPassGui(p, org.simpmc.simppay.data.GuiType.DIALOG)
            ));
        }

        // Leaderboard shortcut
        if (plugin != null && plugin.getLeaderboardService() != null) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#F59E0B><bold>🏆 Bảng Xếp Hạng Top", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Xem Top nạp Tháng/Tuần/Ngày/Tổng & khoảng cách leo hạng (/bank top)", player),
                    165,
                    (view, p) -> BankingCommand.openLeaderboardGui(p, org.simpmc.simppay.service.LeaderboardService.Period.MONTHLY, org.simpmc.simppay.data.GuiType.DIALOG)
            ));
        }

        // Coupon / Creator code input dialog
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed(
                        activeCode != null ? "<#C084FC><bold>🏷 Đổi mã (" + activeCode + ")" : "<#C084FC><bold>🏷 Mã Giảm Giá / Creator",
                        player),
                MessageUtil.getComponentParsed("<#94A3B8>Áp dụng mã khuyến mãi hoặc mã ủng hộ YouTuber/TikToker", player),
                165,
                (view, p) -> openCouponDialog(p)
        ));

        // Custom amount button opens Confirmation Dialog with TextDialogInput
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#FACC15><bold>✎ Nhập Số Tiền Khác...", player),
                MessageUtil.getComponentParsed("<#94A3B8>Tự nhập số tiền tùy ý (chia hết cho 1.000đ)", player),
                165,
                (view, p) -> openCustomAmountDialog(p)
        ));

        // History shortcut
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#38BDF8><bold>📜 Lịch Sử Nạp", player),
                MessageUtil.getComponentParsed("<#94A3B8>Xem các giao dịch nạp tiền của bạn", player),
                165,
                (view, p) -> HistoryDialog.openAsync(p, 0)
        ));

        // Interactive Help & Gift guide shortcut
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#CBD5E1>📖 Hướng Dẫn & Tặng Quà", player),
                MessageUtil.getComponentParsed("<#94A3B8>Xem toàn bộ lệnh nạp & cách tặng quà bạn bè (/bank help)", player),
                165,
                (view, p) -> org.simpmc.simppay.util.HelpFormatter.sendPlayerHelp(p, "bank")
        ));

        // Cancel active banking session button (only when player currently has one)
        if (plugin != null && plugin.getPaymentService() != null
                && plugin.getPaymentService().getPlayerBankingSessionPayment().containsKey(player.getUniqueId())) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#F87171><bold>✖ Hủy Phiên Đang Chờ", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Hủy mã VietQR hiện tại để tạo phiên mới", player),
                    165,
                    (view, p) -> CancelCommand.execute(p)
            ));
        }

        DialogButtonSpec exitButton = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120);

        return PaperDialogSupport.showMultiAction(player, title, body, buttons, exitButton, 2);
    }

    public static boolean openGiftConfirmDialog(
            Player sender,
            java.util.UUID recipientUuid,
            String recipientName,
            long amountVnd,
            String bundleId,
            String summaryLabel
    ) {
        if (sender == null || recipientUuid == null || !org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(sender)) {
            return false;
        }
        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Xác Nhận Tặng Quà", sender);
        List<Component> body = List.of(
                MessageUtil.getComponentParsed("<#94A3B8>▸ Người nhận: <#FBBF24><bold>" + MessageUtil.escapeUserInput(recipientName) + "</bold> <#64748B>(" + recipientUuid + ")", sender),
                MessageUtil.getComponentParsed("<#94A3B8>▸ Quà nạp tặng: <#34D399><bold>" + summaryLabel, sender),
                MessageUtil.getComponentParsed("<#FBBF24>⚠ Kiểm tra kỹ đúng chính tả & hoa/thường tên người nhận trước khi quét VietQR!", sender)
        );
        DialogButtonSpec confirmBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#34D399><bold>✔ Xác Nhận Tạo VietQR", sender),
                MessageUtil.getComponentParsed("<#94A3B8>Tạo mã VietQR để nạp tặng cho " + MessageUtil.escapeUserInput(recipientName), sender),
                175,
                (view, p) -> BankingCommand.executeConfirmedGift(p, recipientUuid, recipientName, amountVnd, bundleId)
        );
        DialogButtonSpec cancelBtn = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<#F87171>✖ Hủy bỏ", sender), 120);
        return PaperDialogSupport.showConfirmationWithInputs(sender, title, body, List.of(), confirmBtn, cancelBtn);
    }

    public static boolean openCustomAmountDialog(Player player) {
        if (player == null) {
            return false;
        }
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Nhập Số Tiền", player);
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
