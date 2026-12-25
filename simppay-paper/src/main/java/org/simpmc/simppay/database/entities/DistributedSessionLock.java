package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DataType;
import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * Database-backed cross-server session lock keyed by {@code player_uuid}.
 * Prevents a player from opening duplicate concurrent VietQR sessions across proxy sub-servers.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
@DatabaseTable(tableName = "active_payment_locks")
public class DistributedSessionLock {
    @DatabaseField(columnName = "player_uuid", id = true, dataType = DataType.UUID)
    private UUID playerUUID;

    @DatabaseField(columnName = "payment_id", canBeNull = false, dataType = DataType.UUID)
    private UUID paymentId;

    @DatabaseField(columnName = "server_id", canBeNull = false, width = 64)
    private String serverId;

    @DatabaseField(columnName = "expires_at", canBeNull = false)
    private long expiresAt;
}
