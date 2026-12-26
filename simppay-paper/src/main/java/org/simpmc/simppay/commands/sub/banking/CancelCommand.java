package org.simpmc.simppay.commands.sub.banking;

import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.service.PaymentService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.UUID;

public class CancelCommand {

    public static void execute(Player player) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        UUID playerUUID = player.getUniqueId();

        if (!plugin.getPaymentService().getPlayerBankingSessionPayment().containsKey(playerUUID)) {
            MessageUtil.sendMessage(player, messageConfig.noExistBankingSession);
            return;
        }
        long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(playerUUID, "bank:cancel", 3_000L);
        if (waitMs > 0L) {
            long sec = Math.max(1L, (waitMs + 999L) / 1000L);
            MessageUtil.sendMessage(player, "<yellow>Vui lòng đợi <white>" + sec + " giây <yellow>trước khi thử hủy lại!");
            return;
        }

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            PaymentService.CancelResult result = plugin.getPaymentService().cancelPlayerQRSession(playerUUID);
            switch (result) {
                case CANCELLED -> {
                    MessageUtil.sendMessage(playerUUID, messageConfig.cancelBanking);
                    if (player.isOnline()) {
                        plugin.getFoliaLib().getScheduler().runAtEntity(player, entityTask -> player.updateInventory());
                    }
                }
                case PENDING_INIT_QUEUED -> {
                    // BankingCommand will notify cancellation once creation response returns and auto-cancels
                    MessageUtil.debug("[CancelCommand] Cancel queued while PayOS link creation is in flight for " + playerUUID);
                }
                case ALREADY_PAID -> {
                    // PaymentSuccessEvent handles success message, coin delivery, and inventory restore
                }
                case NO_SESSION -> MessageUtil.sendMessage(playerUUID, messageConfig.noExistBankingSession);
                case FAILED -> MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
            }
        });
    }
}
