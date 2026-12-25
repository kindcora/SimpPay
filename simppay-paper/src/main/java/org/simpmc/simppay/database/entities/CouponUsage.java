package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DataType;
import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@NoArgsConstructor
@AllArgsConstructor
@Data
@DatabaseTable(tableName = "coupon_usages")
public class CouponUsage {
    @DatabaseField(columnName = "payment_id", id = true, dataType = DataType.UUID)
    private UUID paymentId;

    @DatabaseField(columnName = "code", canBeNull = false, width = 64)
    private String code;

    @DatabaseField(columnName = "creator_name", width = 64)
    private String creatorName;

    @DatabaseField(columnName = "player_uuid", canBeNull = false, dataType = DataType.UUID)
    private UUID playerUUID;

    @DatabaseField(columnName = "player_name", width = 64)
    private String playerName;

    @DatabaseField(columnName = "amount_vnd", canBeNull = false)
    private double amountVnd;

    @DatabaseField(columnName = "bonus_coins", canBeNull = false)
    private long bonusCoins;

    @DatabaseField(columnName = "commission_vnd", canBeNull = false)
    private double commissionVnd;

    @DatabaseField(columnName = "timestamp", canBeNull = false)
    private long timestamp;

    @DatabaseField(columnName = "ip_hash", width = 64)
    private String ipHash;

    public CouponUsage(
            UUID paymentId,
            String code,
            String creatorName,
            UUID playerUUID,
            String playerName,
            double amountVnd,
            long bonusCoins,
            double commissionVnd,
            long timestamp
    ) {
        this(paymentId, code, creatorName, playerUUID, playerName, amountVnd, bonusCoins, commissionVnd, timestamp, null);
    }
}
