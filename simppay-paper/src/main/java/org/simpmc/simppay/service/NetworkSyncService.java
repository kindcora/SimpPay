package org.simpmc.simppay.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.stmt.DeleteBuilder;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.NetworkSyncConfig;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.database.entities.DistributedSessionLock;
import org.simpmc.simppay.network.RespRedisClient;
import org.simpmc.simppay.util.MessageUtil;

import com.j256.ormlite.stmt.UpdateBuilder;
import org.simpmc.simppay.database.entities.NetworkCounter;

import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Multi-server synchronization service for Velocity / BungeeCord networks:
 * <ul>
 *   <li>Distributed banking session locks across sub-servers (Redis {@code SET NX EX} or MySQL {@code active_payment_locks})</li>
 *   <li>Globally unique monotonic order IDs across sub-servers (Redis atomic Lua or MySQL CAS {@code network_counters})</li>
 *   <li>Real-time Redis Pub/Sub cross-server deposit broadcasts and cache/milestone invalidation</li>
 * </ul>
 */
public class NetworkSyncService {
    private static final String REDIS_LOCK_PREFIX = "simppay:lock:bank:";
    private static final String REDIS_ORDER_ID_KEY = "simppay:order_id";
    private static final String DB_ORDER_ID_KEY = "global_order_id";

    public record LockResult(boolean acquired, String ownerServerId) {
        public static LockResult ok(String serverId) {
            return new LockResult(true, serverId);
        }

        public static LockResult heldByOther(String ownerServerId) {
            return new LockResult(false, ownerServerId != null ? ownerServerId : "unknown");
        }
    }

    private final Dao<DistributedSessionLock, UUID> lockDao;
    private final Dao<NetworkCounter, String> counterDao;
    private final Supplier<NetworkSyncConfig> configSupplier;
    private final ConcurrentHashMap<UUID, UUID> localHeldLocks = new ConcurrentHashMap<>();
    private final AtomicBoolean subscriberRunning = new AtomicBoolean(false);
    private volatile RespRedisClient redisClient;
    private volatile Thread subscriberThread;

    public NetworkSyncService(Dao<DistributedSessionLock, UUID> lockDao, Dao<NetworkCounter, String> counterDao) {
        this(lockDao, counterDao, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(NetworkSyncConfig.class)
                : null);
    }

    public NetworkSyncService(Dao<DistributedSessionLock, UUID> lockDao, Supplier<NetworkSyncConfig> configSupplier) {
        this(lockDao, null, configSupplier);
    }

    public NetworkSyncService(
            Dao<DistributedSessionLock, UUID> lockDao,
            Dao<NetworkCounter, String> counterDao,
            Supplier<NetworkSyncConfig> configSupplier
    ) {
        this.lockDao = lockDao;
        this.counterDao = counterDao;
        this.configSupplier = configSupplier;
    }

    /**
     * Allocates a globally unique, strictly monotonic order ID across all proxy sub-servers
     * when multi-server sync is enabled. Returns {@code -1L} when disabled (caller uses local counter).
     */
    public long nextDistributedOrderId(long localFloor) {
        NetworkSyncConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled) {
            return -1L;
        }
        long floor = Math.max(0L, localFloor);

        if (cfg.isRedisMode() && redisClient != null) {
            try {
                long id = redisClient.incrementAtLeast(REDIS_ORDER_ID_KEY, floor);
                if (id > 0L) {
                    return id;
                }
            } catch (Exception e) {
                logWarning("[SimpPay-NetworkSync] Redis order ID counter failed (" + e.getMessage() + "), falling back to DB sequence.");
            }
        }

        if (counterDao == null) {
            return -1L;
        }
        for (int attempt = 0; attempt < 64; attempt++) {
            try {
                NetworkCounter existing = counterDao.queryForId(DB_ORDER_ID_KEY);
                if (existing == null) {
                    long seedNext = floor + 1L;
                    try {
                        counterDao.create(new NetworkCounter(DB_ORDER_ID_KEY, seedNext));
                        return seedNext;
                    } catch (SQLException race) {
                        // Another server inserted the initial row concurrently -> retry CAS loop
                        continue;
                    }
                }
                long prev = existing.getCounterValue();
                long next = Math.max(prev, floor) + 1L;
                UpdateBuilder<NetworkCounter, String> ub = counterDao.updateBuilder();
                ub.updateColumnValue("counter_value", next);
                ub.where().eq("counter_key", DB_ORDER_ID_KEY).and().eq("counter_value", prev);
                int updated = ub.update();
                if (updated == 1) {
                    return next;
                }
            } catch (SQLException e) {
                logWarning("[SimpPay-NetworkSync] DB order ID sequence error (attempt " + attempt + "): " + e.getMessage());
            }
            if (attempt >= 2) {
                try {
                    Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextInt(1, Math.min(12, attempt + 2)));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return -1L;
    }

    public synchronized void start() {
        NetworkSyncConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled) {
            return;
        }
        if (cfg.isRedisMode()) {
            redisClient = new RespRedisClient(
                    cfg.redisHost,
                    cfg.redisPort,
                    cfg.redisUsername,
                    cfg.redisPassword,
                    cfg.redisDatabase,
                    cfg.redisTimeoutMs
            );
            String channel = (cfg.redisChannel != null && !cfg.redisChannel.isBlank())
                    ? cfg.redisChannel.trim()
                    : "simppay:events";
            subscriberRunning.set(true);
            subscriberThread = redisClient.startSubscriber(
                    channel,
                    this::handleIncomingEvent,
                    err -> logWarning("[SimpPay-NetworkSync] " + err),
                    subscriberRunning
            );
            logInfo("[SimpPay-NetworkSync] Started in REDIS mode (serverId=" + getServerId(cfg) + ", channel=" + channel + ")");
        } else {
            logInfo("[SimpPay-NetworkSync] Started in MYSQL distributed-lock mode (serverId=" + getServerId(cfg) + ")");
        }
    }

    public synchronized void reload() {
        stopSubscriberOnly();
        start();
    }

    public synchronized void shutdown() {
        // Release all distributed locks still owned by this server node
        for (var entry : localHeldLocks.entrySet()) {
            releaseBankingLock(entry.getKey(), entry.getValue());
        }
        localHeldLocks.clear();
        stopSubscriberOnly();
    }

    private void stopSubscriberOnly() {
        subscriberRunning.set(false);
        RespRedisClient client = redisClient;
        if (client != null) {
            client.closeSubscriber();
        }
        Thread t = subscriberThread;
        if (t != null) {
            t.interrupt();
        }
        subscriberThread = null;
        redisClient = null;
    }

    public boolean isEnabled() {
        NetworkSyncConfig cfg = configSupplier.get();
        return cfg != null && cfg.enabled;
    }

    public LockResult tryAcquireBankingLock(UUID playerUUID, UUID paymentID) {
        return tryAcquireBankingLock(playerUUID, paymentID, System.currentTimeMillis());
    }

    public LockResult tryAcquireBankingLock(UUID playerUUID, UUID paymentID, long nowMillis) {
        NetworkSyncConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled || playerUUID == null || paymentID == null) {
            return LockResult.ok(getServerId(cfg));
        }

        String serverId = getServerId(cfg);
        long ttlSeconds = Math.max(60L, cfg.sessionLockTtlSeconds);
        String lockToken = serverId + ":" + paymentID;

        if (cfg.isRedisMode() && redisClient != null) {
            String key = REDIS_LOCK_PREFIX + playerUUID;
            try {
                boolean ok = redisClient.setIfAbsent(key, lockToken, ttlSeconds);
                if (ok) {
                    localHeldLocks.put(playerUUID, paymentID);
                    return LockResult.ok(serverId);
                }
                String existing = redisClient.get(key);
                if (existing != null && existing.equals(lockToken)) {
                    localHeldLocks.put(playerUUID, paymentID);
                    return LockResult.ok(serverId);
                }
                String owner = parseOwnerServer(existing);
                return LockResult.heldByOther(owner);
            } catch (Exception e) {
                logWarning("[SimpPay-NetworkSync] Redis lock unavailable (" + e.getMessage() + "), falling back to DB lock.");
            }
        }

        // DB-backed distributed lock (MySQL / H2)
        if (lockDao == null) {
            return LockResult.ok(serverId);
        }
        try {
            // Remove expired lock for this player if stale
            DistributedSessionLock existing = lockDao.queryForId(playerUUID);
            if (existing != null) {
                if (existing.getExpiresAt() <= nowMillis) {
                    DeleteBuilder<DistributedSessionLock, UUID> del = lockDao.deleteBuilder();
                    del.where().eq("player_uuid", playerUUID).and().le("expires_at", nowMillis);
                    del.delete();
                } else if (paymentID.equals(existing.getPaymentId())) {
                    localHeldLocks.put(playerUUID, paymentID);
                    return LockResult.ok(serverId);
                } else {
                    return LockResult.heldByOther(existing.getServerId());
                }
            }

            DistributedSessionLock lock = new DistributedSessionLock(
                    playerUUID,
                    paymentID,
                    serverId,
                    nowMillis + (ttlSeconds * 1000L)
            );
            lockDao.create(lock);
            localHeldLocks.put(playerUUID, paymentID);
            return LockResult.ok(serverId);
        } catch (SQLException e) {
            // Primary-key race: another server acquired the lock at the same instant
            try {
                DistributedSessionLock winner = lockDao.queryForId(playerUUID);
                if (winner != null && winner.getExpiresAt() > nowMillis) {
                    return LockResult.heldByOther(winner.getServerId());
                }
            } catch (SQLException ignored) {
            }
            logWarning("[SimpPay-NetworkSync] DB lock error for " + playerUUID + ": " + e.getMessage());
            // Fail open only if DB threw non-constraint error? Better: if winner not found, fail safe by allowing local lock
            return LockResult.ok(serverId);
        }
    }

    public void releaseBankingLock(UUID playerUUID, UUID paymentID) {
        if (playerUUID == null) {
            return;
        }
        if (paymentID != null) {
            localHeldLocks.remove(playerUUID, paymentID);
        } else {
            localHeldLocks.remove(playerUUID);
        }
        NetworkSyncConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled) {
            return;
        }
        String serverId = getServerId(cfg);

        if (cfg.isRedisMode() && redisClient != null && paymentID != null) {
            try {
                redisClient.deleteIfEquals(REDIS_LOCK_PREFIX + playerUUID, serverId + ":" + paymentID);
            } catch (Exception e) {
                logWarning("[SimpPay-NetworkSync] Redis lock release failed: " + e.getMessage());
            }
        }

        if (lockDao != null) {
            try {
                if (paymentID != null) {
                    DeleteBuilder<DistributedSessionLock, UUID> del = lockDao.deleteBuilder();
                    del.where().eq("player_uuid", playerUUID).and().eq("payment_id", paymentID);
                    del.delete();
                } else {
                    lockDao.deleteById(playerUUID);
                }
            } catch (SQLException e) {
                logWarning("[SimpPay-NetworkSync] DB lock release failed: " + e.getMessage());
            }
        }
    }

    public void publishPaymentSuccess(UUID paymentID, UUID playerUUID, String playerName, PaymentType type, double amountVnd, long coins) {
        NetworkSyncConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled || !cfg.isRedisMode() || redisClient == null) {
            return;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("event", "PAYMENT_SUCCESS");
        payload.addProperty("serverId", getServerId(cfg));
        payload.addProperty("paymentId", paymentID != null ? paymentID.toString() : "");
        payload.addProperty("playerUUID", playerUUID != null ? playerUUID.toString() : "");
        payload.addProperty("playerName", playerName != null ? playerName : "Unknown");
        payload.addProperty("paymentType", type != null ? type.name() : "BANKING");
        payload.addProperty("amountVnd", amountVnd);
        payload.addProperty("coins", coins);
        payload.addProperty("timestamp", System.currentTimeMillis());

        String channel = (cfg.redisChannel != null && !cfg.redisChannel.isBlank())
                ? cfg.redisChannel.trim()
                : "simppay:events";
        try {
            redisClient.publish(channel, payload.toString());
        } catch (Exception e) {
            logWarning("[SimpPay-NetworkSync] Failed to publish payment event to Redis: " + e.getMessage());
        }
    }

    public void handleIncomingEvent(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return;
        }
        NetworkSyncConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled) {
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(rawJson).getAsJsonObject();
            String eventType = obj.has("event") ? obj.get("event").getAsString() : "";
            if (!"PAYMENT_SUCCESS".equals(eventType)) {
                return;
            }
            String originServer = obj.has("serverId") ? obj.get("serverId").getAsString() : "";
            if (getServerId(cfg).equalsIgnoreCase(originServer)) {
                return; // Ignore our own echo
            }

            String playerName = obj.has("playerName") ? obj.get("playerName").getAsString() : "Unknown";
            String playerUuidStr = obj.has("playerUUID") ? obj.get("playerUUID").getAsString() : "";
            String paymentType = obj.has("paymentType") ? obj.get("paymentType").getAsString() : "BANKING";
            double amountVnd = obj.has("amountVnd") ? obj.get("amountVnd").getAsDouble() : 0.0;
            long coins = obj.has("coins") ? obj.get("coins").getAsLong() : 0L;

            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin == null) {
                return;
            }

            if (cfg.syncMilestonesAndCache) {
                plugin.getFoliaLib().getScheduler().runLaterAsync(task -> {
                    if (plugin.getCacheDataService() != null) {
                        plugin.getCacheDataService().updateServerDataCache();
                        try {
                            if (!playerUuidStr.isBlank()) {
                                plugin.getCacheDataService().refreshPlayerCache(UUID.fromString(playerUuidStr));
                            }
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    if (plugin.getMilestoneService() != null) {
                        plugin.getMilestoneService().loadAllMilestones();
                    }
                }, 20L);
            }

            if (cfg.broadcastDeposits && cfg.broadcastMessage != null && !cfg.broadcastMessage.isBlank()) {
                long rounded = Math.round(amountVnd);
                String formatted = cfg.broadcastMessage
                        .replace("{player}", playerName)
                        .replace("{amount}", String.valueOf(rounded))
                        .replace("{amount_formatted}", String.format("%,d", rounded))
                        .replace("{coins}", String.format("%,d", coins))
                        .replace("{server}", originServer)
                        .replace("{type}", paymentType);
                Component comp = MessageUtil.getComponentParsed(formatted, null);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.sendMessage(comp);
                }
            }
        } catch (Exception e) {
            logWarning("[SimpPay-NetworkSync] Failed to handle incoming Redis event: " + e.getMessage());
        }
    }

    private static String getServerId(NetworkSyncConfig cfg) {
        return (cfg != null && cfg.serverId != null && !cfg.serverId.isBlank()) ? cfg.serverId.trim() : "default";
    }

    private static String parseOwnerServer(String lockToken) {
        if (lockToken == null || lockToken.isBlank()) {
            return "unknown";
        }
        int sep = lockToken.indexOf(':');
        return sep > 0 ? lockToken.substring(0, sep) : lockToken;
    }

    private static void logInfo(String msg) {
        SPPlugin p = SPPlugin.getInstance();
        if (p != null) {
            p.getLogger().info(msg);
        }
    }

    private static void logWarning(String msg) {
        SPPlugin p = SPPlugin.getInstance();
        if (p != null) {
            p.getLogger().warning(msg);
        }
    }
}
