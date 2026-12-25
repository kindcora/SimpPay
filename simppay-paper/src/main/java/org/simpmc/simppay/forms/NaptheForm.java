package org.simpmc.simppay.forms;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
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

import java.util.List;
import java.util.UUID;

public class NaptheForm {
    public static CustomForm getNapTheForm(Player player) {
        List<String> cardTypes = ConfigManager.getInstance().getConfig(CardConfig.class).getEnabledCardTypes().stream().map(Enum::name).toList();
        return CustomForm.builder()
                .title("SimpPay - Nạp thẻ")
                .dropdown("Loại Thẻ", cardTypes)
                .dropdown("Mệnh Giá", CardPrice.getAllCardPricesFormatted())
                .label(ChatColor.RED + "Lưu ý: Nhập sai mệnh giá sẽ nhận xu tương ứng giá trị thật của thẻ")
                .input("Số Serial", "Nhập số serial của thẻ")
                .input("Mã Thẻ", "Nhập mã PIN của thẻ")
                .label("Bấm Submit để nạp thẻ")
                .validResultHandler((customForm, res) -> {
                    SPPlugin plugin = SPPlugin.getInstance();
                    MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
                    int typeIdx = res.asDropdown();
                    int priceIdx = res.asDropdown();
                    String rawSerial = res.asInput();
                    String rawPin = res.asInput();
                    String serial = rawSerial != null ? rawSerial.trim() : "";
                    String pin = rawPin != null ? rawPin.trim() : "";

                    if (typeIdx < 0 || typeIdx >= cardTypes.size()) {
                        MessageUtil.sendMessage(player, messageConfig.invalidParam);
                        return;
                    }
                    CardType type = CardType.fromString(cardTypes.get(typeIdx));
                    CardPrice amount = CardPrice.getCardPriceByIndex(priceIdx);

                    if (amount == null || serial.isEmpty() || pin.isEmpty() || !serial.matches("\\d+") || !pin.matches("\\d+")) {
                        MessageUtil.sendMessage(player, messageConfig.invalidParam);
                        return;
                    }
                    UUID uuid = UUID.randomUUID();
                    UUID playerUUID = player.getUniqueId();
                    PaymentDetail detail = CardDetail.builder()
                            .serial(serial)
                            .pin(pin)
                            .price(amount)
                            .type(type)
                            .build();
                    Payment payment = new Payment(uuid, playerUUID, detail);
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
                .build();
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
