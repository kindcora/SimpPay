package org.simpmc.simppay.forms;

import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.util.FloodgateUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Bedrock / Floodgate Cumulus UI forms for VietQR bank deposits (/bank).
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

        SimpleForm.Builder builder = SimpleForm.builder()
                .title("SimpPay - Nạp VietQR")
                .content("§7Cổng: §b" + provider + " §7| Tỷ lệ: §a1.000đ = " + rateStr + " xu\n§7Tối thiểu: §f"
                        + String.format("%,dđ", minBanking) + "\n§7Chọn mệnh giá muốn nạp:");

        List<Runnable> actions = new ArrayList<>();
        for (long amt : amounts) {
            long coins = coinsConfig != null ? coinsConfig.calculateBankCoins(amt) : amt / 1000L;
            builder.button("§a§l" + String.format("%,dđ", amt) + "\n§e+" + String.format("%,d xu", coins));
            actions.add(() -> BankingCommand.initiateDeposit(player, amt));
        }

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
}
