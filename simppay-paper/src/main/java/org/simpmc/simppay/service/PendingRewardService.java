package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.stmt.DeleteBuilder;
import com.j256.ormlite.stmt.UpdateBuilder;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.SecurityConfig;
import org.simpmc.simppay.database.entities.PendingReward;
import org.simpmc.simppay.hook.AuthGuardHook;
import org.simpmc.simppay.util.MessageUtil;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Durable, cross-server atomic reward delivery queue.
 * <p>
 * Critical for cracked servers ({@code online-mode=false}) running AuthMe/nLogin/OpeNLogin:
 * if a real-money payment completes while the player is offline or standing at the pre-login prompt
 * (where AuthMe's {@code protectInventoryBeforeLogin} would wipe granted items upon {@code /login}),
 * commands are durably saved into {@code pending_rewards} and delivered only once the player is
 * online AND authenticated (with atomic SQL {@code WHERE delivered = false} claim to prevent double delivery).
 */
public class PendingRewardService {
    private static final long DELIVERY_LOCK_TTL_MILLIS = 30_000L;
    private final Dao<PendingReward, UUID> pendingDao;
    private final Supplier<SecurityConfig> configSupplier;
    private final ConcurrentHashMap<UUID, Long> deliveringPlayers = new ConcurrentHashMap<>();

    public PendingRewardService(Dao<PendingReward, UUID> pendingDao) {
        this(pendingDao, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(SecurityConfig.class)
                : null);
    }

    public PendingRewardService(Dao<PendingReward, UUID> pendingDao, Supplier<SecurityConfig> configSupplier) {
        this.pendingDao = pendingDao;
        this.configSupplier = configSupplier;
    }

    /**
     * Generates a deterministic idempotent reward row ID per (paymentId, sourceType, commandIndex)
     * when paymentId is non-null, so duplicate settlement calls can never enqueue duplicate rewards.
     */
    public static UUID deterministicRewardId(UUID paymentId, String sourceType, int index) {
        if (paymentId == null) {
            return UUID.randomUUID();
        }
        String key = "pending:" + paymentId + ":" + (sourceType != null ? sourceType : "REWARD") + ":" + index;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Enqueues a list of already-placeholder-expanded (non-PAPI) commands into {@code pending_rewards}
     * idempotently. Returns the number of newly queued rows.
     */
    public int enqueueCommands(
            UUID paymentId,
            UUID playerUUID,
            String playerName,
            String sourceType,
            List<String> commands
    ) {
        if (pendingDao == null || playerUUID == null || commands == null || commands.isEmpty()) {
            return 0;
        }
        String safeSource = (sourceType != null && !sourceType.isBlank()) ? sourceType.trim() : "REWARD";
        if (safeSource.length() > 32) {
            safeSource = safeSource.substring(0, 32);
        }
        String safeName = (playerName != null && !playerName.isBlank()) ? playerName : playerUUID.toString();
        long now = System.currentTimeMillis();
        int inserted = 0;

        for (int i = 0; i < commands.size(); i++) {
            String raw = commands.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String cmd = raw.length() > 1024 ? raw.substring(0, 1024) : raw;
            UUID rowId = deterministicRewardId(paymentId, safeSource, i);
            try {
                if (pendingDao.idExists(rowId)) {
                    continue;
                }
                PendingReward row = new PendingReward(
                        rowId,
                        paymentId,
                        playerUUID,
                        safeName,
                        safeSource,
                        cmd,
                        now,
                        false,
                        0L
                );
                pendingDao.create(row);
                inserted++;
            } catch (SQLException e) {
                logError("Failed to persist pending reward row " + rowId + " for player=" + playerUUID + ": " + e.getMessage());
            }
        }
        if (inserted > 0) {
            refreshPendingCache(playerUUID);
        }
        return inserted;
    }

    /**
     * Main entry point for listeners/services awarding console commands after payment.
     * - If queuing is disabled -> executes immediately on global scheduler.
     * - If player is offline or unauthenticated (AuthMe/nLogin) -> durably queues in DB.
     * - If player is online & authenticated -> executes immediately (or checks free inventory slots if configured),
     *   falling back to durable DB queue if player disconnects before execution tick.
     */
    public void dispatchOrQueue(
            UUID paymentId,
            UUID playerUUID,
            String playerName,
            String sourceType,
            List<String> expandedCommands
    ) {
        if (playerUUID == null || expandedCommands == null || expandedCommands.isEmpty()) {
            return;
        }
        List<String> cleanCmds = expandedCommands.stream()
                .filter(c -> c != null && !c.isBlank())
                .toList();
        if (cleanCmds.isEmpty()) {
            return;
        }

        SecurityConfig cfg = configSupplier != null ? configSupplier.get() : null;
        boolean queueEnabled = cfg == null || cfg.queueCommandsWhenOfflineOrUnauthenticated;
        int minFreeSlots = cfg != null ? Math.max(0, cfg.pendingRewardMinFreeInventorySlots) : 0;

        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null) {
            if (queueEnabled) {
                enqueueCommands(paymentId, playerUUID, playerName, sourceType, cleanCmds);
            }
            return;
        }

        if (!queueEnabled) {
            dispatchLegacyImmediate(plugin, paymentId, playerUUID, playerName, sourceType, cleanCmds);
            return;
        }

        Player online = Bukkit.getPlayer(playerUUID);
        boolean readyNow = online != null && online.isOnline() && AuthGuardHook.isAuthenticated(online);

        if (!readyNow) {
            int queued = enqueueCommands(paymentId, playerUUID, playerName, sourceType, cleanCmds);
            if (queued > 0) {
                plugin.getLogger().info("[SimpPay-Audit] Queued " + queued + " pending reward command(s) ("
                        + sourceType + ") for offline/unauthenticated player=" + playerName + " (" + playerUUID + ").");
                if (online != null && online.isOnline()) {
                    // Player is connected but hasn't completed /login yet
                    notifyPendingCount(online, getPendingCount(playerUUID));
                }
            }
            return;
        }

        if (minFreeSlots > 0) {
            // Persist first, then trigger slot-checked atomic delivery so full inventory safely defers to /bank claim
            enqueueCommands(paymentId, playerUUID, playerName, sourceType, cleanCmds);
            tryDeliverForPlayer(online, false);
            return;
        }

        // Player is online & authenticated right now: dispatch on global scheduler with a final safety re-check
        plugin.getFoliaLib().getScheduler().runLater(t -> {
            Player live = Bukkit.getPlayer(playerUUID);
            if (live == null || !live.isOnline() || !AuthGuardHook.isAuthenticated(live)) {
                plugin.getFoliaLib().getScheduler().runAsync(asyncTask -> {
                    int queued = enqueueCommands(paymentId, playerUUID, playerName, sourceType, cleanCmds);
                    if (queued > 0) {
                        plugin.getLogger().info("[SimpPay-Audit] Player disconnected/unauthenticated before command tick; queued "
                                + queued + " reward(s) (" + sourceType + ") for " + playerName + " (" + playerUUID + ").");
                    }
                });
                return;
            }
            executeCommandsNow(plugin, paymentId, live, playerName, sourceType, cleanCmds);
        }, 1L);
    }

    /**
     * Schedules automatic pending reward delivery after join or AuthMe/nLogin authentication,
     * waiting {@code pending-reward-auto-deliver-delay-ticks} so auth plugins finish restoring inventory.
     */
    public void scheduleAutoDeliver(Player player) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || player == null || !player.isOnline()) {
            return;
        }
        SecurityConfig cfg = configSupplier != null ? configSupplier.get() : null;
        if (cfg != null && !cfg.autoDeliverPendingOnAuthLogin) {
            // Still notify player that they have claimable rewards via /bank claim
            UUID uuid = player.getUniqueId();
            plugin.getFoliaLib().getScheduler().runAsync(task -> {
                long count = getPendingCount(uuid);
                if (count > 0 && player.isOnline()) {
                    notifyPendingCount(player, count);
                }
            });
            return;
        }
        long delay = cfg != null ? Math.max(10L, cfg.pendingRewardAutoDeliverDelayTicks) : 40L;
        UUID uuid = player.getUniqueId();
        plugin.getFoliaLib().getScheduler().runLaterAsync(task -> {
            Player live = Bukkit.getPlayer(uuid);
            if (live == null || !live.isOnline() || !AuthGuardHook.isAuthenticated(live)) {
                return;
            }
            if (getPendingCount(uuid) > 0) {
                tryDeliverForPlayer(live, false);
            }
        }, delay);
    }

    /**
     * Attempts to deliver all pending rewards for an online, authenticated player.
     * Safe under concurrent calls (Join + AuthMe LoginEvent + manual /bank claim + multi-server MySQL)
     * via per-player in-flight lock + atomic conditional SQL {@code UPDATE ... WHERE delivered = false}.
     *
     * @param player         target online player
     * @param manualClaimCmd true when invoked explicitly via {@code /bank claim}
     */
    public void tryDeliverForPlayer(Player player, boolean manualClaimCmd) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || player == null || !player.isOnline()) {
            return;
        }
        if (!AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!tryAcquireDeliveryLock(uuid)) {
            if (manualClaimCmd) {
                MessageUtil.sendMessage(player, "<yellow>Hệ thống đang trao phần thưởng của bạn, vui lòng đợi trong giây lát...");
            }
            return;
        }

        SecurityConfig cfg = configSupplier != null ? configSupplier.get() : null;
        int minFreeSlots = cfg != null ? Math.max(0, cfg.pendingRewardMinFreeInventorySlots) : 0;

        // Check inventory space on player's entity thread (Folia-safe) before touching DB
        try {
            plugin.getFoliaLib().getScheduler().runAtEntity(player, entityTask -> {
            if (!player.isOnline() || !AuthGuardHook.isAuthenticated(player)) {
                deliveringPlayers.remove(uuid);
                return;
            }
            if (minFreeSlots > 0) {
                int freeSlots = countFreeInventorySlots(player);
                if (freeSlots < minFreeSlots) {
                    deliveringPlayers.remove(uuid);
                    plugin.getFoliaLib().getScheduler().runAsync(t -> {
                        long pendingCount = getPendingCount(uuid);
                        if (pendingCount > 0) {
                            String fullMsg = (cfg != null && cfg.pendingRewardFullInventoryMessage != null && !cfg.pendingRewardFullInventoryMessage.isBlank())
                                    ? cfg.pendingRewardFullInventoryMessage.replace("{slots}", String.valueOf(minFreeSlots))
                                    : "<color:#ffaa00>⚠ Túi đồ cần ít nhất <white>" + minFreeSlots + " <color:#ffaa00>ô trống! Hãy dọn túi rồi gõ <white>/bank claim<color:#ffaa00>.";
                            MessageUtil.sendMessage(uuid, fullMsg);
                        } else if (manualClaimCmd) {
                            MessageUtil.sendMessage(uuid, "<gray>Bạn hiện không có phần thưởng nào đang chờ nhận.");
                        }
                    });
                    return;
                }
            }

            // Query & atomically claim pending rewards off main thread
            try {
                plugin.getFoliaLib().getScheduler().runAsync(asyncTask -> {
                    boolean handoffToGlobal = false;
                    try {
                        List<PendingReward> claimed = claimAllPendingAtomically(uuid, System.currentTimeMillis());
                        if (claimed.isEmpty()) {
                            if (manualClaimCmd) {
                                MessageUtil.sendMessage(uuid, "<gray>Bạn hiện không có phần thưởng nào đang chờ nhận.");
                            }
                            return;
                        }
                        refreshPendingCache(uuid);
                        plugin.getFoliaLib().getScheduler().runNextTick(globalTask -> {
                            try {
                                Player live = Bukkit.getPlayer(uuid);
                                if (live == null || !live.isOnline() || !AuthGuardHook.isAuthenticated(live)) {
                                    // Player disconnected or became unauthenticated during the claim-to-tick window!
                                    // Roll back delivered=false so purchased items are NEVER lost.
                                    plugin.getFoliaLib().getScheduler().runAsync(rollbackTask -> {
                                        int rolledBack = unclaimRows(claimed);
                                        refreshPendingCache(uuid);
                                        plugin.getLogger().info("[SimpPay-Audit] Player " + uuid
                                                + " disconnected before pending reward tick; rolled back " + rolledBack + " reward(s).");
                                    });
                                    return;
                                }
                                String liveName = live.getName();
                                for (PendingReward row : claimed) {
                                    String cmd = row.getCommand()
                                            .replace("{player}", liveName);
                                    String parsed = parsePlaceholdersSafe(live, cmd);
                                    try {
                                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
                                    } catch (Exception ex) {
                                        plugin.getLogger().severe("[SimpPay-Audit] Pending reward command failed for id=" + row.getId()
                                                + ", player=" + liveName + ", cmd=\"" + parsed + "\": " + ex.getMessage());
                                        if (plugin.getDiscordWebhookService() != null) {
                                            plugin.getDiscordWebhookService().sendAuditError(
                                                    "Lỗi trao thưởng từ hàng đợi (PendingReward)",
                                                    "RewardID: `" + row.getId() + "`\nPlayer: `" + liveName + "` (`" + uuid + "`)\nSource: `"
                                                            + row.getSourceType() + "`\nCommand: `" + parsed + "`\nLỗi: `" + ex.getMessage() + "`"
                                            );
                                        }
                                    }
                                }
                                plugin.getLogger().info("[SimpPay-Audit] Delivered " + claimed.size()
                                        + " queued pending reward(s) to " + liveName + " (" + uuid + ").");
                                String deliveredMsg = (cfg != null && cfg.pendingRewardDeliveredMessage != null && !cfg.pendingRewardDeliveredMessage.isBlank())
                                        ? cfg.pendingRewardDeliveredMessage.replace("{count}", String.valueOf(claimed.size()))
                                        : "<green><bold>✔ Đã trao thành công <yellow>" + claimed.size() + " <green>phần thưởng nạp tiền đang chờ!";
                                MessageUtil.sendMessage(uuid, deliveredMsg);
                            } finally {
                                deliveringPlayers.remove(uuid);
                            }
                        });
                        handoffToGlobal = true;
                    } catch (Throwable t) {
                        logError("Error delivering pending rewards for " + uuid + ": " + t.getMessage());
                    } finally {
                        if (!handoffToGlobal) {
                            deliveringPlayers.remove(uuid);
                        }
                    }
                });
            } catch (Throwable t) {
                deliveringPlayers.remove(uuid);
                logError("Failed to schedule async pending reward delivery for " + uuid + ": " + t.getMessage());
            }
            });
        } catch (Throwable t) {
            deliveringPlayers.remove(uuid);
            logError("Failed to schedule entity pending reward check for " + uuid + ": " + t.getMessage());
        }
    }

    private boolean tryAcquireDeliveryLock(UUID uuid) {
        long now = System.currentTimeMillis();
        boolean[] acquired = new boolean[]{false};
        deliveringPlayers.compute(uuid, (k, existing) -> {
            if (existing == null || (now - existing) > DELIVERY_LOCK_TTL_MILLIS) {
                acquired[0] = true;
                return now;
            }
            return existing;
        });
        return acquired[0];
    }

    /**
     * Rolls back claimed rows to {@code delivered = false} if the player disconnects right before execution tick.
     */
    public int unclaimRows(List<PendingReward> rows) {
        if (pendingDao == null || rows == null || rows.isEmpty()) {
            return 0;
        }
        int rolledBack = 0;
        for (PendingReward row : rows) {
            if (row == null || row.getId() == null) {
                continue;
            }
            try {
                UpdateBuilder<PendingReward, UUID> ub = pendingDao.updateBuilder();
                ub.updateColumnValue("delivered", false);
                ub.updateColumnValue("delivered_at", 0L);
                ub.where().eq("id", row.getId()).and().eq("delivered", true);
                rolledBack += ub.update();
            } catch (SQLException e) {
                logError("Failed to rollback pending reward " + row.getId() + ": " + e.getMessage());
            }
        }
        return rolledBack;
    }

    /**
     * Atomically claims all undelivered rows for {@code playerUUID} using conditional SQL
     * {@code UPDATE pending_rewards SET delivered = true, delivered_at = ? WHERE id = ? AND delivered = false}.
     * Only rows where {@code updatedRows == 1} are returned — guarantees cross-server at-most-once delivery!
     */
    public List<PendingReward> claimAllPendingAtomically(UUID playerUUID, long deliveredAtMillis) {
        if (pendingDao == null || playerUUID == null) {
            return Collections.emptyList();
        }
        try {
            List<PendingReward> candidates = pendingDao.queryBuilder()
                    .orderBy("created_at", true)
                    .where()
                    .eq("player_uuid", playerUUID).and()
                    .eq("delivered", false)
                    .query();
            if (candidates.isEmpty()) {
                return Collections.emptyList();
            }
            List<PendingReward> claimed = new ArrayList<>();
            for (PendingReward row : candidates) {
                UpdateBuilder<PendingReward, UUID> ub = pendingDao.updateBuilder();
                ub.updateColumnValue("delivered", true);
                ub.updateColumnValue("delivered_at", deliveredAtMillis);
                ub.where().eq("id", row.getId()).and().eq("delivered", false);
                int updated = ub.update();
                if (updated == 1) {
                    row.setDelivered(true);
                    row.setDeliveredAt(deliveredAtMillis);
                    claimed.add(row);
                }
            }
            return claimed;
        } catch (SQLException e) {
            logError("Failed to claim pending rewards for " + playerUUID + ": " + e.getMessage());
            return Collections.emptyList();
        }
    }

    public long getPendingCount(UUID playerUUID) {
        if (pendingDao == null || playerUUID == null) {
            return 0L;
        }
        try {
            return pendingDao.queryBuilder().where()
                    .eq("player_uuid", playerUUID).and()
                    .eq("delivered", false)
                    .countOf();
        } catch (SQLException e) {
            return 0L;
        }
    }

    public int deleteAllForPlayer(UUID playerUUID) {
        if (pendingDao == null || playerUUID == null) {
            return 0;
        }
        try {
            DeleteBuilder<PendingReward, UUID> db = pendingDao.deleteBuilder();
            db.where().eq("player_uuid", playerUUID);
            int deleted = db.delete();
            refreshPendingCache(playerUUID);
            return deleted;
        } catch (SQLException e) {
            logError("Failed to delete pending rewards for " + playerUUID + ": " + e.getMessage());
            return 0;
        }
    }

    private void refreshPendingCache(UUID playerUUID) {
        if (playerUUID == null) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getCacheDataService() != null) {
            long count = getPendingCount(playerUUID);
            plugin.getCacheDataService().getPlayerPendingRewards().compute(playerUUID, (k, v) -> {
                if (v == null) {
                    return new java.util.concurrent.atomic.AtomicLong(count);
                }
                v.set(count);
                return v;
            });
        }
    }

    public static int countFreeInventorySlots(Player player) {
        if (player == null || player.getInventory() == null) {
            return 0;
        }
        int free = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item == null || item.getType().isAir()) {
                free++;
            }
        }
        return free;
    }

    private void notifyPendingCount(Player player, long count) {
        if (player == null || count <= 0) {
            return;
        }
        SecurityConfig cfg = configSupplier != null ? configSupplier.get() : null;
        String template = (cfg != null && cfg.pendingRewardNotifyMessage != null && !cfg.pendingRewardNotifyMessage.isBlank())
                ? cfg.pendingRewardNotifyMessage
                : "<gold><bold>🎁 Bạn có <yellow>{count} <gold>phần thưởng nạp tiền đang chờ nhận! <gray>(Gõ <white>/bank claim <gray>sau khi đăng nhập)";
        MessageUtil.sendMessage(player, template.replace("{count}", String.valueOf(count)));
    }

    private void dispatchLegacyImmediate(
            SPPlugin plugin,
            UUID paymentId,
            UUID playerUUID,
            String playerName,
            String sourceType,
            List<String> commands
    ) {
        plugin.getFoliaLib().getScheduler().runLater(t -> {
            OfflinePlayer target = Bukkit.getPlayer(playerUUID);
            if (target == null) {
                target = Bukkit.getOfflinePlayer(playerUUID);
            }
            executeCommandsNow(plugin, paymentId, target, playerName, sourceType, commands);
        }, 1L);
    }

    private void executeCommandsNow(
            SPPlugin plugin,
            UUID paymentId,
            OfflinePlayer target,
            String playerName,
            String sourceType,
            List<String> commands
    ) {
        String liveName = (target != null && target.getName() != null && !target.getName().isBlank())
                ? target.getName()
                : (playerName != null ? playerName : "");
        for (String cmd : commands) {
            String expanded = cmd.replace("{player}", liveName);
            String parsed = parsePlaceholdersSafe(target, expanded);
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
            } catch (Exception ex) {
                plugin.getLogger().severe("[SimpPay-Audit] Command failed (" + sourceType + ") for payment=" + paymentId
                        + ", player=" + liveName + ", cmd=\"" + parsed + "\": " + ex.getMessage());
                if (plugin.getDiscordWebhookService() != null) {
                    plugin.getDiscordWebhookService().sendAuditError(
                            "Lỗi chạy lệnh thưởng sau nạp (" + sourceType + ")",
                            "Payment: `" + paymentId + "`\nPlayer: `" + liveName + "`\nCommand: `" + parsed + "`\nLỗi: `" + ex.getMessage() + "`"
                    );
                }
            }
        }
    }

    private static String parsePlaceholdersSafe(OfflinePlayer target, String command) {
        try {
            if (Bukkit.getPluginManager() != null && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                return PlaceholderAPI.setPlaceholders(target, command);
            }
        } catch (Throwable ignored) {
        }
        String name = (target != null && target.getName() != null) ? target.getName() : "";
        return command.replace("%player_name%", name);
    }

    private static void logError(String msg) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().severe("[SimpPay-Audit] " + msg);
        } else {
            System.err.println("[SimpPay-Audit] " + msg);
        }
    }
}
