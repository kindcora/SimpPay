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
import org.simpmc.simppay.config.types.MainConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.menu.card.CardListView;
import org.simpmc.simppay.menu.dialog.CardDialog;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport;
import org.simpmc.simppay.util.MessageUtil;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class NaptheCommand implements CommandExecutor, TabCompleter {
    private static final List<String> SUBS = List.of("menu", "dialog");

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
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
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

        GuiType override = null;
        if (args.length >= 1) {
            if ("menu".equalsIgnoreCase(args[0])) {
                override = GuiType.MENU;
            } else if ("dialog".equalsIgnoreCase(args[0])) {
                override = GuiType.DIALOG;
            }
        }

        SPPlugin plugin = SPPlugin.getInstance();
        MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
        GuiType configured = override != null
                ? override
                : (mainConfig != null && mainConfig.guiType != null ? mainConfig.guiType : GuiType.AUTO);

        PaperDialogSupport.ResolvedGuiMode mode = PaperDialogSupport.resolveForPlayer(player, configured, false);
        switch (mode) {
            case BEDROCK_FORM -> {
                try {
                    Class<?> naptheFormClass = Class.forName("org.simpmc.simppay.forms.NaptheForm");
                    Object form = naptheFormClass.getMethod("getNapTheForm", Player.class).invoke(null, player);

                    Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
                    floodgateUtilClass.getMethod("sendForm", java.util.UUID.class, Object.class)
                            .invoke(null, player.getUniqueId(), form);
                } catch (Exception e) {
                    e.printStackTrace();
                    plugin.getViewFrame().open(CardListView.class, player);
                }
            }
            case DIALOG -> {
                if (!CardDialog.openTelcoDialog(player)) {
                    plugin.getViewFrame().open(CardListView.class, player);
                }
            }
            case MENU, CHAT -> plugin.getViewFrame().open(CardListView.class, player);
        }
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            String lower = args[0] == null ? "" : args[0].toLowerCase(Locale.ROOT);
            return SUBS.stream().filter(s -> s.startsWith(lower)).toList();
        }
        return Collections.emptyList();
    }
}
