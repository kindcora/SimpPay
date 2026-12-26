package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.CardConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.TextInputSpec;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Native Minecraft Dialog GUI for scratch card recharge (/napthe when enabled in card-config.yml).
 * Flow: Telco Selection (multiAction) -> Price Selection (multiAction) -> Serial + PIN Form (confirmation + 2 text inputs).
 */
public final class CardDialog {
    private static final String SERIAL_KEY = "serial";
    private static final String PIN_KEY = "pin";

    private CardDialog() {
    }

    public static boolean openTelcoDialog(Player player) {
        if (player == null || !org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return false;
        }
        CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);
        List<CardType> enabledTypes = cardConfig != null ? cardConfig.getEnabledCardTypes() : List.of();
        if (enabledTypes.isEmpty()) {
            return false;
        }

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Chọn Nhà Mạng", player);
        List<Component> body = List.of(
                MessageUtil.getComponentParsed("<#94A3B8>Chọn nhà mạng / loại thẻ cào bạn muốn nạp:", player)
        );
        List<DialogButtonSpec> buttons = new ArrayList<>();
        for (CardType type : enabledTypes) {
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#FBBF24><bold>✦ " + type.name(), player),
                    MessageUtil.getComponentParsed("<#94A3B8>Chọn nạp thẻ <white>" + type.name(), player),
                    145,
                    (view, p) -> openPriceDialog(p, type)
            ));
        }

        return PaperDialogSupport.showMultiAction(
                player,
                title,
                body,
                buttons,
                DialogButtonSpec.closeButton(MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120),
                2
        );
    }

    private static boolean openPriceDialog(Player player, CardType cardType) {
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Mệnh Giá " + cardType.name(), player);
        List<Component> body = List.of(
                MessageUtil.getComponentParsed(
                        "<#94A3B8>▸ Nhà mạng: <#FBBF24><bold>" + cardType.name()
                                + "</bold> <#475569>┃ <#94A3B8>Lưu ý: Chọn đúng mệnh giá in trên thẻ.", player)
        );
        List<DialogButtonSpec> buttons = new ArrayList<>();
        for (CardPrice price : CardPrice.values()) {
            long coins = coinsConfig != null ? coinsConfig.calculateCardCoins(price) : 0L;
            String priceText = String.format("%,dđ", price.getValue());
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#34D399><bold>" + priceText + "</bold> <#64748B>(<#FBBF24>" + coins + " xu<#64748B>)", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Nạp thẻ " + cardType.name() + " " + priceText, player),
                    155,
                    (view, p) -> openSerialPinDialog(p, cardType, price)
            ));
        }
        DialogButtonSpec backBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#94A3B8>← Chọn lại nhà mạng", player),
                null,
                145,
                (view, p) -> openTelcoDialog(p)
        );
        return PaperDialogSupport.showMultiAction(player, title, body, buttons, backBtn, 2);
    }

    private static boolean openSerialPinDialog(Player player, CardType cardType, CardPrice price) {
        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Nhập Mã Thẻ", player);
        List<Component> body = List.of(
                MessageUtil.getComponentParsed(
                        "<gray>Thẻ: <yellow>" + cardType.name() + " <green>" + String.format("%,dđ", price.getValue())
                                + "\n<gray>Nhập chính xác <white>Số Serial <gray>và <white>Mã PIN <gray>(chỉ gồm chữ số).", player)
        );
        List<TextInputSpec> inputs = List.of(
                new TextInputSpec(SERIAL_KEY, MessageUtil.getComponentParsed("<aqua>Số Serial", player), "", 240, 32),
                new TextInputSpec(PIN_KEY, MessageUtil.getComponentParsed("<yellow>Mã Thẻ (PIN)", player), "", 240, 32)
        );
        DialogButtonSpec submitBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<green><bold>✔ Gửi Thẻ Ngay", player),
                MessageUtil.getComponentParsed("<gray>Gửi thẻ lên hệ thống xử lý", player),
                140,
                (view, p) -> submitCard(p, cardType, price,
                        view != null ? view.getText(SERIAL_KEY) : null,
                        view != null ? view.getText(PIN_KEY) : null)
        );
        DialogButtonSpec backBtn = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<gray>← Quay lại", player),
                null,
                120,
                (view, p) -> openPriceDialog(p, cardType)
        );
        return PaperDialogSupport.showConfirmationWithInputs(player, title, body, inputs, submitBtn, backBtn);
    }

    private static void submitCard(Player player, CardType type, CardPrice price, String rawSerial, String rawPin) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        String serial = rawSerial != null ? rawSerial.trim() : "";
        String pin = rawPin != null ? rawPin.trim() : "";

        if (serial.isEmpty() || pin.isEmpty() || !serial.matches("\\d+") || !pin.matches("\\d+")) {
            MessageUtil.sendMessage(player, messageConfig.invalidParam);
            playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
            return;
        }

        UUID paymentId = UUID.randomUUID();
        UUID playerUuid = player.getUniqueId();
        PaymentDetail detail = CardDetail.builder()
                .serial(serial)
                .pin(pin)
                .price(price)
                .type(type)
                .build();
        Payment payment = new Payment(paymentId, playerUuid, detail);

        if (!plugin.getPaymentService().tryRegisterCardSession(payment)) {
            MessageUtil.sendMessage(player, messageConfig.pendingCard);
            playSound(playerUuid, messageConfig, PaymentStatus.PENDING);
            return;
        }

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            PaymentStatus status = plugin.getPaymentService().sendCard(payment);
            if (status != PaymentStatus.PENDING) {
                plugin.getPaymentService().releaseCardSession(payment);
                MessageUtil.sendMessage(playerUuid, messageConfig.failedCard);
                playSound(playerUuid, messageConfig, PaymentStatus.FAILED);
            }
        });
    }

    private static void playSound(UUID playerUUID, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null && sound.toSound() != null) {
            SoundUtil.sendSound(playerUUID, sound.toSound());
        }
    }
}
