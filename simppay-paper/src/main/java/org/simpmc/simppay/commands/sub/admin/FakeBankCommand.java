package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;

import java.util.UUID;

public class FakeBankCommand {

    public static void execute(Player player, long amount) {
        Payment payment = new Payment(
                UUID.randomUUID(),
                player.getUniqueId(),
                new BankingDetail(
                        amount,
                        "1234567890123456",
                        "1234",
                        "1234567890"
                )
        );
        Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment));
    }
}
