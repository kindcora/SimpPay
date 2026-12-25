package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DataType;
import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * Durable queue entry for reward commands that could not be safely delivered immediately
 * because the player was offline, not yet authenticated (AuthMe/nLogin/OpeNLogin), or had a full inventory.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
@DatabaseTable(tableName = "pending_rewards")
public class PendingReward {
    @DatabaseField(columnName = "id", id = true, dataType = DataType.UUID)
    private UUID id;

    @DatabaseField(columnName = "payment_id", dataType = DataType.UUID)
    private UUID paymentId;

    @DatabaseField(columnName = "player_uuid", canBeNull = false, dataType = DataType.UUID)
    private UUID playerUUID;

    @DatabaseField(columnName = "player_name", width = 64)
    private String playerName;

    @DatabaseField(columnName = "source_type", canBeNull = false, width = 32)
    private String sourceType;

    @DatabaseField(columnName = "command", canBeNull = false, width = 1024)
    private String command;

    @DatabaseField(columnName = "created_at", canBeNull = false)
    private long createdAt;

    @DatabaseField(columnName = "delivered", canBeNull = false)
    private boolean delivered;

    @DatabaseField(columnName = "delivered_at", canBeNull = false)
    private long deliveredAt;
}
