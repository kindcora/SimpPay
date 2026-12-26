package org.simpmc.simppay.util;

import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.MainConfig;
import org.simpmc.simppay.config.types.MessageConfig;

import java.util.UUID;

public class MessageUtil {
    public static void sendMessage(Player player, String message) {
        if (player == null || message == null) {
            return;
        }
        taskMessage(message, player);
    }

    public static void sendMessage(CommandSender sender, String message) {
        if (sender == null || message == null) {
            return;
        }
        if (sender instanceof Player) {
            taskMessage(message, (Player) sender);
        } else {
            SPPlugin plugin = SPPlugin.getInstance();
            String plain = MiniMessage.miniMessage().stripTags(message);
            if (plugin != null) {
                plugin.getLogger().info(plain);
            } else {
                sender.sendMessage(plain);
            }
        }
    }

    public static void sendMessage(UUID playerUuid, String message) {
        if (playerUuid == null || message == null) {
            return;
        }
        Player player = Bukkit.getPlayer(playerUuid);
        if (player == null) {
            return;
        }
        taskMessage(message, player);
    }

    /**
     * Sends a formatted MiniMessage line WITHOUT prepending {@code MessageConfig.prefix}.
     * Ideal for multi-line help menus, framed banners, and receipt cards.
     */
    public static void sendRawMessage(CommandSender sender, String message) {
        if (sender == null || message == null) {
            return;
        }
        if (sender instanceof Player player) {
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin == null) {
                return;
            }
            plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
                Component c = MiniMessage.miniMessage().deserialize(message, papiTag(player));
                player.sendMessage(c);
            });
        } else {
            SPPlugin plugin = SPPlugin.getInstance();
            String plain = MiniMessage.miniMessage().stripTags(message);
            if (plugin != null) {
                plugin.getLogger().info(plain);
            } else {
                sender.sendMessage(plain);
            }
        }
    }

    public static Component getComponentParsed(String message, Player player) {
        if (message == null) {
            return Component.empty();
        }
        return MiniMessage.miniMessage().deserialize(message, papiTag(player));
    }

    private static void taskMessage(String message, Player player) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null) {
            return;
        }
        plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
            ConfigManager cm = ConfigManager.getInstance();
            MessageConfig messageConfig = cm != null ? cm.getConfig(MessageConfig.class) : null;
            TagResolver resolver = papiTag(player);
            Component s = MiniMessage.miniMessage().deserialize(message, resolver);
            if (messageConfig != null && messageConfig.prefix != null) {
                Component prefix = MiniMessage.miniMessage().deserialize(messageConfig.prefix, resolver);
                player.sendMessage(prefix.append(s));
            } else {
                player.sendMessage(s);
            }
        });
    }

    public static void debug(String message) {
        ConfigManager cm = ConfigManager.getInstance();
        MainConfig mainConfig = cm != null ? cm.getConfig(MainConfig.class) : null;
        SPPlugin plugin = SPPlugin.getInstance();
        if (mainConfig != null && mainConfig.debug && plugin != null) {
            plugin.getLogger().info(message);
        }
    }

    public static void info(String message) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().info(message);
        }
    }

    /**
     * Escapes ALL MiniMessage tags — including custom resolvers such as {@code <papi:...>}, as well as
     * {@code <click:...>}, {@code <hover:...>}, and backslash-escape bypasses ({@code \<papi:...>}) —
     * and strips line breaks / truncates untrusted player-supplied text before embedding into MiniMessage templates.
     */
    public static String escapeUserInput(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String trimmed = raw.replace('\r', ' ').replace('\n', ' ').trim();
        if (trimmed.length() > 64) {
            trimmed = trimmed.substring(0, 64);
        }
        // Note: MiniMessage.miniMessage().escapeTags() only escapes standard built-in tags and would miss
        // custom TagResolvers like <papi:...>. Escaping '\' -> '\\' then '<' -> '\<' neutralizes EVERY tag
        // and prevents both backslash-bypass ('\<papi:...>') and trailing-backslash template corruption.
        return trimmed.replace("\\", "\\\\").replace("<", "\\<");
    }

    /**
     * Creates a tag resolver capable of resolving PlaceholderAPI tags for a given player.
     *
     * @param player the player
     * @return the tag resolver
     */
    private static TagResolver papiTag(final Player player) {
        return TagResolver.resolver("papi", (argumentQueue, context) -> {
            if (!argumentQueue.hasNext()) {
                return Tag.selfClosingInserting(Component.empty());
            }
            // Get the string placeholder that they want to use.
            final String papiPlaceholder = argumentQueue.pop().value();
            if (Bukkit.getServer() == null || !Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                return Tag.selfClosingInserting(Component.text('%' + papiPlaceholder + '%'));
            }

            // Then get PAPI to parse the placeholder for the given player.
            final String parsedPlaceholder = PlaceholderAPI.setPlaceholders(player, '%' + papiPlaceholder + '%');

            // We need to turn this ugly legacy string into a nice component.
            final Component componentPlaceholder = LegacyComponentSerializer.legacySection().deserialize(parsedPlaceholder);

            // Finally, return the tag instance to insert the placeholder!
            return Tag.selfClosingInserting(componentPlaceholder);
        });
    }
}
