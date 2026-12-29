package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DataType;
import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * Durable journal of active in-flight VietQR banking orders.
 * Enables automatic crash / restart recovery: if the server shuts down or crashes (OOM / kill -9)
 * while a customer is scanning a QR code, SimpPay reloads unfinished orders on startup,
 * queries PayOS / SePay, and automatically credits paid orders (queuing items into PendingRewardService).
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
@DatabaseTable(tableName = "active_pending_orders")
public class ActivePendingOrder {
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    @DatabaseField(columnName = "payment_id", id = true, dataType = DataType.UUID)
    private UUID paymentId;

    @DatabaseField(columnName = "player_uuid", canBeNull = false, dataType = DataType.UUID)
    private UUID playerUUID;

    @DatabaseField(columnName = "buyer_uuid", dataType = DataType.UUID)
    private UUID buyerUUID;

    @DatabaseField(columnName = "buyer_name", width = 64)
    private String buyerName;

    @DatabaseField(columnName = "server_id", canBeNull = false, width = 64)
    private String serverId;

    @DatabaseField(columnName = "provider", canBeNull = false, width = 32)
    private String provider;

    @DatabaseField(columnName = "ref_id", canBeNull = false, width = 128)
    private String refId;

    @DatabaseField(columnName = "description", width = 128)
    private String description;

    @DatabaseField(columnName = "amount_vnd", canBeNull = false)
    private double amountVnd;

    @DatabaseField(columnName = "coupon_code", width = 64)
    private String couponCode;

    @DatabaseField(columnName = "bundle_id", width = 64)
    private String bundleId;

    @DatabaseField(columnName = "pass_id", width = 64)
    private String passId;

    @DatabaseField(columnName = "created_at", canBeNull = false)
    private long createdAt;

    @DatabaseField(columnName = "expires_at", canBeNull = false)
    private long expiresAt;

    @DatabaseField(columnName = "status", canBeNull = false, width = 16)
    private String status;

    public ActivePendingOrder(
            UUID paymentId,
            UUID playerUUID,
            UUID buyerUUID,
            String buyerName,
            String serverId,
            String provider,
            String refId,
            String description,
            double amountVnd,
            String couponCode,
            String bundleId,
            long createdAt,
            long expiresAt,
            String status
    ) {
        this(paymentId, playerUUID, buyerUUID, buyerName, serverId, provider, refId, description,
                amountVnd, couponCode, bundleId, null, createdAt, expiresAt, status);
    }
}
