package org.simpmc.simppay.commands.root;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.LongArgument;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;
import org.simpmc.simppay.util.qrcode.MapQR;

import java.util.UUID;

@SuppressWarnings("unboxing") // ignore unboxing create NPE
public class BankingCommand {
    public BankingCommand() {
        new CommandAPICommand("banking")
                .withPermission("simppay.banking")
                .withAliases("bank")
                .withSubcommands(
                        CancelCommand.commandCreate()
                )
                .withArguments(
                        new LongArgument("amount")
                )
                .executesPlayer((player, args) -> {
                    // start a new banking session
                    MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
                    BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
                    SPPlugin plugin = SPPlugin.getInstance();
                    Long amountObj = (Long) args.get("amount");
                    if (amountObj == null) {
                        MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(bankingConfig.minBanking)));
                        playSound(player, messageConfig, PaymentStatus.FAILED);
                        return;
                    }
                    long amount = amountObj;
                    // check valid amount range (Napas247 single-transfer ceiling 500M VND, safe from int overflow)
                    long minBanking = Math.max(1000L, bankingConfig.minBanking);
                    if (amount < minBanking || amount > 500_000_000L) {
                        MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
                        playSound(player, messageConfig, PaymentStatus.FAILED);
                        return;
                    }
                    // amount must be divisible by 1000
                    if (amount % 1000 != 0) {
                        MessageUtil.sendMessage(player, messageConfig.mustDivisibleBy1000);
                        playSound(player, messageConfig, PaymentStatus.FAILED);
                        return;
                    }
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
                        return;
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

                })
                .register();
    }

    private static void playSound(org.bukkit.entity.Player player, MessageConfig config, PaymentStatus status) {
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
