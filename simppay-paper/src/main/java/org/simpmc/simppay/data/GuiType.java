package org.simpmc.simppay.data;

/**
 * Controls which Minecraft GUI presentation SimpPay uses for interactive menus (/bank, /lichsunapthe, /napthe).
 */
public enum GuiType {
    /**
     * Automatically selects the best native UI per player:
     * Bedrock (Floodgate) -> Bedrock Form; Java 1.21.6+/26.x on Paper 1.21.7+ -> Native Dialog; older clients/servers -> Chest Menu GUI.
     */
    AUTO,
    /**
     * Classic Chest Inventory GUI (works on all Minecraft 1.21.0 - 26.4+ versions).
     */
    MENU,
    /**
     * Modern Minecraft Native Dialog GUI (Paper/Purpur/Folia 1.21.7+ / 26.x, client >= 1.21.6).
     * Automatically falls back to MENU on older servers/clients.
     */
    DIALOG,
    /**
     * Text-only chat usage prompt for /bank (players can still explicitly open /bank menu or /bank dialog).
     */
    CHAT
}
