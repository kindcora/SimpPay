package org.simpmc.simppay.commands;

import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.root.NaptheCommand;
import org.simpmc.simppay.commands.root.NaptheNhanhCommand;
import org.simpmc.simppay.commands.root.ViewHistoryCommand;
import org.simpmc.simppay.commands.root.admin.SimpPayAdminCommand;

public class CommandHandler {
    private final SPPlugin plugin;

    public CommandHandler(SPPlugin plugin) {
        this.plugin = plugin;
    }

    public void onLoad() {
        // Pure Bukkit/Paper command registration requires no onLoad NMS hooks
    }

    public void onEnable() {
        register("simppayadmin", new SimpPayAdminCommand());
        register("banking", new BankingCommand());
        register("napthenhanh", new NaptheNhanhCommand());
        register("napthe", new NaptheCommand());
        register("lichsunapthe", new ViewHistoryCommand());
    }

    public void onDisable() {
        // No NMS cleanup needed
    }

    private void register(String name, CommandExecutor executor) {
        PluginCommand command = plugin.getCommand(name);
        if (command == null) {
            plugin.getLogger().warning("Command '/" + name + "' is not declared in plugin.yml!");
            return;
        }
        command.setExecutor(executor);
        if (executor instanceof TabCompleter tabCompleter) {
            command.setTabCompleter(tabCompleter);
        }
    }
}
