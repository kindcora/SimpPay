package org.simpmc.simppay.forms;

import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.handler.banking.data.BankingData;
import org.simpmc.simppay.service.HappyHourService;
import org.simpmc.simppay.util.FloodgateUtil;
import org.simpmc.simppay.util.qrcode.vietqr.VietQr;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bedrock / Floodgate Cumulus UI forms for VietQR bank deposits, Bundles, Coupon/Creator codes,
 * mobile copyable transfer details, pending reward claim, and gift confirmation.
 */
public final class BankForm {
    private static final List<Long> FALLBACK_AMOUNTS = List.of(10_000L, 20_000L, 50_000L, 100_000L, 200_000L, 500_000L);

    private BankForm() {
    }

    public static SimpleForm getBankForm(Player player) {
        SPPlugin plugin = SPPlugin.getInstance();
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
        String provider = bankingConfig != null && bankingConfig.bankApi != null ? bankingConfig.bankApi.name() : "PAYOS";
        double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
        String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();

        List<Long> amounts = (bankingConfig != null && bankingConfig.suggestedAmounts != null && !bankingConfig.suggestedAmounts.isEmpty())
                ? bankingConfig.suggestedAmounts.stream().filter(a -> a != null && a >= 1000L).toList()
                : FALLBACK_AMOUNTS;

        boolean hasActiveSession = plugin != null && plugin.getPaymentService() != null
                && plugin.getPaymentService().getPlayerBankingSessionPayment().containsKey(player.getUniqueId());
        BankingData activeBankingData = (plugin != null && plugin.getPaymentService() != null)
                ? plugin.getPaymentService().getPlayerActiveBankingData().get(player.getUniqueId())
                : null;

        long pendingCount = 0L;
        if (plugin != null && plugin.getCacheDataService() != null) {
            AtomicLong cachedPending = plugin.getCacheDataService().getPlayerPendingRewards().get(player.getUniqueId());
            if (cachedPending != null) {
                pendingCount = cachedPending.get();
            }
        }

        StringBuilder content = new StringBuilder();
        content.append("§8━━━━━━━━━━ §6§l✦ SIMPPAY VIETQR ✦ §8━━━━━━━━━━\n");
        content.append("§7▸ Cổng: §b§l").append(provider).append(" §8| §7Tỷ lệ: §a§l1.000đ = ").append(rateStr).append(" xu\n");
        Optional<HappyHourService.ActiveHappyHour> hh = (plugin != null && plugin.getHappyHourService() != null)
                ? plugin.getHappyHourService().getCurrentActive()
                : Optional.empty();
        if (hh.isPresent()) {
            content.append("§6§l★ GIỜ VÀNG ").append(hh.get().name()).append(" (+").append(hh.get().formattedPercent())
                    .append("% xu) §7— Còn §e").append(hh.get().formattedRemaining()).append("\n");
        }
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
        if (streak > 0) {
            content.append("§6▸ Chuỗi nạp: §e§l").append(streak).append(" ngày\n");
        }
        if (plugin != null && plugin.getVipTierService() != null && plugin.getVipTierService().isEnabled()) {
            long totalSpent = 0L;
            if (plugin.getCacheDataService() != null) {
                AtomicLong cachedTot = plugin.getCacheDataService().getPlayerTotalValue().get(player.getUniqueId());
                if (cachedTot != null) {
                    totalSpent = cachedTot.get();
                }
            }
            var vip = plugin.getVipTierService().resolveStatus(totalSpent);
            String tierPlain = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().stripTags(vip.currentTierDisplayName());
            if (vip.isMaxTier()) {
                content.append("§6▸ Hạng VIP: §e§l").append(tierPlain).append(" §a(+").append(vip.formattedBonusPercent()).append("% xu)\n");
            } else if (vip.nextTier() != null) {
                String nextPlain = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().stripTags(vip.nextTier().getDisplayName());
                content.append("§6▸ Hạng VIP: §e§l").append(tierPlain).append(" §7(thiếu §e")
                        .append(String.format("%,dđ", vip.remainingToNextVnd())).append(" §7→ ").append(nextPlain).append(")\n");
            }
        }
        if (activeCode != null && !activeCode.isBlank()) {
            content.append("§d▸ Mã đang dùng: §e§l").append(activeCode).append("\n");
        }
        content.append("§7▸ Tối thiểu: §f").append(String.format("%,dđ", minBanking))
                .append("\n§8━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━\n§7Chọn mệnh giá hoặc gói nạp bên dưới:");

        SimpleForm.Builder builder = SimpleForm.builder()
                .title("§6§l✦ SimpPay §8┃ §fNạp VietQR")
                .content(content.toString());

        List<Runnable> actions = new ArrayList<>();

        if (pendingCount > 0 && plugin != null && plugin.getPendingRewardService() != null) {
            builder.button("§6§l🎁 Nhận " + pendingCount + " quà đang chờ\n§7Nhận ngay vật phẩm nạp tiền (/bank claim)");
            actions.add(() -> plugin.getPendingRewardService().tryDeliverForPlayer(player, true));
        }

        if (hasActiveSession && activeBankingData != null) {
            builder.button("§b§l📋 Xem thông tin chuyển khoản\n§7Chạm để sao chép STK, số tiền & nội dung");
            actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getTransferInfoForm(player, activeBankingData)));
        }

        for (long amt : amounts) {
            long coins = coinsConfig != null ? coinsConfig.calculateBankCoins(amt) : amt / 1000L;
            builder.button("§a§l✦ " + String.format("%,dđ", amt) + "\n§e+" + String.format("%,d xu", coins));
            actions.add(() -> BankingCommand.initiateDeposit(player, amt));
        }

        if (plugin != null && plugin.getBundleService() != null && plugin.getBundleService().isEnabled()) {
            builder.button("§6§l🎁 Gói Nạp Đặc Biệt\n§7Mua gói Tân Thủ, VIP, Combo Key");
            actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getBundlesForm(player)));
        }

        if (plugin != null && plugin.getMonthlyPassService() != null && plugin.getMonthlyPassService().isEnabled()) {
            var passSt = plugin.getMonthlyPassService().getCachedStatus(player.getUniqueId(), System.currentTimeMillis());
            String pLabel = passSt.active()
                    ? (passSt.canClaimToday() ? "§a§l🌟 Thẻ Tháng [Nhận Quà!]\n§7Chạm để nhận quà hôm nay" : "§d§l🌟 Thẻ Tháng (" + passSt.daysRemaining() + " ngày)\n§7Xem chi tiết & gia hạn")
                    : "§d§l🌟 Thẻ Tháng 30 Ngày\n§7Mua 1 lần nhận quà mỗi ngày";
            builder.button(pLabel);
            actions.add(() -> BankingCommand.openMonthlyPassGui(player, null));
        }

        if (plugin != null && plugin.getLeaderboardService() != null) {
            builder.button("§6§l🏆 Bảng Xếp Hạng Top\n§7Xem Top nạp Tháng/Tuần/Ngày/Tổng");
            actions.add(() -> BankingCommand.openLeaderboardGui(player, org.simpmc.simppay.service.LeaderboardService.Period.MONTHLY, null));
        }

        builder.button("§d§l🏷 Mã Khuyến Mãi / Creator\n§7" + (activeCode != null ? "Đang dùng: " + activeCode : "Nhập mã để nhận thêm xu bonus"));
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getCouponForm(player, activeCode)));

        builder.button("§e§l✎ Nhập Số Tiền Khác\n§7Tự nhập số tiền VND tùy ý");
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getCustomAmountForm(player, minBanking)));

        if (hasActiveSession) {
            builder.button("§c§l✖ Hủy Phiên Nạp Đang Chờ\n§7Hủy mã VietQR hiện tại");
            actions.add(() -> CancelCommand.execute(player));
        }

        builder.button("§b§l📜 Xem Lịch Sử Nạp\n§7Tra cứu các giao dịch của bạn");
        actions.add(() -> {
            if (plugin != null) {
                plugin.getFoliaLib().getScheduler().runAsync(task -> {
                    SimpleForm historyForm = ViewHistoryForm.getHistoryForm(player);
                    FloodgateUtil.sendForm(player.getUniqueId(), historyForm);
                });
            }
        });

        builder.button("§7📖 Hướng Dẫn & Tặng Quà\n§8Xem đầy đủ lệnh nạp & /bank gift");
        actions.add(() -> org.simpmc.simppay.util.HelpFormatter.sendPlayerHelp(player, "bank"));

        builder.validResultHandler((form, response) -> {
            int idx = response.clickedButtonId();
            if (idx >= 0 && idx < actions.size()) {
                actions.get(idx).run();
            }
        });

        return builder.build();
    }

    public static SimpleForm getTopForm(Player player, org.simpmc.simppay.service.LeaderboardService.LeaderboardSnapshot snap) {
        StringBuilder sb = new StringBuilder();
        sb.append("§8━━━━━━━━ §6§l🏆 TOP ").append(snap.period().getDisplayName().toUpperCase()).append(" §8━━━━━━━━\n");
        var entries = snap.entries();
        if (entries.isEmpty()) {
            sb.append("§7Chưa có giao dịch nạp nào trong chu kỳ này!\n");
        } else {
            int limit = Math.min(10, entries.size());
            for (int i = 0; i < limit; i++) {
                var e = entries.get(i);
                String prefix = switch (e.rank()) {
                    case 1 -> "§6§l👑 #1";
                    case 2 -> "§b§l🥈 #2";
                    case 3 -> "§a§l🥉 #3";
                    default -> "§7#" + e.rank();
                };
                sb.append(prefix).append(" §f").append(e.playerName()).append(" §8— §a§l")
                        .append(String.format("%,dđ", e.totalVnd())).append("\n");
            }
        }
        var myRank = snap.findPlayerRank(player.getUniqueId(), 0L);
        sb.append("§8━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━\n");
        if (myRank.rank() == 1) {
            sb.append("§6§l👑 Bạn đang giữ TOP #1!");
        } else if (myRank.targetAbove() != null) {
            sb.append("§e⚡ Cần nạp thêm §6§l").append(String.format("%,dđ", myRank.gapToAboveVnd()))
                    .append(" §eđể vượt §f").append(myRank.targetAbove().playerName())
                    .append(" §7(#").append(myRank.targetAbove().rank()).append(")");
        }

        SimpleForm.Builder builder = SimpleForm.builder()
                .title("§6§l🏆 Top Nạp §8┃ §f" + snap.period().getDisplayName())
                .content(sb.toString());
        List<Runnable> actions = new ArrayList<>();
        for (var p : org.simpmc.simppay.service.LeaderboardService.Period.values()) {
            builder.button((p == snap.period() ? "§a§l✔ " : "§7") + "Top " + p.getDisplayName());
            actions.add(() -> BankingCommand.openLeaderboardGui(player, p, null));
        }
        builder.button("§6§l⚡ Nạp Ngay Để Leo Top");
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getBankForm(player)));
        builder.validResultHandler((f, r) -> {
            int idx = r.clickedButtonId();
            if (idx >= 0 && idx < actions.size()) {
                actions.get(idx).run();
            }
        });
        return builder.build();
    }

    public static SimpleForm getMonthlyPassForm(Player player, org.simpmc.simppay.service.MonthlyPassService.PassStatus status) {
        SPPlugin plugin = SPPlugin.getInstance();
        var svc = plugin != null ? plugin.getMonthlyPassService() : null;
        var cfg = svc != null && svc.getConfig() != null ? svc.getConfig() : new org.simpmc.simppay.config.types.MonthlyPassConfig();
        var s = status != null ? status : org.simpmc.simppay.service.MonthlyPassService.PassStatus.INACTIVE;
        long totalValue = Math.max(0L, cfg.instantCoins) + (Math.max(0L, cfg.dailyCoins) * Math.max(1L, cfg.durationDays));

        StringBuilder sb = new StringBuilder();
        sb.append("§6§l✦ THẺ THÁNG VIP ").append(cfg.durationDays).append(" NGÀY\n");
        sb.append("§7▸ Trạng thái: ").append(s.active() ? ("§a§lĐANG BẬT §7(còn §b" + s.daysRemaining() + " ngày§7)") : "§cChưa kích hoạt").append("\n");
        sb.append("§7▸ Giá: §a§l").append(String.format("%,dđ", cfg.priceVnd)).append("\n");
        sb.append("§7▸ Nhận ngay: §e+").append(String.format("%,d xu", cfg.instantCoins)).append("\n");
        sb.append("§7▸ Mỗi ngày: §e+").append(String.format("%,d xu", cfg.dailyCoins)).append("\n");
        sb.append("§d§l✦ Tổng giá trị: ").append(String.format("%,d xu", totalValue));

        SimpleForm.Builder builder = SimpleForm.builder()
                .title("§6§l🌟 Thẻ Tháng VIP")
                .content(sb.toString());
        List<Runnable> actions = new ArrayList<>();
        if (s.active() && s.canClaimToday() && svc != null) {
            builder.button("§a§l🎁 Nhận Quà Hôm Nay\n§e+" + String.format("%,d xu", cfg.dailyCoins));
            actions.add(() -> svc.handlePlayerClaimCommand(player));
        }
        builder.button((s.active() ? "§e§l✦ Gia Hạn Thêm " + cfg.durationDays + " Ngày" : "§a§l✦ Mua Thẻ Tháng")
                + "\n§7Thanh toán " + String.format("%,dđ", cfg.priceVnd) + " qua VietQR");
        actions.add(() -> BankingCommand.initiateMonthlyPassPurchase(player));
        builder.button("§7← Quay Lại Nạp VietQR");
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getBankForm(player)));
        builder.validResultHandler((f, r) -> {
            int idx = r.clickedButtonId();
            if (idx >= 0 && idx < actions.size()) {
                actions.get(idx).run();
            }
        });
        return builder.build();
    }

    /**
     * Mobile-friendly copyable transfer form for Bedrock (Geyser + Floodgate) players.
     * Pre-fills account number, exact VND amount, transfer description, and QR link inside editable
     * text boxes so phone players can tap & copy directly into their banking app.
     */
    public static CustomForm getTransferInfoForm(Player player, BankingData data) {
        String bankDisplay = VietQr.resolveBankDisplayName(data != null ? data.getBin() : null);
        String account = data != null && data.getAccountNumber() != null ? data.getAccountNumber() : "";
        long amountLong = data != null ? Math.round(data.getAmount()) : 0L;
        String desc = data != null && data.getDesc() != null ? data.getDesc() : "";
        String url = data != null && data.getUrl() != null ? data.getUrl() : "";

        CustomForm.Builder builder = CustomForm.builder()
                .title("SimpPay - Thông Tin Chuyển Khoản");

        int idx = 0;
        builder.label("§a§lĐã tạo đơn nạp VietQR thành công!\n"
                + "§7Chạm vào từng ô bên dưới để §eSao chép §7dán sang App ngân hàng (hoặc quét bản đồ QR trên tay).\n"
                + "§cLưu ý: Nhập ĐÚNG 100% số tiền và nội dung chuyển khoản!");
        idx++;

        builder.input("§bNgân hàng", bankDisplay, bankDisplay);
        idx++;

        builder.input("§aSố tài khoản (STK)", account, account);
        idx++;

        builder.input("§eSố tiền chính xác (VND)", String.valueOf(amountLong), String.valueOf(amountLong));
        idx++;

        builder.input("§dNội dung chuyển khoản (BẮT BUỘC ĐÚNG)", desc, desc);
        idx++;

        if (!url.isBlank()) {
            builder.input("§7Link ảnh QR / Thanh toán", url, url);
            idx++;
        }

        final int cancelToggleIdx = idx;
        builder.toggle("§cHủy phiên nạp này? (Bật rồi bấm Gửi để hủy)", false);

        builder.validResultHandler((form, res) -> {
            try {
                if (res.asToggle(cancelToggleIdx)) {
                    CancelCommand.execute(player);
                }
            } catch (Throwable ignored) {
            }
        });

        return builder.build();
    }

    /**
     * Anti-typo confirmation ModalForm for {@code /bank gift} on Bedrock clients.
     */
    public static ModalForm getGiftConfirmForm(
            Player sender,
            UUID recipientUuid,
            String recipientName,
            long amountVnd,
            String bundleId,
            String summaryLabel
    ) {
        String content = "§7Bạn sắp tạo mã VietQR để §6TẶNG QUÀ NẠP TIỀN§7:\n\n"
                + "§7Người nhận: §e§l" + recipientName + "\n"
                + "§8UUID: " + recipientUuid + "\n"
                + "§7Nội dung tặng: §a§l" + summaryLabel + "\n\n"
                + "§cLưu ý: Hãy kiểm tra kỹ ĐÚNG tên người nhận (phân biệt hoa/thường trên server crack)!";
        return ModalForm.builder()
                .title("SimpPay - Xác Nhận Tặng Quà")
                .content(content)
                .button1("§a§l✔ Xác nhận tạo mã VietQR")
                .button2("§c✖ Hủy bỏ")
                .validResultHandler((form, res) -> {
                    if (res.clickedFirst()) {
                        BankingCommand.executeConfirmedGift(sender, recipientUuid, recipientName, amountVnd, bundleId);
                    }
                })
                .build();
    }

    public static SimpleForm getBundlesForm(Player player) {
        SPPlugin plugin = SPPlugin.getInstance();
        SimpleForm.Builder builder = SimpleForm.builder()
                .title("SimpPay - Gói Nạp Đặc Biệt")
                .content("§7Chọn gói nạp muốn mua bằng VietQR:");

        List<Runnable> actions = new ArrayList<>();
        if (plugin != null && plugin.getBundleService() != null) {
            for (Map.Entry<String, BundlesConfig.BundleEntry> entry : plugin.getBundleService().getEnabledBundles().entrySet()) {
                String bundleId = entry.getKey();
                BundlesConfig.BundleEntry b = entry.getValue();
                String cleanName = b.getDisplayName() != null ? b.getDisplayName().replaceAll("<[^>]+>", "") : bundleId;
                builder.button("§6§l" + cleanName + "\n§a" + String.format("%,dđ", b.getPriceVnd()));
                actions.add(() -> BankingCommand.initiateBundlePurchase(player, bundleId));
            }
        }
        builder.button("§7← Quay lại");
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getBankForm(player)));

        builder.validResultHandler((form, response) -> {
            int idx = response.clickedButtonId();
            if (idx >= 0 && idx < actions.size()) {
                actions.get(idx).run();
            }
        });
        return builder.build();
    }

    private static CustomForm getCustomAmountForm(Player player, long minBanking) {
        return CustomForm.builder()
                .title("SimpPay - Nhập Số Tiền")
                .label("§7Nhập số tiền muốn nạp (VND, chia hết cho 1000, tối thiểu " + String.format("%,dđ", minBanking) + ")")
                .input("Số tiền (VND)", "VD: 50000", String.valueOf(minBanking))
                .validResultHandler((form, res) -> {
                    String raw = res.asInput();
                    String cleaned = raw != null ? raw.replaceAll("[,._\\s]", "") : "";
                    BankingCommand.initiateDepositFromInput(player, cleaned);
                })
                .build();
    }

    private static CustomForm getCouponForm(Player player, String currentCode) {
        return CustomForm.builder()
                .title("SimpPay - Mã Khuyến Mãi")
                .label("§7Nhập mã khuyến mãi hoặc mã Creator (nhập 'clear' để gỡ mã):")
                .input("Mã khuyến mãi / Creator", "VD: WELCOME10", currentCode != null ? currentCode : "")
                .validResultHandler((form, res) -> {
                    String raw = res.asInput();
                    BankingCommand.applyCouponCode(player, raw != null ? raw.trim() : "");
                })
                .build();
    }
}
