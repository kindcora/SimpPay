package org.simpmc.simppay.commands.sub.banking;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.executors.CommandArguments;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.service.PaymentService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.UUID;

public class CancelCommand {
    public static CommandAPICommand commandCreate() {
        return new CommandAPICommand("cancel")
                .executesPlayer(CancelCommand::execute);
    }

    public static void execute(Player player, CommandArguments args) {
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        UUID playerUUID = player.getUniqueId();

        if (!plugin.getPaymentService().getPlayerBankingSessionPayment().containsKey(playerUUID)) {
            MessageUtil.sendMessage(player, messageConfig.noExistBankingSession);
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
