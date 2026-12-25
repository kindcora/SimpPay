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

public class BankPromptListener implements Listener {

    public BankPromptListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void paymentPrompt(PaymentBankPromptEvent event) {

        MessageConfig config = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingData bankingData = event.getBankingData();
        if (bankingData == null) {
            return;
        }
        if (config != null && bankingData.getUrl() != null && !bankingData.getUrl().isEmpty()) {
            MessageUtil.sendMessage(event.getPlayerUUID(), config.promptPaymentLink.replace("<link>", bankingData.getUrl()));
        }
        if (config != null && config.bankTransferInfo != null && !config.bankTransferInfo.isBlank()
                && bankingData.getAccountNumber() != null && !bankingData.getAccountNumber().isBlank()
                && bankingData.getDesc() != null && !bankingData.getDesc().isBlank()) {
            String formattedAmount = String.format("%,.0f", bankingData.getAmount());
            String info = config.bankTransferInfo
                    .replace("<account>", bankingData.getAccountNumber())
                    .replace("<amount>", formattedAmount)
                    .replace("<desc>", bankingData.getDesc());
            MessageUtil.sendMessage(event.getPlayerUUID(), info);
        }

        // Sending packet map to player
        Player player = Bukkit.getPlayer(event.getPlayerUUID());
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
        if (qrCode == null || qrCode.isEmpty()) {
            MessageUtil.debug("BankPrompt: QR code string is empty");
            return;
        }
        MessageUtil.debug("BankPrompt: " + qrCode);

        byte[] mapBytes = MapQR.encodeTextToMapBytes(qrCode);
        if (mapBytes == null) {
            return;
        }

        SPPlugin.getInstance().getPaymentService().getPlayerBankQRCode().put(event.getPlayerUUID(), mapBytes);
        // PacketEvents
        // Forge a fake mapData
        MapQR.sendPacketQRMap(mapBytes, player);
    }
}
