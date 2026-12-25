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
import org.simpmc.simppay.menu.card.CardListView;
import org.simpmc.simppay.util.MessageUtil;

import java.util.Collections;
import java.util.List;

public class NaptheCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
            return true;
        }
        if (!player.hasPermission("simppay.napthe")) {
            MessageUtil.sendMessage(player, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return true;
        }

        CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);
        if (cardConfig == null || !cardConfig.enabled) {
            MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
            String msg = messageConfig != null && messageConfig.cardDisabled != null
                    ? messageConfig.cardDisabled
                    : "<color:#ff5555>Nạp thẻ cào hiện đang tạm tắt! Vui lòng dùng <white>/bank <số tiền>";
            MessageUtil.sendMessage(player, msg);
            return true;
        }

        // start a new napthe session
        boolean isFloodgateUUID = player.getUniqueId().getMostSignificantBits() == 0;
        boolean floodgateEnabled = SPPlugin.getInstance().isFloodgateEnabled();
        if (floodgateEnabled && isFloodgateUUID) {
            try {
                Class<?> naptheFormClass = Class.forName("org.simpmc.simppay.forms.NaptheForm");
                Object form = naptheFormClass.getMethod("getNapTheForm", Player.class).invoke(null, player);

                Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
                floodgateUtilClass.getMethod("sendForm", java.util.UUID.class, Object.class)
                        .invoke(null, player.getUniqueId(), form);
            } catch (Exception e) {
                e.printStackTrace();
            }
            return true;
        }
        SPPlugin.getInstance().getViewFrame().open(CardListView.class, player);
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        return Collections.emptyList();
    }
}
