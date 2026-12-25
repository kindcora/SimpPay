package org.simpmc.simppay.menu.dialog;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.data.GuiType;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Reflective bridge to Paper's native Minecraft Dialog API (Paper/Purpur/Folia 1.21.7+ & 26.x).
 * Keeps zero compile-time dependency on 1.21.7+ classes so a single universal JAR runs smoothly
 * from Minecraft 1.21.0 through 26.4+.
 */
public final class PaperDialogSupport {
    /**
     * Minecraft Java 1.21.6 introduced the native Dialog protocol (protocol version 771).
     */
    public static final int MIN_DIALOG_PROTOCOL_VERSION = 771;

    public enum ResolvedGuiMode {
        BEDROCK_FORM,
        DIALOG,
        MENU,
        CHAT
    }

    public record DialogButtonSpec(
            Component label,
            Component tooltip,
            int width,
            BiConsumer<DialogResponseAccess, Player> onClick
    ) {
        public static DialogButtonSpec closeButton(Component label, int width) {
            return new DialogButtonSpec(label, null, width, null);
        }
    }

    public record TextInputSpec(
            String key,
            Component label,
            String initial,
            int width,
            int maxLength
    ) {
    }

    public interface DialogResponseAccess {
        String getText(String key);
    }

    private static volatile ReflectHandles cachedHandles;
    private static volatile boolean handlesInitialized;

    private PaperDialogSupport() {
    }

    public static boolean isServerDialogApiAvailable() {
        return getHandles() != null;
    }

    public static boolean isBedrockPlayer(Player player) {
        SPPlugin plugin = SPPlugin.getInstance();
        return player != null
                && plugin != null
                && plugin.isFloodgateEnabled()
                && player.getUniqueId().getMostSignificantBits() == 0L;
    }

    public static boolean supportsDialog(Player player) {
        if (player == null || !isServerDialogApiAvailable()) {
            return false;
        }
        // Bedrock players via Floodgate get dedicated Cumulus Forms (avoids Geyser Dialog text-input bugs)
        if (isBedrockPlayer(player)) {
            return false;
        }
        int protocol = detectClientProtocolVersion(player);
        return protocol <= 0 || protocol >= MIN_DIALOG_PROTOCOL_VERSION;
    }

    public static ResolvedGuiMode resolveGuiMode(
            GuiType configured,
            boolean isBedrock,
            boolean clientSupportsDialog,
            boolean allowChatFallback
    ) {
        GuiType mode = configured != null ? configured : GuiType.AUTO;
        if (mode == GuiType.CHAT && allowChatFallback) {
            return ResolvedGuiMode.CHAT;
        }
        if (isBedrock) {
            return ResolvedGuiMode.BEDROCK_FORM;
        }
        return switch (mode) {
            case DIALOG, AUTO -> clientSupportsDialog ? ResolvedGuiMode.DIALOG : ResolvedGuiMode.MENU;
            case MENU, CHAT -> ResolvedGuiMode.MENU;
        };
    }

    public static ResolvedGuiMode resolveForPlayer(Player player, GuiType configured, boolean allowChatFallback) {
        return resolveGuiMode(configured, isBedrockPlayer(player), supportsDialog(player), allowChatFallback);
    }

    public static boolean showMultiAction(
            Player player,
            Component title,
            List<Component> bodyLines,
            List<DialogButtonSpec> buttons,
            DialogButtonSpec exitButton,
            int columns
    ) {
        ReflectHandles h = getHandles();
        if (h == null || player == null || buttons == null || buttons.isEmpty()) {
            return false;
        }
        try {
            Object dialogBase = buildDialogBase(h, title, bodyLines, List.of());
            List<Object> actionButtons = new ArrayList<>(buttons.size());
            for (DialogButtonSpec spec : buttons) {
                actionButtons.add(buildActionButton(h, spec));
            }
            Object exitObj = exitButton != null ? buildActionButton(h, exitButton) : null;
            int safeColumns = Math.max(1, Math.min(4, columns));
            Object dialogType = h.dialogTypeMultiAction.invoke(null, actionButtons, exitObj, safeColumns);
            Object dialog = createDialog(h, dialogBase, dialogType);
            h.audienceShowDialog.invoke(player, dialog);
            return true;
        } catch (Throwable t) {
            logWarning("Failed to show multiAction Dialog (falling back to Chest Menu): " + t.getMessage());
            return false;
        }
    }

    public static boolean showConfirmationWithInputs(
            Player player,
            Component title,
            List<Component> bodyLines,
            List<TextInputSpec> inputs,
            DialogButtonSpec yesButton,
            DialogButtonSpec noButton
    ) {
        ReflectHandles h = getHandles();
        if (h == null || player == null || yesButton == null || noButton == null) {
            return false;
        }
        try {
            List<Object> inputObjects = new ArrayList<>();
            if (inputs != null) {
                for (TextInputSpec input : inputs) {
                    inputObjects.add(buildTextInput(h, input));
                }
            }
            Object dialogBase = buildDialogBase(h, title, bodyLines, inputObjects);
            Object yesObj = buildActionButton(h, yesButton);
            Object noObj = buildActionButton(h, noButton);
            Object dialogType = h.dialogTypeConfirmation.invoke(null, yesObj, noObj);
            Object dialog = createDialog(h, dialogBase, dialogType);
            h.audienceShowDialog.invoke(player, dialog);
            return true;
        } catch (Throwable t) {
            logWarning("Failed to show confirmation Dialog (falling back to Chest Menu): " + t.getMessage());
            return false;
        }
    }

    public static boolean showNotice(
            Player player,
            Component title,
            List<Component> bodyLines,
            DialogButtonSpec okButton
    ) {
        ReflectHandles h = getHandles();
        if (h == null || player == null) {
            return false;
        }
        try {
            Object dialogBase = buildDialogBase(h, title, bodyLines, List.of());
            Object dialogType = okButton != null
                    ? h.dialogTypeNoticeWithAction.invoke(null, buildActionButton(h, okButton))
                    : h.dialogTypeNotice.invoke(null);
            Object dialog = createDialog(h, dialogBase, dialogType);
            h.audienceShowDialog.invoke(player, dialog);
            return true;
        } catch (Throwable t) {
            logWarning("Failed to show notice Dialog: " + t.getMessage());
            return false;
        }
    }

    private static Object createDialog(ReflectHandles h, Object dialogBase, Object dialogType) throws Exception {
        Consumer<Object> factoryConsumer = factory -> {
            try {
                Object entryBuilder = h.registryFactoryEmpty.invoke(factory);
                h.dialogEntryBase.invoke(entryBuilder, dialogBase);
                h.dialogEntryType.invoke(entryBuilder, dialogType);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        return h.dialogCreate.invoke(null, factoryConsumer);
    }

    private static Object buildDialogBase(
            ReflectHandles h,
            Component title,
            List<Component> bodyLines,
            List<Object> inputObjects
    ) throws Exception {
        Object baseBuilder = h.dialogBaseBuilder.invoke(null, title != null ? title : Component.empty());
        h.dialogBaseCanCloseWithEscape.invoke(baseBuilder, true);
        if (bodyLines != null && !bodyLines.isEmpty()) {
            List<Object> bodies = new ArrayList<>(bodyLines.size());
            for (Component line : bodyLines) {
                if (line != null) {
                    bodies.add(h.dialogBodyPlainMessage.invoke(null, line));
                }
            }
            h.dialogBaseBody.invoke(baseBuilder, bodies);
        }
        if (inputObjects != null && !inputObjects.isEmpty()) {
            h.dialogBaseInputs.invoke(baseBuilder, inputObjects);
        }
        return h.dialogBaseBuild.invoke(baseBuilder);
    }

    private static Object buildTextInput(ReflectHandles h, TextInputSpec spec) throws Exception {
        Object builder = h.dialogInputText.invoke(null, spec.key(), spec.label() != null ? spec.label() : Component.empty());
        h.textInputWidth.invoke(builder, Math.max(50, Math.min(1024, spec.width())));
        h.textInputLabelVisible.invoke(builder, true);
        if (spec.initial() != null) {
            h.textInputInitial.invoke(builder, spec.initial());
        }
        if (spec.maxLength() > 0) {
            h.textInputMaxLength.invoke(builder, spec.maxLength());
        }
        return h.textInputBuild.invoke(builder);
    }

    private static Object buildActionButton(ReflectHandles h, DialogButtonSpec spec) throws Exception {
        Object action = null;
        if (spec.onClick() != null) {
            Object callbackProxy = Proxy.newProxyInstance(
                    h.dialogActionCallbackClass.getClassLoader(),
                    new Class<?>[]{h.dialogActionCallbackClass},
                    (proxy, method, args) -> {
                        if ("accept".equals(method.getName()) && args != null && args.length == 2) {
                            Object responseView = args[0];
                            Object audience = args[1];
                            if (audience instanceof Player player) {
                                DialogResponseAccess viewAccess = key -> readResponseText(h, responseView, key);
                                SPPlugin plugin = SPPlugin.getInstance();
                                if (plugin != null && plugin.getFoliaLib() != null) {
                                    plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
                                        if (player.isOnline()) {
                                            spec.onClick().accept(viewAccess, player);
                                        }
                                    });
                                } else if (player.isOnline()) {
                                    spec.onClick().accept(viewAccess, player);
                                }
                            }
                            return null;
                        }
                        if ("toString".equals(method.getName())) {
                            return "SimpPayDialogCallback";
                        }
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(proxy);
                        }
                        if ("equals".equals(method.getName())) {
                            return proxy == (args != null && args.length > 0 ? args[0] : null);
                        }
                        return null;
                    }
            );
            ClickCallback.Options options = ClickCallback.Options.builder()
                    .uses(1)
                    .lifetime(Duration.ofMinutes(15))
                    .build();
            action = h.dialogActionCustomClick.invoke(null, callbackProxy, options);
        }
        int safeWidth = Math.max(40, Math.min(1024, spec.width()));
        return h.actionButtonCreate.invoke(
                null,
                spec.label() != null ? spec.label() : Component.empty(),
                spec.tooltip(),
                safeWidth,
                action
        );
    }

    private static String readResponseText(ReflectHandles h, Object responseView, String key) {
        if (responseView == null || key == null) {
            return null;
        }
        try {
            Object value = h.responseViewGetText.invoke(responseView, key);
            return value != null ? String.valueOf(value) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static int detectClientProtocolVersion(Player player) {
        try {
            if (PacketEvents.getAPI() != null && PacketEvents.getAPI().getPlayerManager() != null) {
                ClientVersion version = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
                if (version != null && version != ClientVersion.UNKNOWN) {
                    return version.getProtocolVersion();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Method m = Player.class.getMethod("getProtocolVersion");
            Object result = m.invoke(player);
            if (result instanceof Integer i) {
                return i;
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static ReflectHandles getHandles() {
        if (!handlesInitialized) {
            synchronized (PaperDialogSupport.class) {
                if (!handlesInitialized) {
                    cachedHandles = initHandles();
                    handlesInitialized = true;
                }
            }
        }
        return cachedHandles;
    }

    private static ReflectHandles initHandles() {
        try {
            Class<?> dialogClass = Class.forName("io.papermc.paper.dialog.Dialog");
            Class<?> dialogLikeClass = Class.forName("net.kyori.adventure.dialog.DialogLike");
            Class<?> registryFactoryClass = Class.forName("io.papermc.paper.registry.RegistryBuilderFactory");
            Class<?> dialogEntryBuilderClass = Class.forName("io.papermc.paper.registry.data.dialog.DialogRegistryEntry$Builder");
            Class<?> dialogBaseClass = Class.forName("io.papermc.paper.registry.data.dialog.DialogBase");
            Class<?> dialogBaseBuilderClass = Class.forName("io.papermc.paper.registry.data.dialog.DialogBase$Builder");
            Class<?> dialogBodyClass = Class.forName("io.papermc.paper.registry.data.dialog.body.DialogBody");
            Class<?> dialogInputClass = Class.forName("io.papermc.paper.registry.data.dialog.input.DialogInput");
            Class<?> textInputBuilderClass = Class.forName("io.papermc.paper.registry.data.dialog.input.TextDialogInput$Builder");
            Class<?> actionButtonClass = Class.forName("io.papermc.paper.registry.data.dialog.ActionButton");
            Class<?> dialogActionClass = Class.forName("io.papermc.paper.registry.data.dialog.action.DialogAction");
            Class<?> dialogActionCallbackClass = Class.forName("io.papermc.paper.registry.data.dialog.action.DialogActionCallback");
            Class<?> dialogResponseViewClass = Class.forName("io.papermc.paper.dialog.DialogResponseView");
            Class<?> dialogTypeClass = Class.forName("io.papermc.paper.registry.data.dialog.type.DialogType");

            return new ReflectHandles(
                    dialogClass.getMethod("create", Consumer.class),
                    Audience.class.getMethod("showDialog", dialogLikeClass),
                    registryFactoryClass.getMethod("empty"),
                    dialogEntryBuilderClass.getMethod("base", dialogBaseClass),
                    dialogEntryBuilderClass.getMethod("type", dialogTypeClass),
                    dialogBaseClass.getMethod("builder", Component.class),
                    dialogBaseBuilderClass.getMethod("canCloseWithEscape", boolean.class),
                    dialogBaseBuilderClass.getMethod("body", List.class),
                    dialogBaseBuilderClass.getMethod("inputs", List.class),
                    dialogBaseBuilderClass.getMethod("build"),
                    dialogBodyClass.getMethod("plainMessage", Component.class),
                    dialogInputClass.getMethod("text", String.class, Component.class),
                    textInputBuilderClass.getMethod("width", int.class),
                    textInputBuilderClass.getMethod("labelVisible", boolean.class),
                    textInputBuilderClass.getMethod("initial", String.class),
                    textInputBuilderClass.getMethod("maxLength", int.class),
                    textInputBuilderClass.getMethod("build"),
                    actionButtonClass.getMethod("create", Component.class, Component.class, int.class, dialogActionClass),
                    dialogActionClass.getMethod("customClick", dialogActionCallbackClass, ClickCallback.Options.class),
                    dialogActionCallbackClass,
                    dialogResponseViewClass.getMethod("getText", String.class),
                    dialogTypeClass.getMethod("multiAction", List.class, actionButtonClass, int.class),
                    dialogTypeClass.getMethod("confirmation", actionButtonClass, actionButtonClass),
                    dialogTypeClass.getMethod("notice"),
                    dialogTypeClass.getMethod("notice", actionButtonClass)
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void logWarning(String msg) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning("[SimpPay-Dialog] " + msg);
        }
    }

    private record ReflectHandles(
            Method dialogCreate,
            Method audienceShowDialog,
            Method registryFactoryEmpty,
            Method dialogEntryBase,
            Method dialogEntryType,
            Method dialogBaseBuilder,
            Method dialogBaseCanCloseWithEscape,
            Method dialogBaseBody,
            Method dialogBaseInputs,
            Method dialogBaseBuild,
            Method dialogBodyPlainMessage,
            Method dialogInputText,
            Method textInputWidth,
            Method textInputLabelVisible,
            Method textInputInitial,
            Method textInputMaxLength,
            Method textInputBuild,
            Method actionButtonCreate,
            Method dialogActionCustomClick,
            Class<?> dialogActionCallbackClass,
            Method responseViewGetText,
            Method dialogTypeMultiAction,
            Method dialogTypeConfirmation,
            Method dialogTypeNotice,
            Method dialogTypeNoticeWithAction
    ) {
    }
}
