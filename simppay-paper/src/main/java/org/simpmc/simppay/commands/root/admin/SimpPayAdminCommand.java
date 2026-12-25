package org.simpmc.simppay.commands.root.admin;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.commands.sub.admin.*;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class SimpPayAdminCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of(
            "reload",
            "stats",
            "reconcile",
            "export",
            "creator",
            "viewhistory",
            "lichsu",
            "deleteplayer",
            "reloadservermilestone",
            "reloadplayermilestone",
            "fakebank",
            "fakecard"
    );

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("simppay.admin")) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return true;
        }
        if (args.length == 0) {
            MessageUtil.sendMessage(sender, "<color:#E7EE88>Cách dùng: <white>/" + label
                    + " <reload|stats|reconcile|export|creator|viewhistory|deleteplayer|reloadservermilestone|reloadplayermilestone|fakebank|fakecard>");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                if (!checkPerm(sender, "simppay.admin.reload")) return true;
                ReloadCommand.execute(sender);
            }
            case "stats", "thongke" -> {
                if (!checkPerm(sender, "simppay.admin.stats")) return true;
                String mode = args.length >= 2 ? args[1] : null;
                StatsCommand.execute(sender, mode);
            }
            case "reconcile", "doisoat" -> {
                if (!checkPerm(sender, "simppay.admin.reconcile")) return true;
                if (args.length < 3) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " reconcile <refId|orderCode> <tên_người_chơi> [số_tiền_dự_kiến]");
                    return true;
                }
                long expectedAmount = 0L;
                if (args.length >= 4) {
                    try {
                        expectedAmount = Long.parseLong(args[3]);
                    } catch (NumberFormatException e) {
                        MessageUtil.sendMessage(sender, "<color:#ff0000>Số tiền dự kiến không hợp lệ!");
                        return true;
                    }
                }
                ReconcileCommand.execute(sender, args[1], args[2], expectedAmount);
            }
            case "export", "csv" -> {
                if (!checkPerm(sender, "simppay.admin.export")) return true;
                String[] rangeArgs = args.length >= 2 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];
                ExportCommand.execute(sender, rangeArgs);
            }
            case "creator", "affiliate" -> {
                if (!checkPerm(sender, "simppay.admin.creator")) return true;
                String filter = args.length >= 2 ? args[1] : null;
                CreatorStatsCommand.execute(sender, filter);
            }
            case "viewhistory", "lichsu", "lichsunap" -> {
                if (!checkPerm(sender, "simppay.admin.viewhistory")) return true;
                if (!(sender instanceof Player player)) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
                    return true;
                }
                String targetName = args.length >= 2 ? args[1] : null;
                ViewHistoryCommand.execute(player, targetName);
            }
            case "deleteplayer" -> {
                if (!checkPerm(sender, "simppay.admin.deleteplayer")) return true;
                if (args.length < 2) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " deleteplayer <tên>");
                    return true;
                }
                DeletePlayerCommand.execute(sender, args[1]);
            }
            case "reloadservermilestone" -> {
                if (!checkPerm(sender, "simppay.admin.reloadservermilestone")) return true;
                ReloadServerMilestoneCommand.execute(sender);
            }
            case "reloadplayermilestone" -> {
                if (!checkPerm(sender, "simppay.admin.reloadplayermilestone")) return true;
                if (args.length < 2) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " reloadplayermilestone <tên>");
                    return true;
                }
                ReloadPlayerMilestoneCommand.execute(sender, args[1]);
            }
            case "fakebank" -> {
                if (!checkPerm(sender, "simppay.admin.fakebank")) return true;
                if (!(sender instanceof Player player)) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
                    return true;
                }
                if (args.length < 2) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " fakebank <số tiền>");
                    return true;
                }
                long amount;
                try {
                    amount = Long.parseLong(args[1]);
                } catch (NumberFormatException e) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Số tiền không hợp lệ!");
                    return true;
                }
                FakeBankCommand.execute(player, amount);
            }
            case "fakecard" -> {
                if (!checkPerm(sender, "simppay.admin.fakecard")) return true;
                if (!(sender instanceof Player player)) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
                    return true;
                }
                if (args.length < 2 || (!"true".equalsIgnoreCase(args[1]) && !"false".equalsIgnoreCase(args[1]))) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " fakecard <true|false>");
                    return true;
                }
                FakeCardCommand.execute(player, Boolean.parseBoolean(args[1]));
            }
            default -> MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh phụ không hợp lệ: <white>" + args[0]);
        }
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("simppay.admin")) {
            return Collections.emptyList();
        }
        return suggest(args, onlinePlayerNames());
    }

    public static List<String> suggest(String[] args, List<String> playerNames) {
        if (args.length == 1) {
            return filterPrefix(SUBCOMMANDS, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            return switch (sub) {
                case "viewhistory", "lichsu", "lichsunap", "deleteplayer", "reloadplayermilestone" ->
                        filterPrefix(playerNames, args[1]);
                case "stats", "thongke" -> filterPrefix(List.of("dialog", "chat"), args[1]);
                case "export", "csv" -> filterPrefix(List.of("today", "week", "month", "all"), args[1]);
                case "creator", "affiliate" -> filterPrefix(List.of("all"), args[1]);
                case "fakebank" -> filterPrefix(List.of("10000", "50000", "100000"), args[1]);
                case "fakecard" -> filterPrefix(List.of("false", "true"), args[1]);
                default -> Collections.emptyList();
            };
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("reconcile".equals(sub) || "doisoat".equals(sub)) {
                return filterPrefix(playerNames, args[2]);
            }
        }
        return Collections.emptyList();
    }

    private static List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            names.add(p.getName());
        }
        return names;
    }

    private static List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return options.stream()
                .filter(opt -> opt.toLowerCase(Locale.ROOT).startsWith(lower))
                .toList();
    }

    private static boolean checkPerm(CommandSender sender, String permission) {
        if (!sender.hasPermission(permission)) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return false;
        }
        return true;
    }
}
