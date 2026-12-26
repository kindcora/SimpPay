package org.simpmc.simppay.service.database;

import com.j256.ormlite.dao.Dao;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.StreakConfig;
import org.simpmc.simppay.database.entities.PlayerStreakPayment;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Manages daily consecutive recharge streaks backed by the {@code player_streak} table.
 * Uses Vietnam timezone (configurable via {@link StreakConfig#timezone}) for day boundaries
 * and per-player synchronization to prevent concurrent double-increments.
 */
public class StreakService {
    private static final int LOCK_STRIPES = 64;
    private final Dao<PlayerStreakPayment, UUID> streakDao;
    private final Supplier<StreakConfig> configSupplier;
    private final Object[] lockStripes = createLockStripes(LOCK_STRIPES);

    private static Object[] createLockStripes(int count) {
        Object[] arr = new Object[count];
        for (int i = 0; i < count; i++) {
            arr[i] = new Object();
        }
        return arr;
    }

    private Object lockFor(UUID playerUUID) {
        return lockStripes[Math.floorMod(playerUUID.hashCode(), lockStripes.length)];
    }

    public record StreakUpdateResult(
            boolean updated,
            int previousStreak,
            int currentStreak,
            boolean rewardUnlocked,
            long bonusCoins,
            List<String> rewardCommands
    ) {
        public static StreakUpdateResult unchanged(int currentStreak) {
            return new StreakUpdateResult(false, currentStreak, currentStreak, false, 0L, Collections.emptyList());
        }
    }

    public StreakService(Dao<PlayerStreakPayment, UUID> streakDao) {
        this(streakDao, () -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(StreakConfig.class)
                : null);
    }

    public StreakService(Dao<PlayerStreakPayment, UUID> streakDao, Supplier<StreakConfig> configSupplier) {
        this.streakDao = streakDao;
        this.configSupplier = configSupplier;
    }

    public StreakUpdateResult recordPayment(UUID playerUUID, double amountVnd) {
        return recordPayment(playerUUID, amountVnd, Instant.now());
    }

    public StreakUpdateResult recordPayment(UUID playerUUID, double amountVnd, Instant now) {
        if (playerUUID == null || streakDao == null || !Double.isFinite(amountVnd) || amountVnd <= 0.0) {
            return StreakUpdateResult.unchanged(0);
        }
        StreakConfig config = configSupplier != null ? configSupplier.get() : null;
        if (config == null || !config.enabled) {
            return StreakUpdateResult.unchanged(getEffectiveStreak(playerUUID, now));
        }
        long minDaily = Math.max(0L, config.minDailyAmount);
        if (Math.round(amountVnd) < minDaily) {
            return StreakUpdateResult.unchanged(getEffectiveStreak(playerUUID, now));
        }

        ZoneId zone = config.resolveZoneId();
        LocalDate today = now.atZone(zone).toLocalDate();
        Object lock = lockFor(playerUUID);

        synchronized (lock) {
            try {
                PlayerStreakPayment entity = streakDao.queryForId(playerUUID);
                int previousStreak = 0;
                int newStreak;

                if (entity == null) {
                    entity = new PlayerStreakPayment();
                    entity.setPlayerUUID(playerUUID);
                    newStreak = 1;
                } else {
                    LocalDate lastDate = entity.getLastRechargeDate() != null
                            ? entity.getLastRechargeDate().toInstant().atZone(zone).toLocalDate()
                            : null;
                    previousStreak = Math.max(0, entity.getCurrentStreak());

                    if (today.equals(lastDate)) {
                        // Already counted today — keep streak as-is, never double-reward on the same calendar day
                        return StreakUpdateResult.unchanged(previousStreak);
                    } else if (lastDate != null && lastDate.plusDays(1).equals(today)) {
                        newStreak = previousStreak + 1;
                    } else {
                        // Streak broken or first valid date -> restart at day 1
                        newStreak = 1;
                    }
                }

                entity.setCurrentStreak(newStreak);
                entity.setLastRechargeDate(Date.from(today.atStartOfDay(zone).toInstant()));
                entity.setClaimedToday(true);
                streakDao.createOrUpdate(entity);

                StreakConfig.StreakReward reward = config.rewards != null ? config.rewards.get(newStreak) : null;
                if (reward != null) {
                    long bonusCoins = Math.max(0L, reward.getBonusCoins());
                    List<String> commands = reward.getCommands() != null
                            ? reward.getCommands().stream().filter(c -> c != null && !c.isBlank()).toList()
                            : Collections.emptyList();
                    boolean hasReward = bonusCoins > 0L || !commands.isEmpty();
                    return new StreakUpdateResult(true, previousStreak, newStreak, hasReward, bonusCoins, commands);
                }

                return new StreakUpdateResult(true, previousStreak, newStreak, false, 0L, Collections.emptyList());
            } catch (SQLException e) {
                e.printStackTrace();
                return StreakUpdateResult.unchanged(0);
            }
        }
    }

    /**
     * Returns the player's currently active streak (0 if their last qualifying deposit was before yesterday).
     */
    public int getEffectiveStreak(UUID playerUUID) {
        return getEffectiveStreak(playerUUID, Instant.now());
    }

    public int getEffectiveStreak(UUID playerUUID, Instant now) {
        if (playerUUID == null || streakDao == null) {
            return 0;
        }
        try {
            PlayerStreakPayment entity = streakDao.queryForId(playerUUID);
            if (entity == null || entity.getLastRechargeDate() == null || entity.getCurrentStreak() <= 0) {
                return 0;
            }
            StreakConfig config = configSupplier != null ? configSupplier.get() : null;
            ZoneId zone = config != null ? config.resolveZoneId() : ZoneId.of("Asia/Ho_Chi_Minh");
            LocalDate today = now.atZone(zone).toLocalDate();
            LocalDate lastDate = entity.getLastRechargeDate().toInstant().atZone(zone).toLocalDate();

            if (today.equals(lastDate) || lastDate.plusDays(1).equals(today)) {
                return entity.getCurrentStreak();
            }
            return 0;
        } catch (SQLException e) {
            e.printStackTrace();
            return 0;
        }
    }

    public void resetStreak(UUID playerUUID) {
        if (playerUUID == null || streakDao == null) {
            return;
        }
        try {
            streakDao.deleteById(playerUUID);
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }
}
