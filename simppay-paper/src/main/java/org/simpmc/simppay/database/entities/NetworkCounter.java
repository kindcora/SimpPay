package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Shared atomic sequence counter table for multi-server deployments (MySQL / H2).
 * Prevents PayOS {@code orderCode} and SePay {@code SPxxxxxx} collisions across proxy sub-servers.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
@DatabaseTable(tableName = "network_counters")
public class NetworkCounter {
    @DatabaseField(columnName = "counter_key", id = true, width = 64)
    private String counterKey;

    @DatabaseField(columnName = "counter_value", canBeNull = false)
    private long counterValue;
}
