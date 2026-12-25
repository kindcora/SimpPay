package org.simpmc.simppay.menu.card.anvil;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.json.JSONComponentSerializer;
import net.wesjd.anvilgui.AnvilGUI;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.simpmc.simppay.SPPlugin;

import java.util.Arrays;
import java.util.Collections;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Opens an Anvil text-input GUI across all supported Minecraft versions:
 * <ul>
 *     <li>Paper/Purpur/Folia 1.21.4 – 26.x+: uses zero-NMS native {@code MenuType.ANVIL} ({@code AnvilView}).</li>
 *     <li>Paper 1.21.0 – 1.21.3 or Spigot fallback: uses {@code AnvilGUI 1.10.13-SNAPSHOT}.</li>
 * </ul>
 */
public final class AnvilInputHelper {
    private static final boolean HAS_NATIVE_PAPER_ANVIL = detectNativePaperAnvil();

    private AnvilInputHelper() {
    }

    static boolean isNativePaperAnvilAvailable() {
        return HAS_NATIVE_PAPER_ANVIL;
    }

    private static boolean detectNativePaperAnvil() {
        try {
            Class<?> menuTypeClass = Class.forName("org.bukkit.inventory.MenuType");
            menuTypeClass.getField("ANVIL");
            Class.forName("org.bukkit.inventory.view.AnvilView");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void open(
            Player player,
            Component title,
            ItemStack itemLeft,
            Predicate<String> validator,
            Consumer<String> onAccepted
    ) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || player == null) {
            return;
        }
        if (HAS_NATIVE_PAPER_ANVIL) {
            try {
                PaperNativeAnvilSupport.open(plugin, player, title, itemLeft, validator, onAccepted);
                return;
            } catch (Throwable t) {
                plugin.getLogger().warning("Native Paper AnvilView failed, falling back to AnvilGUI: " + t.getMessage());
            }
        }

        openWithAnvilGui(plugin, player, title, itemLeft, validator, onAccepted);
    }

    private static void openWithAnvilGui(
            SPPlugin plugin,
            Player player,
            Component title,
            ItemStack itemLeft,
            Predicate<String> validator,
            Consumer<String> onAccepted
    ) {
        new AnvilGUI.Builder()
                .jsonTitle(JSONComponentSerializer.json().serialize(title != null ? title : Component.empty()))
                .itemLeft(itemLeft)
                .onClick((slot, stateSnapshot) -> {
                    if (slot != AnvilGUI.Slot.OUTPUT) {
                        return Collections.emptyList();
                    }
                    String rawText = stateSnapshot.getText();
                    String text = rawText != null ? rawText.trim() : "";
                    if (!validator.test(text)) {
                        return Collections.emptyList();
                    }
                    return Arrays.asList(
                            AnvilGUI.ResponseAction.close(),
                            AnvilGUI.ResponseAction.run(() -> onAccepted.accept(text))
                    );
                })
                .mainThreadExecutor(run -> plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> run.run()))
                .plugin(plugin)
                .open(player);
    }
}
