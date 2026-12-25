package org.simpmc.simppay.util;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.SecurityConfig;
import org.simpmc.simppay.hook.AuthGuardHook;

import java.util.List;

/**
 * Protects high-risk admin commands (fakebank, fakecard, deleteplayer, migrateuuid, and optionally reconcile)
 * against cracked-server OP hijacking or leaked admin AuthMe passwords.
 */
public final class AdminSecurityGuard {
    private AdminSecurityGuard() {
    }

    /**
     * Checks whether {@code sender} is allowed to run a sensitive admin action.
     * Console (and non-Player senders like RCON) are always allowed.
     * In-game players must pass AuthGuard AND (when console-only lock is active) be listed
     * in {@code security-config.yml -> sensitive-admin-whitelist} by exact name or UUID.
     */
    public static boolean checkSensitiveAdmin(CommandSender sender, String actionName, String argsSummary, boolean isReconcile) {
        SecurityConfig cfg = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(SecurityConfig.class)
                : null;
        return checkSensitiveAdmin(sender, actionName, argsSummary, isReconcile, cfg);
    }

    public static boolean checkSensitiveAdmin(
            CommandSender sender,
            String actionName,
            String argsSummary,
            boolean isReconcile,
            SecurityConfig cfg
    ) {
        if (sender == null) {
            return false;
        }
        if (sender instanceof ConsoleCommandSender || !(sender instanceof Player player)) {
            auditAllowed(sender.getName(), actionName, argsSummary, cfg);
            return true;
        }

        // First: player MUST be authenticated via AuthMe/nLogin
        if (!AuthGuardHook.ensureAuthenticated(player)) {
            auditBlocked(player, actionName, argsSummary, "Chưa đăng nhập AuthMe/nLogin", cfg);
            return false;
        }

        boolean lockEnabled = cfg == null
                ? !isReconcile
                : (isReconcile ? cfg.consoleOnlyReconcile : cfg.consoleOnlySensitiveAdmin);

        if (lockEnabled && !isWhitelisted(player, cfg != null ? cfg.sensitiveAdminWhitelist : null)) {
            MessageUtil.sendMessage(player, "<color:#ff5555>TỪ CHỐI BẢO MẬT: Lệnh nhạy cảm <white>/simppayadmin " + actionName
                    + " <color:#ff5555>đang bị khóa chỉ chạy từ <yellow>Console <color:#ff5555>(hoặc admin trong <white>security-config.yml -> sensitive-admin-whitelist<color:#ff5555>)!");
            auditBlocked(player, actionName, argsSummary, "Không có trong sensitive-admin-whitelist", cfg);
            return false;
        }

        auditAllowed(player.getName() + " (" + player.getUniqueId() + ")", actionName, argsSummary, cfg);
        return true;
    }

    public static boolean isWhitelisted(Player player, List<String> whitelist) {
        if (player == null || whitelist == null || whitelist.isEmpty()) {
            return false;
        }
        String exactName = player.getName();
        String uuidStr = player.getUniqueId() != null ? player.getUniqueId().toString() : "";
        for (String entry : whitelist) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String trimmed = entry.trim();
            // Exact-case name match (critical on cracked servers where 'Admin' != 'admin') OR UUID match
            if (trimmed.equals(exactName) || (!uuidStr.isEmpty() && trimmed.equalsIgnoreCase(uuidStr))) {
                return true;
            }
        }
        return false;
    }

    private static void auditAllowed(String actor, String actionName, String argsSummary, SecurityConfig cfg) {
        SPPlugin plugin = SPPlugin.getInstance();
        String details = "Actor=" + actor + ", action=/simppayadmin " + actionName
                + (argsSummary != null && !argsSummary.isBlank() ? " " + argsSummary : "");
        if (plugin != null) {
            plugin.getLogger().info("[SimpPay-Security] Sensitive admin executed: " + details);
            if ((cfg == null || cfg.alertDiscordOnSensitiveAdmin) && plugin.getDiscordWebhookService() != null) {
                plugin.getDiscordWebhookService().sendAuditWarning("Lệnh Admin nhạy cảm vừa được chạy", details);
            }
        }
    }

    private static void auditBlocked(Player player, String actionName, String argsSummary, String reason, SecurityConfig cfg) {
        SPPlugin plugin = SPPlugin.getInstance();
        String ipHash = IpSecurityUtil.resolveTrackedIpHash(player);
        String details = "Actor=" + player.getName() + " (" + player.getUniqueId() + ")"
                + ", action=/simppayadmin " + actionName
                + (argsSummary != null && !argsSummary.isBlank() ? " " + argsSummary : "")
                + ", reason=" + reason
                + (ipHash != null ? ", ipHash=" + ipHash.substring(0, 12) + "..." : "");
        if (plugin != null) {
            plugin.getLogger().warning("[SimpPay-Security] BLOCKED sensitive admin attempt: " + details);
            if ((cfg == null || cfg.alertDiscordOnSensitiveAdmin) && plugin.getDiscordWebhookService() != null) {
                plugin.getDiscordWebhookService().sendAuditError("CẢNH BÁO: Chặn lệnh Admin nhạy cảm trái phép!", details);
            }
        }
    }
}
