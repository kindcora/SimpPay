package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.util.MessageUtil;

import java.util.UUID;

public class FakeBankCommand {

    public static void execute(Player player, long amount) {
        executeForUuid(player, player.getUniqueId(), player.getName(), amount);
    }

    /**
     * Console-friendly overload: {@code /simppayadmin fakebank <amount> <playerName>}
     */
    public static void execute(CommandSender sender, String targetName, long amount) {
        SPPlugin plugin = SPPlugin.getInstance();
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null) {
            executeForUuid(sender, online.getUniqueId(), online.getName(), amount);
            return;
        }
        if (plugin != null && plugin.getDatabaseService() != null) {
            plugin.getFoliaLib().getScheduler().runAsync(task -> {
                SPPlayer dbPlayer = plugin.getDatabaseService().getPlayerService().findByName(targetName);
                if (dbPlayer == null || dbPlayer.getUuid() == null) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>Không tìm thấy người chơi <white>" + targetName + "<color:#ff5555>!");
                    return;
                }
                plugin.getFoliaLib().getScheduler().runNextTick(t ->
                        executeForUuid(sender, dbPlayer.getUuid(), dbPlayer.getName(), amount));
            });
            return;
        }
        MessageUtil.sendMessage(sender, "<color:#ff5555>Không tìm thấy người chơi <white>" + targetName + "<color:#ff5555>!");
    }

    private static void executeForUuid(CommandSender actor, UUID targetUuid, String targetName, long amount) {
        UUID paymentId = UUID.randomUUID();
        String uniqueRef = "FAKEBANK:" + paymentId.toString().substring(0, 12);
        Payment payment = new Payment(
                paymentId,
                targetUuid,
                new BankingDetail(
                        amount,
                        "FAKEBANK",
                        uniqueRef,
                        "ADMIN_FAKEBANK:" + (actor != null ? actor.getName() : "CONSOLE")
                )
        );
        Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment));
        if (actor != null) {
            MessageUtil.sendMessage(actor, "<green>Đã kích hoạt giao dịch thử (fakebank) <white>"
                    + String.format("%,dđ", amount) + " <green>cho <yellow>" + targetName + " <gray>(ref: " + uniqueRef + ")");
        }
    }
}
