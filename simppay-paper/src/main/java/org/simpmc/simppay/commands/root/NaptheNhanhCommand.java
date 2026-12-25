package org.simpmc.simppay.commands.root;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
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

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class NaptheNhanhCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
            return true;
        }
        if (!player.hasPermission("simppay.napthenhanh")) {
            MessageUtil.sendMessage(player, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return true;
        }
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return true;
        }

        // start a new napthe session
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);

        if (cardConfig == null || !cardConfig.enabled) {
            String msg = messageConfig != null && messageConfig.cardDisabled != null
                    ? messageConfig.cardDisabled
                    : "<color:#ff5555>Nạp thẻ cào hiện đang tạm tắt! Vui lòng dùng <white>/bank <số tiền>";
            MessageUtil.sendMessage(player, msg);
            return true;
        }

        if (args.length < 4) {
            MessageUtil.sendMessage(player, "<color:#ff0000>Cách dùng: <white>/" + label + " <serial> <pin> <mệnh giá> <nhà mạng>");
            playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
            return true;
        }

        String serial = args[0];
        String pin = args[1];
        String amountArg = args[2];
        String telcoArg = args[3];

        if (!serial.matches("\\d+") || !pin.matches("\\d+")) {
            MessageUtil.sendMessage(player, messageConfig.invalidParam);
            playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
            return true;
        }

        CardPrice amount = CardPrice.fromString(amountArg);
        if (amount == null) {
            MessageUtil.sendMessage(player, messageConfig.invalidParam);
            playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
            return true;
        }

        CardType type;
        try {
            type = CardType.fromString(telcoArg);
        } catch (IllegalArgumentException e) {
            MessageUtil.sendMessage(player, messageConfig.invalidParam);
            playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
            return true;
        }

        if (cardConfig != null && !cardConfig.getEnabledCardTypes().contains(type)) {
            MessageUtil.sendMessage(player, messageConfig.invalidParam);
            playSound(player.getUniqueId(), messageConfig, PaymentStatus.FAILED);
            return true;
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
            return true;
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
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        return suggest(args);
    }

    public static List<String> suggest(String[] args) {
        if (args.length == 3) {
            return filterPrefix(CardPrice.getAllCardPrices(), args[2]);
        }
        if (args.length == 4) {
            return filterPrefix(java.util.Arrays.asList(CardType.getAllCardTypes()), args[3]);
        }
        return Collections.emptyList();
    }

    private static List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return options.stream()
                .filter(opt -> opt.toLowerCase(Locale.ROOT).startsWith(lower))
                .toList();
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
