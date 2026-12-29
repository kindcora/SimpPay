package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DataType;
import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * Persistent subscription state for a player's 30-day Monthly Pass (Welkin-style daily reward card).
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
@DatabaseTable(tableName = "monthly_passes")
public class MonthlyPass {
    @DatabaseField(columnName = "player_uuid", id = true, dataType = DataType.UUID)
    private UUID playerUuid;

    @DatabaseField(columnName = "player_name", canBeNull = false, width = 64)
    private String playerName;

    @DatabaseField(columnName = "expires_at", canBeNull = false)
    private long expiresAt;

    @DatabaseField(columnName = "last_claim_day", width = 16)
    private String lastClaimDay;

    @DatabaseField(columnName = "total_days_claimed", canBeNull = false)
    private int totalDaysClaimed;

    @DatabaseField(columnName = "purchases_count", canBeNull = false)
    private int purchasesCount;

    @DatabaseField(columnName = "last_payment_id", dataType = DataType.UUID)
    private UUID lastPaymentId;

    @DatabaseField(columnName = "ip_hash", width = 64)
    private String ipHash;

    @DatabaseField(columnName = "updated_at", canBeNull = false)
    private long updatedAt;
}
