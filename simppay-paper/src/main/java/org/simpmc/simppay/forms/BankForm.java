package org.simpmc.simppay.forms;

import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.service.HappyHourService;
import org.simpmc.simppay.util.FloodgateUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bedrock / Floodgate Cumulus UI forms for VietQR bank deposits, Bundles, and Coupon/Creator codes.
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

        StringBuilder content = new StringBuilder();
        content.append("§7Cổng: §b").append(provider).append(" §7| Tỷ lệ: §a1.000đ = ").append(rateStr).append(" xu\n");
        Optional<HappyHourService.ActiveHappyHour> hh = (plugin != null && plugin.getHappyHourService() != null)
                ? plugin.getHappyHourService().getCurrentActive()
                : Optional.empty();
        if (hh.isPresent()) {
            content.append("§6§l★ GIỜ VÀNG ").append(hh.get().name()).append(" (+").append(hh.get().formattedPercent())
                    .append("% xu) §7- Còn §e").append(hh.get().formattedRemaining()).append("\n");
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
            content.append("§6Chuỗi nạp: §e").append(streak).append(" ngày\n");
        }
        if (activeCode != null && !activeCode.isBlank()) {
            content.append("§dMã đang áp dụng: §e").append(activeCode).append("\n");
        }
        content.append("§7Tối thiểu: §f").append(String.format("%,dđ", minBanking)).append("\n§7Chọn mệnh giá muốn nạp:");

        SimpleForm.Builder builder = SimpleForm.builder()
                .title("SimpPay - Nạp VietQR")
                .content(content.toString());

        List<Runnable> actions = new ArrayList<>();
        for (long amt : amounts) {
            long coins = coinsConfig != null ? coinsConfig.calculateBankCoins(amt) : amt / 1000L;
            builder.button("§a§l" + String.format("%,dđ", amt) + "\n§e+" + String.format("%,d xu", coins));
            actions.add(() -> BankingCommand.initiateDeposit(player, amt));
        }

        if (plugin != null && plugin.getBundleService() != null && plugin.getBundleService().isEnabled()) {
            builder.button("§6§lGói Nạp Đặc Biệt\n§7Mua gói Tân Thủ, VIP, Combo Key");
            actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getBundlesForm(player)));
        }

        builder.button("§d§lNhập mã khuyến mãi / Creator\n§7" + (activeCode != null ? "Đang dùng: " + activeCode : "Nhận thêm xu bonus"));
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getCouponForm(player, activeCode)));

        builder.button("§e§lNhập số tiền khác\n§7Tự nhập số tiền tùy ý");
        actions.add(() -> FloodgateUtil.sendForm(player.getUniqueId(), getCustomAmountForm(player, minBanking)));

        if (hasActiveSession) {
            builder.button("§c§lHủy phiên nạp đang chờ\n§7Hủy mã VietQR hiện tại");
            actions.add(() -> CancelCommand.execute(player));
        }

        builder.button("§bXem lịch sử nạp");
        actions.add(() -> {
            if (plugin != null) {
                plugin.getFoliaLib().getScheduler().runAsync(task -> {
                    SimpleForm historyForm = ViewHistoryForm.getHistoryForm(player);
                    FloodgateUtil.sendForm(player.getUniqueId(), historyForm);
                });
            }
        });

        builder.validResultHandler((form, response) -> {
            int idx = response.clickedButtonId();
            if (idx >= 0 && idx < actions.size()) {
                actions.get(idx).run();
            }
        });

        return builder.build();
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
