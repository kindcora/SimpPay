package org.simpmc.simppay.listener.internal.player;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.event.PaymentBankPromptEvent;
import org.simpmc.simppay.handler.banking.data.BankingData;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.qrcode.MapQR;
import org.simpmc.simppay.util.qrcode.vietqr.VietQr;

import java.util.UUID;

public class BankPromptListener implements Listener {

    public BankPromptListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void paymentPrompt(PaymentBankPromptEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig config = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingData bankingData = event.getBankingData();
        if (bankingData == null) {
            return;
        }
        UUID targetUuid = event.getPlayerUUID();
        if (plugin != null && plugin.getPaymentService() != null && targetUuid != null) {
            plugin.getPaymentService().getPlayerActiveBankingData().put(targetUuid, bankingData);
        }

        if (config != null && bankingData.getUrl() != null && !bankingData.getUrl().isEmpty()) {
            MessageUtil.sendMessage(targetUuid, config.promptPaymentLink.replace("<link>", bankingData.getUrl()));
        }
        if (config != null && config.bankTransferInfo != null && !config.bankTransferInfo.isBlank()
                && bankingData.getAccountNumber() != null && !bankingData.getAccountNumber().isBlank()
                && bankingData.getDesc() != null && !bankingData.getDesc().isBlank()) {
            String formattedAmount = String.format("%,.0f", bankingData.getAmount());
            String info = config.bankTransferInfo
                    .replace("<account>", bankingData.getAccountNumber())
                    .replace("<amount>", formattedAmount)
                    .replace("<desc>", bankingData.getDesc());
            MessageUtil.sendMessage(targetUuid, info);
        }

        // Sending packet map to player
        Player player = Bukkit.getPlayer(targetUuid);
        if (player == null) {
            return;
        }
        String qrCode;
        if (bankingData.getQrString() != null && !bankingData.getQrString().isEmpty()) {
            qrCode = bankingData.getQrString();
        } else {
            qrCode = VietQr.getVietQr(
                    bankingData.bin,
                    bankingData.accountNumber,
                    String.valueOf((long) bankingData.amount),
                    bankingData.desc
            );
        }
        if (qrCode != null && !qrCode.isEmpty()) {
            MessageUtil.debug("BankPrompt: " + qrCode);
            byte[] mapBytes = MapQR.encodeTextToMapBytes(qrCode);
            if (mapBytes != null) {
                if (plugin != null && plugin.getPaymentService() != null) {
                    plugin.getPaymentService().getPlayerBankQRCode().put(targetUuid, mapBytes);
                }
                MapQR.sendPacketQRMap(mapBytes, player);
            }
        } else {
            MessageUtil.debug("BankPrompt: QR code string is empty");
        }

        // Bedrock / Mobile (Geyser + Floodgate) UX: open a copyable CustomForm with STK, amount, description & QR link
        // so phone players (who cannot click chat links or scan their own screen) can copy & paste into banking apps!
        if (plugin != null && plugin.isFloodgateEnabled()) {
            openBedrockTransferFormIfApplicable(plugin, player, bankingData);
        }
    }

    public static void openBedrockTransferFormIfApplicable(SPPlugin plugin, Player player, BankingData bankingData) {
        if (plugin == null || player == null || bankingData == null || !plugin.isFloodgateEnabled()) {
            return;
        }
        try {
            Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
            boolean isBedrock = Boolean.TRUE.equals(
                    floodgateUtilClass.getMethod("isFloodgatePlayer", UUID.class).invoke(null, player.getUniqueId()));
            if (!isBedrock) {
                return;
            }
            plugin.getFoliaLib().getScheduler().runAtEntityLater(player, task -> {
                if (!player.isOnline()) {
                    return;
                }
                try {
                    Class<?> bankFormClass = Class.forName("org.simpmc.simppay.forms.BankForm");
                    Object form = bankFormClass.getMethod("getTransferInfoForm", Player.class, BankingData.class)
                            .invoke(null, player, bankingData);
                    floodgateUtilClass.getMethod("sendForm", UUID.class, Object.class)
                            .invoke(null, player.getUniqueId(), form);
                } catch (Throwable t) {
                    MessageUtil.debug("Failed to open Bedrock transfer info form: " + t.getMessage());
                }
            }, 5L);
        } catch (Throwable ignored) {
        }
    }
}
