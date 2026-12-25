package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.util.MessageUtil;

import java.util.UUID;

public class FakeCardCommand {

    public static void execute(Player player, boolean wrongPrice) {
        executeForUuid(player, player.getUniqueId(), player.getName(), wrongPrice);
    }

    /**
     * Console-friendly overload: {@code /simppayadmin fakecard <true|false> <playerName>}
     */
    public static void execute(CommandSender sender, String targetName, boolean wrongPrice) {
        SPPlugin plugin = SPPlugin.getInstance();
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null) {
            executeForUuid(sender, online.getUniqueId(), online.getName(), wrongPrice);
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
                        executeForUuid(sender, dbPlayer.getUuid(), dbPlayer.getName(), wrongPrice));
            });
            return;
        }
        MessageUtil.sendMessage(sender, "<color:#ff5555>Không tìm thấy người chơi <white>" + targetName + "<color:#ff5555>!");
    }

    private static void executeForUuid(CommandSender actor, UUID targetUuid, String targetName, boolean wrongPrice) {
        UUID paymentId = UUID.randomUUID();
        String uniqueRef = "FAKECARD:" + paymentId.toString().substring(0, 12);
        Payment payment = new Payment(
                paymentId,
                targetUuid,
                new CardDetail(
                        "123123123",
                        "123123123",
                        CardPrice._10K,
                        CardType.VIETTEL,
                        uniqueRef,
                        10000
                )
        );
        Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment, wrongPrice));
        if (actor != null) {
            MessageUtil.sendMessage(actor, "<green>Đã kích hoạt nạp thẻ thử (fakecard, wrongPrice=" + wrongPrice
                    + ") cho <yellow>" + targetName + " <gray>(ref: " + uniqueRef + ")");
        }
    }
}
