package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.service.UuidMigrationService;
import org.simpmc.simppay.service.database.PlayerService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.UUID;

/**
 * Admin migration command: {@code /simppayadmin migrateuuid <oldNameOrUuid> <newNameOrUuid>}
 * Moves all payment history, milestones, streak, bundle purchases, coupon usages, and pending rewards
 * from an old UUID to a new UUID (e.g., cracked -> premium FastLogin upgrade or username casing fix).
 */
public final class MigrateUuidCommand {
    private MigrateUuidCommand() {
    }

    public static void execute(CommandSender sender, String oldTarget, String newTarget) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getUuidMigrationService() == null || plugin.getDatabaseService() == null) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Plugin chưa sẵn sàng!");
            return;
        }
        MessageUtil.sendMessage(sender, "<yellow>Đang kiểm tra và di chuyển dữ liệu từ <white>" + oldTarget
                + " <yellow>sang <white>" + newTarget + "<yellow>...");

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            PlayerService playerService = plugin.getDatabaseService().getPlayerService();

            // 1. Resolve source profile strictly from SimpPay DB
            PlayerService.PlayerLookupResult oldLookup = playerService.findByNameOrUuid(oldTarget);
            if (oldLookup.ambiguous()) {
                sendAmbiguousMessage(sender, "nguồn", oldTarget, oldLookup);
                return;
            }
            if (oldLookup.player() == null) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>Không tìm thấy hồ sơ nguồn <white>" + oldTarget
                        + " <color:#ff5555>trong database SimpPay!");
                return;
            }
            UUID oldUuid = oldLookup.player().getUuid();

            // 2. Resolve destination UUID (direct UUID, online player, DB player, or known OfflinePlayer)
            UUID newUuid = null;
            String newName = null;
            try {
                newUuid = UUID.fromString(newTarget.trim());
                SPPlayer dbDest = playerService.findByUuid(newUuid);
                if (dbDest != null && dbDest.getName() != null) {
                    newName = dbDest.getName();
                } else {
                    Player onlineDest = Bukkit.getPlayer(newUuid);
                    if (onlineDest != null) {
                        newName = onlineDest.getName();
                    } else {
                        OfflinePlayer offDest = Bukkit.getOfflinePlayer(newUuid);
                        newName = offDest.getName() != null ? offDest.getName() : oldLookup.player().getName();
                    }
                }
            } catch (IllegalArgumentException ignored) {
                Player online = Bukkit.getPlayerExact(newTarget);
                if (online != null) {
                    newUuid = online.getUniqueId();
                    newName = online.getName();
                } else {
                    PlayerService.PlayerLookupResult newLookup = playerService.findByNameOrUuid(newTarget);
                    if (newLookup.ambiguous()) {
                        sendAmbiguousMessage(sender, "đích", newTarget, newLookup);
                        return;
                    }
                    if (newLookup.player() != null) {
                        newUuid = newLookup.player().getUuid();
                        newName = newLookup.player().getName();
                    } else {
                        OfflinePlayer offline = Bukkit.getOfflinePlayer(newTarget);
                        if (offline != null && offline.hasPlayedBefore() && offline.getUniqueId() != null) {
                            newUuid = offline.getUniqueId();
                            newName = offline.getName() != null ? offline.getName() : newTarget;
                        }
                    }
                }
            }

            if (newUuid == null) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>Không tìm thấy tài khoản đích <white>" + newTarget
                        + "<color:#ff5555>! Hãy để người chơi vào server bằng nick mới trước, hoặc truyền thẳng <yellow>UUID đích<color:#ff5555>.");
                return;
            }

            UuidMigrationService.MigrationReport report = plugin.getUuidMigrationService().migrate(oldUuid, newUuid, newName);
            if (!report.success()) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>Di chuyển thất bại: " + report.errorMessage());
                return;
            }

            // Refresh all caches & milestones for both UUIDs
            if (plugin.getBundleService() != null) {
                plugin.getBundleService().invalidatePlayerCache(oldUuid);
                plugin.getBundleService().invalidatePlayerCache(newUuid);
            }
            if (plugin.getCacheDataService() != null) {
                plugin.getCacheDataService().clearPlayerCache(oldUuid);
                plugin.getCacheDataService().refreshPlayerCache(newUuid);
                plugin.getCacheDataService().updateServerDataCache();
            }
            if (plugin.getMilestoneService() != null) {
                plugin.getMilestoneService().loadPlayerMilestone(newUuid);
            }

            String summary = "Actor=" + sender.getName()
                    + ", old=" + oldLookup.player().getName() + " (" + oldUuid + ")"
                    + " -> new=" + report.targetName() + " (" + newUuid + ")"
                    + ", bank=" + report.bankingPaymentsMoved()
                    + ", card=" + report.cardPaymentsMoved()
                    + ", streakMerged=" + report.streakMerged()
                    + ", data=" + report.playerDataMoved()
                    + ", coupons=" + report.couponUsagesMoved()
                    + ", bundles=" + report.bundlePurchasesMoved()
                    + ", pendingRewards=" + report.pendingRewardsMoved();

            plugin.getLogger().info("[SimpPay-Audit] UUID migration completed: " + summary);
            if (plugin.getDiscordWebhookService() != null) {
                plugin.getDiscordWebhookService().sendAuditWarning("Admin di chuyển dữ liệu UUID thành công", summary);
            }

            MessageUtil.sendMessage(sender, "<green><bold>✔ Di chuyển dữ liệu UUID thành công!</bold>");
            MessageUtil.sendMessage(sender, "<gray>Từ: <white>" + oldLookup.player().getName() + " <dark_gray>(" + oldUuid + ")");
            MessageUtil.sendMessage(sender, "<gray>Sang: <yellow>" + report.targetName() + " <dark_gray>(" + newUuid + ")");
            MessageUtil.sendMessage(sender, "<gray>Đã chuyển: <green>" + report.bankingPaymentsMoved() + " <gray>đơn Bank, <green>"
                    + report.cardPaymentsMoved() + " <gray>đơn Thẻ, <green>" + report.bundlePurchasesMoved() + " <gray>Gói nạp, <green>"
                    + report.couponUsagesMoved() + " <gray>Coupon, <green>" + report.pendingRewardsMoved() + " <gray>quà chờ nhận"
                    + (report.streakMerged() ? " <gray>+ <gold>đã gộp Streak" : "") + ".");
        });
    }

    private static void sendAmbiguousMessage(CommandSender sender, String role, String rawInput, PlayerService.PlayerLookupResult lookup) {
        MessageUtil.sendMessage(sender, "<color:#ff5555>CẢNH BÁO TRÙNG TÊN KHÁC HOA/THƯỜNG (" + role + "): Có "
                + lookup.candidates().size() + " tài khoản trùng với <white>" + rawInput
                + "<color:#ff5555>. Vui lòng gõ ĐÚNG hoa/thường hoặc dùng trực tiếp UUID:");
        for (SPPlayer candidate : lookup.candidates()) {
            MessageUtil.sendMessage(sender, "<gray> - <yellow>" + candidate.getName() + " <dark_gray>(" + candidate.getUuid() + ")");
        }
    }
}
