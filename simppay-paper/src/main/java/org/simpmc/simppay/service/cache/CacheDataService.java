package org.simpmc.simppay.service.cache;

import com.tcoded.folialib.wrapper.task.WrappedTask;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.service.database.PaymentLogService;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

// TODO: Rewrite this class to use a more efficient data structure, use generics stuff thingy, or libraries
@Getter
public class CacheDataService {

    private static CacheDataService instance;
    private final ConcurrentLinkedQueue<UUID> playerQueue = new ConcurrentLinkedQueue<>();
    private final Set<UUID> queuedPlayers = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, AtomicLong> playerTotalValue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> playerDailyTotalValue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> playerWeeklyTotalValue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> playerMonthlyTotalValue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> playerYearlyTotalValue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> playerStreakValue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> playerPendingRewards = new ConcurrentHashMap<>();
    private final AtomicLong serverTotalValue = new AtomicLong(0);
    private final AtomicLong serverDailyTotalValue = new AtomicLong(0);
    private final AtomicLong serverWeeklyTotalValue = new AtomicLong(0);
    private final AtomicLong serverMonthlyTotalValue = new AtomicLong(0);
    private final AtomicLong serverYearlyTotalValue = new AtomicLong(0);
    private final AtomicLong cardTotalValue = new AtomicLong(0);
    private final AtomicLong bankTotalValue = new AtomicLong(0);
    private final WrappedTask queueTask;

    private CacheDataService() {
        this.queueTask = SPPlugin.getInstance().getFoliaLib().getScheduler().runTimerAsync(this::processQueue, 1L, 20L);
        // Player cache are updated once when player first join
        // and then on PaymentSuccessEvent given there is a player

        // Server cache are updated once when server start
        // and then on PaymentSuccessEvent
    }

    public static synchronized CacheDataService getInstance() {
        if (instance == null) {
            instance = new CacheDataService();
        }
        return instance;
    }

    public static synchronized void shutdown() {
        if (instance != null) {
            if (instance.queueTask != null) {
                instance.queueTask.cancel();
            }
            instance.clearAllCache();
            instance = null;
        }
    }

    public void clearAllCache() {
        playerQueue.clear();
        queuedPlayers.clear();
        playerTotalValue.clear();
        playerDailyTotalValue.clear();
        playerWeeklyTotalValue.clear();
        playerMonthlyTotalValue.clear();
        playerYearlyTotalValue.clear();
        playerStreakValue.clear();
        playerPendingRewards.clear();
        serverTotalValue.set(0);
        serverDailyTotalValue.set(0);
        serverWeeklyTotalValue.set(0);
        serverMonthlyTotalValue.set(0);
        serverYearlyTotalValue.set(0);
        cardTotalValue.set(0);
        bankTotalValue.set(0);
    }

    public void clearPlayerCache(UUID playerUUID) {
        if (playerUUID == null) {
            return;
        }
        queuedPlayers.remove(playerUUID);
        playerTotalValue.remove(playerUUID);
        playerDailyTotalValue.remove(playerUUID);
        playerWeeklyTotalValue.remove(playerUUID);
        playerMonthlyTotalValue.remove(playerUUID);
        playerYearlyTotalValue.remove(playerUUID);
        playerStreakValue.remove(playerUUID);
        playerPendingRewards.remove(playerUUID);
    }

    // Process queue concurrently without duplicates
    public void addPlayerToQueue(UUID playerUUID) {
        if (playerUUID == null) {
            return;
        }
        if (queuedPlayers.add(playerUUID)) {
            playerQueue.add(playerUUID);
        }
    }

    public void processQueue() {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getDatabaseService() == null) {
            return;
        }
        int maxBatch = playerQueue.size();
        for (int i = 0; i < maxBatch; i++) {
            UUID playerUUID = playerQueue.poll();
            if (playerUUID == null) {
                break;
            }
            queuedPlayers.remove(playerUUID);
            refreshPlayerCache(playerUUID);
        }
    }

    public void refreshPlayerCache(UUID playerUUID) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (playerUUID == null || plugin == null || plugin.getDatabaseService() == null) {
            return;
        }
        int streak = plugin.getDatabaseService().getStreakService() != null
                ? plugin.getDatabaseService().getStreakService().getEffectiveStreak(playerUUID)
                : 0;
        setPlayerCachedAmount(playerStreakValue, playerUUID, streak);
        long pendingCount = plugin.getPendingRewardService() != null
                ? plugin.getPendingRewardService().getPendingCount(playerUUID)
                : 0L;
        setPlayerCachedAmount(playerPendingRewards, playerUUID, pendingCount);

        SPPlayer player = plugin.getDatabaseService().getPlayerService().findByUuid(playerUUID);
        if (player == null) {
            // Avoid infinite spin for unknown/offline UUIDs; cache 0 so placeholders do not hang
            if (Bukkit.getPlayer(playerUUID) != null) {
                player = plugin.getDatabaseService().getPlayerService().findOrCreateByUuid(playerUUID);
            }
            if (player == null) {
                setPlayerCachedAmount(playerTotalValue, playerUUID, 0L);
                setPlayerCachedAmount(playerDailyTotalValue, playerUUID, 0L);
                setPlayerCachedAmount(playerWeeklyTotalValue, playerUUID, 0L);
                setPlayerCachedAmount(playerMonthlyTotalValue, playerUUID, 0L);
                setPlayerCachedAmount(playerYearlyTotalValue, playerUUID, 0L);
                return;
            }
        }

        PaymentLogService logService = plugin.getDatabaseService().getPaymentLogService();
        long totalValue = logService.getPlayerTotalAmount(player).longValue();
        setPlayerCachedAmount(playerTotalValue, playerUUID, totalValue);
        updatePlayerTimedValues(playerUUID, player, logService);
    }

    public void updateServerDataCache() {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getDatabaseService() == null) {
            return;
        }
        PaymentLogService logService = plugin.getDatabaseService().getPaymentLogService();
        long bankTotal = logService.getEntireServerBankAmount();
        long cardTotal = logService.getEntireServerCardAmount();
        bankTotalValue.set(bankTotal);
        cardTotalValue.set(cardTotal);
        serverTotalValue.set(bankTotal + cardTotal);
        serverDailyTotalValue.set(logService.getEntireServerDailyAmount());
        serverWeeklyTotalValue.set(logService.getEntireServerWeeklyAmount());
        serverMonthlyTotalValue.set(logService.getEntireServerMonthlyAmount());
        serverYearlyTotalValue.set(logService.getEntireServerYearlyAmount());
    }

    private void updatePlayerTimedValues(UUID playerUUID, SPPlayer player, PaymentLogService logService) {
        setPlayerCachedAmount(playerDailyTotalValue, playerUUID, logService.getPlayerDailyAmount(player));
        setPlayerCachedAmount(playerWeeklyTotalValue, playerUUID, logService.getPlayerWeeklyAmount(player));
        setPlayerCachedAmount(playerMonthlyTotalValue, playerUUID, logService.getPlayerMonthlyAmount(player));
        setPlayerCachedAmount(playerYearlyTotalValue, playerUUID, logService.getPlayerYearlyAmount(player));
    }

    private void setPlayerCachedAmount(ConcurrentHashMap<UUID, AtomicLong> map, UUID playerUUID, long amount) {
        map.compute(playerUUID, (k, v) -> {
            if (v == null) {
                return new AtomicLong(amount);
            }
            v.set(amount);
            return v;
        });
    }
}
