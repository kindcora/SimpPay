package org.simpmc.simppay.commands.root;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.ArgumentSuggestions;
import dev.jorel.commandapi.arguments.StringArgument;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.CardConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;

import java.util.UUID;

// ignore unboxing create NPE
@SuppressWarnings("unboxing") // ignore unboxing create NPE
public class NaptheNhanhCommand {

    public NaptheNhanhCommand() {
        new CommandAPICommand("napthenhanh")
                .withPermission("simppay.napthenhanh")
                .withArguments(
                        new StringArgument("serial"),
                        new StringArgument("pin"),
                        new StringArgument("amount").replaceSuggestions(
                                ArgumentSuggestions.strings(
                                        CardPrice.getAllCardPrices()
                                )
                        ),
                        new StringArgument("telco").replaceSuggestions(ArgumentSuggestions.strings(
                                CardType.getAllCardTypes()
                        ))
                )
                .executesPlayer((player, args) -> {
                    // start a new napthe session
                    SPPlugin plugin = SPPlugin.getInstance();
                    MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
                    CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);
                    String serial = (String) args.get("serial");
                    String pin = (String) args.get("pin");
                    String amountArg = (String) args.get("amount");
                    String telcoArg = (String) args.get("telco");

                    if (serial == null || pin == null || !serial.matches("\\d+") || !pin.matches("\\d+")) {
                        MessageUtil.sendMessage(player, messageConfig.invalidParam);
                        playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
                        return;
                    }

                    CardPrice amount = CardPrice.fromString(amountArg);
                    if (amount == null) {
                        MessageUtil.sendMessage(player, messageConfig.invalidParam);
                        playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
                        return;
                    }

                    CardType type;
                    try {
                        type = CardType.fromString(telcoArg);
                    } catch (IllegalArgumentException e) {
                        MessageUtil.sendMessage(player, messageConfig.invalidParam);
                        playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
                        return;
                    }

                    if (cardConfig != null && !cardConfig.getEnabledCardTypes().contains(type)) {
                        MessageUtil.sendMessage(player, messageConfig.invalidParam);
                        playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
                        return;
                    }

                    UUID uuid = UUID.randomUUID();
                    PaymentDetail detail = CardDetail.builder()
                            .serial(serial)
                            .pin(pin)
                            .price(amount)
                            .type(type)
                            .build();
                    Payment payment = new Payment(uuid, player.getUniqueId(), detail);

                    if (!plugin.getPaymentService().tryRegisterCardSession(payment)) {
                        MessageUtil.sendMessage(player, messageConfig.pendingCard);
                        playSound(player.getUniqueId(), messageConfig, PaymentStatus.PENDING);
                        return;
                    }

                    UUID playerUUID = player.getUniqueId();
                    plugin.getFoliaLib().getScheduler().runAsync(task -> {
                        PaymentStatus status = plugin.getPaymentService().sendCard(payment);
                        if (status != PaymentStatus.PENDING) {
                            plugin.getPaymentService().releaseCardSession(payment);
                            MessageUtil.sendMessage(playerUUID, messageConfig.failedCard);
                            playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                        }
                    });
                })
                .register();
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
