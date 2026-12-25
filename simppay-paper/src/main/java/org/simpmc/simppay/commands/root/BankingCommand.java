package org.simpmc.simppay.commands.root;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;
import org.simpmc.simppay.util.qrcode.MapQR;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class BankingCommand implements CommandExecutor, TabCompleter {
    private static final List<Long> DEFAULT_SUGGESTED_AMOUNTS = List.of(10000L, 20000L, 50000L, 100000L, 200000L, 500000L);

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
            return true;
        }
        if (!player.hasPermission("simppay.banking")) {
            MessageUtil.sendMessage(player, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return true;
        }

        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = Math.max(1000L, bankingConfig.minBanking);
        long configuredMax = bankingConfig.maxBanking > 0L ? bankingConfig.maxBanking : 500_000_000L;
        long maxBanking = Math.max(minBanking, Math.min(500_000_000L, configuredMax));

        if (args.length == 0) {
            CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
            double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
            String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
            String template = messageConfig != null && messageConfig.bankUsageInfo != null && !messageConfig.bankUsageInfo.isBlank()
                    ? messageConfig.bankUsageInfo
                    : "<color:#E7EE88>Cách nạp VietQR: <white>/<label> <số tiền|cancel> <gray>(Tối thiểu <white><min>đ<gray>, tỷ lệ: <green>1.000đ = <rate> xu<gray>)";
            String usage = template
                    .replace("<label>", label)
                    .replace("<min>", String.format("%,d", minBanking))
                    .replace("<rate>", rateStr);
            MessageUtil.sendMessage(player, usage);
            return true;
        }

        if ("cancel".equalsIgnoreCase(args[0])) {
            CancelCommand.execute(player);
            return true;
        }

        long amount;
        try {
            amount = Long.parseLong(args[0]);
        } catch (NumberFormatException e) {
            MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return true;
        }

        // check valid amount range (Napas247 single-transfer ceiling 500M VND, safe from int overflow)
        if (amount < minBanking || amount > maxBanking) {
            MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return true;
        }
        // amount must be divisible by 1000
        if (amount % 1000 != 0) {
            MessageUtil.sendMessage(player, messageConfig.mustDivisibleBy1000);
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return true;
        }

        SPPlugin plugin = SPPlugin.getInstance();
        UUID playerUUID = player.getUniqueId();
        UUID paymentUUID = UUID.randomUUID(); // payment uuid is randomized
        UUID existingSession = plugin.getPaymentService().getPlayerBankingSessionPayment().putIfAbsent(playerUUID, paymentUUID);
        if (existingSession != null) {
            // resend qr map if player is in banking session
            MessageUtil.sendMessage(player, messageConfig.existBankingSession);
            byte[] qrMap = plugin.getPaymentService().getPlayerBankQRCode().get(playerUUID);
            if (qrMap != null) {
                MapQR.sendPacketQRMap(qrMap, player);
            }
            return true;
        }

        PaymentDetail detail = BankingDetail.builder()
                .amount(amount)
                .build();

        Payment payment = new Payment(paymentUUID, playerUUID, detail);

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            PaymentStatus status = plugin.getPaymentService().sendBank(payment);
            if (status == PaymentStatus.CANCELLED) {
                plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
                plugin.getPaymentService().getPlayerBankQRCode().remove(playerUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.cancelBanking);
                return;
            }
            if (status == PaymentStatus.EXIST) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
                playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (status != PaymentStatus.PENDING) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
                playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
            }
        });
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        BankingConfig bankingConfig = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(BankingConfig.class)
                : null;
        return suggest(args, bankingConfig != null ? bankingConfig.suggestedAmounts : null);
    }

    public static List<String> suggest(String[] args) {
        return suggest(args, DEFAULT_SUGGESTED_AMOUNTS);
    }

    public static List<String> suggest(String[] args, List<Long> suggestedAmounts) {
        if (args.length == 1) {
            String lower = args[0] == null ? "" : args[0].toLowerCase(Locale.ROOT);
            List<Long> amounts = (suggestedAmounts != null && !suggestedAmounts.isEmpty())
                    ? suggestedAmounts
                    : DEFAULT_SUGGESTED_AMOUNTS;
            List<String> candidates = new ArrayList<>(amounts.size() + 1);
            candidates.add("cancel");
            for (Long amt : amounts) {
                if (amt != null && amt >= 1000L) {
                    candidates.add(String.valueOf(amt));
                }
            }
            return candidates.stream()
                    .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lower))
                    .toList();
        }
        return Collections.emptyList();
    }

    private static void playSound(Player player, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null) {
            SoundUtil.sendSound(player, sound.toSound());
        }
    }

    private static void playSound(UUID playerUUID, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null) {
            SoundUtil.sendSound(playerUUID, sound.toSound());
        }
    }
}
