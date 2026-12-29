package org.simpmc.simppay.service;

import com.j256.ormlite.stmt.UpdateBuilder;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.*;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * Safely migrates all SimpPay data from an old UUID to a new UUID across all player-linked tables.
 * Essential on cracked servers when a player upgrades to premium (FastLogin), fixes username casing
 * ({@code minh} -> {@code Minh}), links a Bedrock Floodgate account, or fixes proxy forwarding UUIDs.
 */
public class UuidMigrationService {

    public record MigrationReport(
            boolean success,
            String errorMessage,
            UUID oldUuid,
            UUID newUuid,
            String targetName,
            int bankingPaymentsMoved,
            int cardPaymentsMoved,
            boolean streakMerged,
            int playerDataMoved,
            int couponUsagesMoved,
            int bundlePurchasesMoved,
            int pendingRewardsMoved,
            boolean oldProfileRemoved
    ) {
        public static MigrationReport fail(String error) {
            return new MigrationReport(false, error, null, null, null, 0, 0, false, 0, 0, 0, 0, false);
        }
    }

    private final Database database;

    public UuidMigrationService(Database database) {
        this.database = database;
    }

    public synchronized MigrationReport migrate(UUID oldUuid, UUID newUuid, String newPlayerName) {
        if (database == null) {
            return MigrationReport.fail("Database chưa sẵn sàng!");
        }
        if (oldUuid == null || newUuid == null) {
            return MigrationReport.fail("UUID cũ và UUID mới không được để trống!");
        }
        if (oldUuid.equals(newUuid)) {
            return MigrationReport.fail("UUID cũ và UUID mới trùng nhau — không cần di chuyển!");
        }

        try {
            SPPlayer oldPlayer = database.getPlayerDao().queryForId(oldUuid);
            if (oldPlayer == null) {
                return MigrationReport.fail("Không tìm thấy hồ sơ nguồn với UUID " + oldUuid);
            }

            // 1. Ensure destination SPPlayer profile exists
            SPPlayer targetPlayer = database.getPlayerDao().queryForId(newUuid);
            String resolvedName = (newPlayerName != null && !newPlayerName.isBlank())
                    ? newPlayerName.trim()
                    : (targetPlayer != null && targetPlayer.getName() != null ? targetPlayer.getName() : oldPlayer.getName());
            if (targetPlayer == null) {
                targetPlayer = new SPPlayer();
                targetPlayer.setUuid(newUuid);
                targetPlayer.setName(resolvedName);
                targetPlayer.setLastIpHash(oldPlayer.getLastIpHash());
                database.getPlayerDao().create(targetPlayer);
            } else {
                if (resolvedName != null && !resolvedName.isBlank()) {
                    targetPlayer.setName(resolvedName);
                }
                if ((targetPlayer.getLastIpHash() == null || targetPlayer.getLastIpHash().isBlank())
                        && oldPlayer.getLastIpHash() != null) {
                    targetPlayer.setLastIpHash(oldPlayer.getLastIpHash());
                }
                database.getPlayerDao().update(targetPlayer);
            }

            // 2. Move banking_payments
            UpdateBuilder<BankingPayment, UUID> bankUb = database.getBankDao().updateBuilder();
            bankUb.updateColumnValue("player_uuid", newUuid);
            bankUb.where().eq("player_uuid", oldUuid);
            int bankMoved = bankUb.update();

            // 3. Move card_payments
            UpdateBuilder<CardPayment, UUID> cardUb = database.getCardDao().updateBuilder();
            cardUb.updateColumnValue("player_uuid", newUuid);
            cardUb.where().eq("player_uuid", oldUuid);
            int cardMoved = cardUb.update();

            // 4. Merge player_streak_payments (keep best values across both profiles)
            boolean streakMerged = mergeStreak(oldUuid, targetPlayer);

            // 5. Merge player_data without duplicating existing keys on target
            int dataMoved = mergePlayerData(oldUuid, targetPlayer);

            // 6. Move coupon_usages
            UpdateBuilder<CouponUsage, UUID> couponUb = database.getCouponUsageDao().updateBuilder();
            couponUb.updateColumnValue("player_uuid", newUuid);
            couponUb.updateColumnValue("player_name", resolvedName);
            couponUb.where().eq("player_uuid", oldUuid);
            int couponMoved = couponUb.update();

            // 7. Move bundle_purchases
            UpdateBuilder<BundlePurchase, UUID> bundleUb = database.getBundlePurchaseDao().updateBuilder();
            bundleUb.updateColumnValue("player_uuid", newUuid);
            bundleUb.updateColumnValue("player_name", resolvedName);
            bundleUb.where().eq("player_uuid", oldUuid);
            int bundleMoved = bundleUb.update();

            // 8. Move pending_rewards
            UpdateBuilder<PendingReward, UUID> pendingUb = database.getPendingRewardDao().updateBuilder();
            pendingUb.updateColumnValue("player_uuid", newUuid);
            pendingUb.updateColumnValue("player_name", resolvedName);
            pendingUb.where().eq("player_uuid", oldUuid);
            int pendingMoved = pendingUb.update();

            // 8b. Move active_pending_orders (beneficiary & buyer references) so crash recovery targets new UUID
            if (database.getActivePendingOrderDao() != null) {
                UpdateBuilder<ActivePendingOrder, UUID> activeRecipUb = database.getActivePendingOrderDao().updateBuilder();
                activeRecipUb.updateColumnValue("player_uuid", newUuid);
                activeRecipUb.where().eq("player_uuid", oldUuid);
                activeRecipUb.update();

                UpdateBuilder<ActivePendingOrder, UUID> activeBuyerUb = database.getActivePendingOrderDao().updateBuilder();
                activeBuyerUb.updateColumnValue("buyer_uuid", newUuid);
                activeBuyerUb.updateColumnValue("buyer_name", resolvedName);
                activeBuyerUb.where().eq("buyer_uuid", oldUuid);
                activeBuyerUb.update();
            }

            // 8c. Migrate monthly_passes (preserve longest expiry & total claims)
            if (database.getMonthlyPassDao() != null) {
                new MonthlyPassService(database.getMonthlyPassDao()).migrateUuid(oldUuid, newUuid, resolvedName);
            }

            // 9. Clean up any stale distributed session lock for old UUID
            try {
                database.getSessionLockDao().deleteById(oldUuid);
            } catch (SQLException ignored) {
            }

            // 10. Remove emptied old SPPlayer profile so name lookups never collide on same username
            boolean oldRemoved = database.getPlayerDao().deleteById(oldUuid) > 0;

            return new MigrationReport(
                    true,
                    null,
                    oldUuid,
                    newUuid,
                    resolvedName,
                    bankMoved,
                    cardMoved,
                    streakMerged,
                    dataMoved,
                    couponMoved,
                    bundleMoved,
                    pendingMoved,
                    oldRemoved
            );
        } catch (SQLException e) {
            e.printStackTrace();
            return MigrationReport.fail("Lỗi SQL khi di chuyển UUID: " + e.getMessage());
        }
    }

    private boolean mergeStreak(UUID oldUuid, SPPlayer targetPlayer) throws SQLException {
        PlayerStreakPayment oldStreak = database.getStreakDao().queryForId(oldUuid);
        if (oldStreak == null) {
            return false;
        }
        PlayerStreakPayment targetStreak = database.getStreakDao().queryForId(targetPlayer.getUuid());
        if (targetStreak == null) {
            PlayerStreakPayment migrated = new PlayerStreakPayment();
            migrated.setPlayerUUID(targetPlayer.getUuid());
            migrated.setCurrentStreak(oldStreak.getCurrentStreak());
            migrated.setLastRechargeDate(oldStreak.getLastRechargeDate());
            migrated.setClaimedToday(oldStreak.isClaimedToday());
            database.getStreakDao().create(migrated);
        } else {
            targetStreak.setCurrentStreak(Math.max(targetStreak.getCurrentStreak(), oldStreak.getCurrentStreak()));
            targetStreak.setClaimedToday(targetStreak.isClaimedToday() || oldStreak.isClaimedToday());
            if (oldStreak.getLastRechargeDate() != null
                    && (targetStreak.getLastRechargeDate() == null
                    || oldStreak.getLastRechargeDate().after(targetStreak.getLastRechargeDate()))) {
                targetStreak.setLastRechargeDate(oldStreak.getLastRechargeDate());
            }
            database.getStreakDao().update(targetStreak);
        }
        database.getStreakDao().deleteById(oldUuid);
        return true;
    }

    private int mergePlayerData(UUID oldUuid, SPPlayer targetPlayer) throws SQLException {
        List<PlayerData> oldRows = database.getPlayerDataDao().queryBuilder()
                .where().eq("player_uuid", oldUuid).query();
        int moved = 0;
        for (PlayerData oldRow : oldRows) {
            PlayerData existing = database.getPlayerDataDao().queryBuilder()
                    .where()
                    .eq("player_uuid", targetPlayer.getUuid())
                    .and()
                    .eq("key", oldRow.getKey())
                    .queryForFirst();
            if (existing != null) {
                // Keep target value (or upgrade first_charge to true if either had true)
                if ("first_charge".equals(oldRow.getKey()) && "true".equalsIgnoreCase(oldRow.getValue())) {
                    existing.setValue("true");
                    database.getPlayerDataDao().update(existing);
                }
                database.getPlayerDataDao().delete(oldRow);
            } else {
                oldRow.setPlayer(targetPlayer);
                database.getPlayerDataDao().update(oldRow);
                moved++;
            }
        }
        return moved;
    }
}
