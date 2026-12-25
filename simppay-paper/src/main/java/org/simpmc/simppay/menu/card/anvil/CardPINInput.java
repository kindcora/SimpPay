package org.simpmc.simppay.menu.card.anvil;

import lombok.Getter;
import net.kyori.adventure.text.serializer.json.JSONComponentSerializer;
import net.wesjd.anvilgui.AnvilGUI;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.config.types.menu.card.anvil.CardPinMenuConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

@Getter
public class CardPINInput {
    private final Object initialData;
    private final Player player;

    public CardPINInput(Player p, Object initialData) {
        this.initialData = initialData;
        this.player = p;
        openAnvil();
    }

    public void openAnvil() {
        CardPinMenuConfig menuConfig = SPPlugin.getInstance().getConfigManager().getConfig(CardPinMenuConfig.class);
        new AnvilGUI.Builder()
                .jsonTitle(JSONComponentSerializer.json().serialize(MessageUtil.getComponentParsed(menuConfig.title, player)))
                .itemLeft(menuConfig.item.getItemStack(player))
                .onClick((slot, stateSnapshot) -> {
                    if (slot != AnvilGUI.Slot.OUTPUT) {
                        return Collections.emptyList();
                    }
                    String rawPin = stateSnapshot.getText();
                    String pin = rawPin != null ? rawPin.trim() : "";
                    if (pin.isEmpty() || !pin.matches("\\d+")) {
                        MessageConfig config = SPPlugin.getInstance().getConfigManager().getConfig(MessageConfig.class);
                        MessageUtil.sendMessage(player, config.invalidParam);
                        return Collections.emptyList();
                    } else {
                        // correct input, process it
                        return Arrays.asList(
                                AnvilGUI.ResponseAction.close(),
                                AnvilGUI.ResponseAction.run(() -> {
                                    SPPlugin plugin = SPPlugin.getInstance();
                                    // Handle the input here, e.g., save it to the card or database
                                    if (!(this.getInitialData() instanceof CardDetail detail)) {
                                        return;
                                    }
                                    detail.setPin(pin);
                                    UUID uuid = UUID.randomUUID();
                                    UUID playerUUID = player.getUniqueId();
                                    Payment payment = new Payment(uuid, playerUUID, detail);

                                    MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);

                                    if (!plugin.getPaymentService().tryRegisterCardSession(payment)) {
                                        MessageUtil.sendMessage(player, messageConfig.pendingCard);
                                        playSound(playerUUID, messageConfig, PaymentStatus.PENDING);
                                        return;
                                    }

                                    plugin.getFoliaLib().getScheduler().runAsync(task -> {
                                        PaymentStatus status = plugin.getPaymentService().sendCard(payment);
                                        if (status != PaymentStatus.PENDING) {
                                            plugin.getPaymentService().releaseCardSession(payment);
                                            MessageUtil.sendMessage(playerUUID, messageConfig.failedCard);
                                            playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                                        }
                                    });
                                })
                        );
                    }
                })
                .mainThreadExecutor(run -> SPPlugin.getInstance().getFoliaLib().getScheduler().runAtEntity(player, task -> {
                    run.run();
                }))
                .plugin(SPPlugin.getInstance())
                .open(player);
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
