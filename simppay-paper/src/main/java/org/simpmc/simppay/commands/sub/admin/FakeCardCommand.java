package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;

import java.util.UUID;

public class FakeCardCommand {

    public static void execute(Player player, boolean wrongPrice) {
        Payment payment = new Payment(
                UUID.randomUUID(),
                player.getUniqueId(),
                new CardDetail(
                        "123123123",
                        "123123123",
                        CardPrice._10K,
                        CardType.VIETTEL,
                        "123123123",
                        10000
                )
        );
        Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment, wrongPrice));
    }
}
