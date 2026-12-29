package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.util.MessageUtil;

public class ReloadCommand {

    public static void execute(CommandSender sender) {
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            plugin.getConfigManager().reloadAll();
            boolean handlersUpdated = true;
            if (plugin.getPaymentService() != null && plugin.getPaymentService().getHandlerRegistry() != null) {
                boolean hasActivePolling = !plugin.getPaymentService().getPollingPayments().isEmpty();
                handlersUpdated = plugin.getPaymentService().getHandlerRegistry().reload(hasActivePolling);
            }
            if (plugin.getMilestoneService() != null) {
                plugin.getMilestoneService().loadAllMilestones();
            }
            if (plugin.getHappyHourService() != null) {
                plugin.getHappyHourService().reload();
            }
            if (plugin.getCelebrationService() != null) {
                plugin.getCelebrationService().reload();
            }
            if (plugin.getLeaderboardService() != null) {
                plugin.getLeaderboardService().invalidateAll();
            }
            if (plugin.getNetworkSyncService() != null) {
                plugin.getNetworkSyncService().reload();
            }
            MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
            MessageUtil.sendMessage(sender, messageConfig.configReloaded);
            if (!handlersUpdated) {
                MessageUtil.sendMessage(sender, "<color:#E7EE88>Lưu ý: Đang có giao dịch chờ duyệt nên việc đổi cổng thanh toán sẽ được hoãn lại. Hãy reload lại sau khi hết đơn chờ hoặc khởi động lại server.");
            }
        });
    }
}
