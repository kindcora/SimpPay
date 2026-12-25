package org.simpmc.simppay.hook;


import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.hook.hooks.PlaceholderAPIHook;

public class HookManager {

    private final SPPlugin plugin;
    private PlaceholderAPIHook placeholderAPIHook;

    public HookManager(SPPlugin plugin) {
        this.plugin = plugin;
        register();
    }

    private void register() {
        if (plugin.getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            placeholderAPIHook = new PlaceholderAPIHook(plugin);
        }
    }

    public void unregister() {
        if (placeholderAPIHook != null) {
            placeholderAPIHook.unregister();
            placeholderAPIHook = null;
        }
    }
}
