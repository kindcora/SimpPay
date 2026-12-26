package org.simpmc.simppay.commands.root.admin;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.commands.sub.admin.*;
import org.simpmc.simppay.hook.AuthGuardHook;
import org.simpmc.simppay.util.AdminSecurityGuard;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class SimpPayAdminCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of(
            "help",
            "reload",
            "stats",
            "reconcile",
            "export",
            "creator",
            "migrateuuid",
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
        // Cracked-server protection: block unauthenticated players from EVERY admin command
        if (sender instanceof Player playerSender && !AuthGuardHook.ensureAuthenticated(playerSender)) {
            return true;
        }
        if (args.length == 0) {
            org.simpmc.simppay.util.HelpFormatter.sendAdminHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help", "?", "huongdan" -> org.simpmc.simppay.util.HelpFormatter.sendAdminHelp(sender, label);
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
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " reconcile <refId|orderCode> <tên_hoặc_uuid> [số_tiền_dự_kiến]");
                    return true;
                }
                if (!AdminSecurityGuard.checkSensitiveAdmin(sender, "reconcile", args[1] + " " + args[2], true)) {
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
            case "migrateuuid", "chuyenuuid" -> {
                if (!checkPerm(sender, "simppay.admin.migrateuuid")) return true;
                if (args.length < 3) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " migrateuuid <tên_hoặc_uuid_cũ> <tên_hoặc_uuid_mới>");
                    return true;
                }
                if (!AdminSecurityGuard.checkSensitiveAdmin(sender, "migrateuuid", args[1] + " -> " + args[2], false)) {
                    return true;
                }
                MigrateUuidCommand.execute(sender, args[1], args[2]);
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
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " deleteplayer <tên_hoặc_uuid>");
                    return true;
                }
                if (!AdminSecurityGuard.checkSensitiveAdmin(sender, "deleteplayer", args[1], false)) {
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
                if (args.length < 2) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " fakebank <số tiền> [tên_người_chơi]");
                    return true;
                }
                long amount;
                try {
                    amount = Long.parseLong(args[1]);
                } catch (NumberFormatException e) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Số tiền không hợp lệ!");
                    return true;
                }
                String targetArg = args.length >= 3 ? args[2] : null;
                if (!AdminSecurityGuard.checkSensitiveAdmin(sender, "fakebank", amount + (targetArg != null ? " " + targetArg : ""), false)) {
                    return true;
                }
                if (targetArg != null && !targetArg.isBlank()) {
                    FakeBankCommand.execute(sender, targetArg, amount);
                } else if (sender instanceof Player player) {
                    FakeBankCommand.execute(player, amount);
                } else {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Từ Console hãy truyền tên người chơi: <white>/" + label + " fakebank <số tiền> <tên_người_chơi>");
                }
            }
            case "fakecard" -> {
                if (!checkPerm(sender, "simppay.admin.fakecard")) return true;
                if (args.length < 2 || (!"true".equalsIgnoreCase(args[1]) && !"false".equalsIgnoreCase(args[1]))) {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Cách dùng: <white>/" + label + " fakecard <true|false> [tên_người_chơi]");
                    return true;
                }
                boolean wrongPrice = Boolean.parseBoolean(args[1]);
                String targetArg = args.length >= 3 ? args[2] : null;
                if (!AdminSecurityGuard.checkSensitiveAdmin(sender, "fakecard", wrongPrice + (targetArg != null ? " " + targetArg : ""), false)) {
                    return true;
                }
                if (targetArg != null && !targetArg.isBlank()) {
                    FakeCardCommand.execute(sender, targetArg, wrongPrice);
                } else if (sender instanceof Player player) {
                    FakeCardCommand.execute(player, wrongPrice);
                } else {
                    MessageUtil.sendMessage(sender, "<color:#ff0000>Từ Console hãy truyền tên người chơi: <white>/" + label + " fakecard <true|false> <tên_người_chơi>");
                }
            }
            default -> MessageUtil.sendMessage(sender, "<color:#ff5555>Lệnh phụ không hợp lệ: <white>"
                    + MessageUtil.escapeUserInput(args[0])
                    + " <gray>(Dùng <click:run_command:'/" + label + " help'><yellow>/" + label + " help</yellow></click> <gray>để xem danh sách lệnh)");
        }
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("simppay.admin")) {
            return Collections.emptyList();
        }
        if (sender instanceof Player player && !AuthGuardHook.isAuthenticated(player)) {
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
                case "viewhistory", "lichsu", "lichsunap", "deleteplayer", "reloadplayermilestone", "migrateuuid", "chuyenuuid" ->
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
            if ("reconcile".equals(sub) || "doisoat".equals(sub)
                    || "migrateuuid".equals(sub) || "chuyenuuid".equals(sub)
                    || "fakebank".equals(sub) || "fakecard".equals(sub)) {
                return filterPrefix(playerNames, args[2]);
            }
        }
        return Collections.emptyList();
    }

    private static List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    private static List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return options.stream()
                .filter(opt -> opt.toLowerCase(Locale.ROOT).startsWith(lower))
                .toList();
    }

    private static boolean checkPerm(CommandSender sender, String perm) {
        if (!sender.hasPermission(perm)) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return false;
        }
        return true;
    }
}
