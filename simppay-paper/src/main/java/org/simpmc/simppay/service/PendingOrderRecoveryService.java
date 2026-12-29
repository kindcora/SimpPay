package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.stmt.DeleteBuilder;
import com.j256.ormlite.stmt.UpdateBuilder;
import org.bukkit.Bukkit;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.NetworkSyncConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.database.entities.ActivePendingOrder;
import org.simpmc.simppay.event.PaymentQueueSuccessEvent;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.handler.banking.sepay.SepayHandler;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.service.database.PaymentLogService;

import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Durable crash / restart recovery journal for active VietQR banking orders.
 * <p>
 * Every PayOS/SePay order is recorded into {@code active_pending_orders} the moment creation succeeds,
 * and marked terminal on completion/failure/cancellation. If the server crashes (OOM / kill -9) or
 * performs a scheduled restart while customers are scanning QR codes, {@link #recoverUnfinishedOrders}
 * checks each unfinished order belonging to this {@code serverId} on startup:
 * - Skips orders already settled in {@code banking_payments} (zero double-crediting).
 * - Resumes active polling for orders still within their expiry + grace window.
 * - Performs one final authoritative gateway check for orders whose window elapsed during downtime,
 *   settling paid orders automatically and queuing items into {@link PendingRewardService}.
 */
public class PendingOrderRecoveryService {
    private static final long GRACE_WINDOW_MILLIS = 10L * 60L * 1000L; // 10 min grace past expiresAt
    private static final long MAX_RECOVERY_AGE_MILLIS = 24L * 60L * 60L * 1000L; // 24 hours max lookback
    private static final long CLEANUP_RETENTION_MILLIS = 7L * 24L * 60L * 60L * 1000L; // keep terminal rows 7 days

    public record RecoverySummary(
            int totalFound,
            int alreadySettledSkipped,
            int resumedPolling,
            int settledImmediately,
            int expiredOrClosed,
            int providerMismatchSkipped
    ) {
    }

    public interface RecoveryActions {
        boolean isAlreadySettledInDbOrJvm(String refId);
        boolean tryClaimSettlement(UUID paymentId, String refId);
        void resumePolling(Payment payment);
        void dispatchRecoveredSuccess(Payment payment);
        void logInfo(String message);
        void logWarning(String message);
    }

    private final Dao<ActivePendingOrder, UUID> orderDao;

    public PendingOrderRecoveryService(Dao<ActivePendingOrder, UUID> orderDao) {
        this.orderDao = orderDao;
    }

    public static String resolveCurrentServerId() {
        NetworkSyncConfig cfg = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(NetworkSyncConfig.class)
                : null;
        if (cfg != null && cfg.serverId != null && !cfg.serverId.isBlank()) {
            return cfg.serverId.trim();
        }
        return "local";
    }

    /**
     * Records an active VietQR banking order durably before polling begins.
     */
    public boolean recordPending(
            Payment payment,
            String provider,
            String serverId,
            long createdAtMillis,
            long expiresAtMillis
    ) {
        if (orderDao == null || payment == null || payment.getPaymentID() == null
                || payment.getPlayerUUID() == null || !(payment.getDetail() instanceof BankingDetail detail)
                || detail.getRefID() == null || detail.getRefID().isBlank()) {
            return false;
        }
        String safeServer = (serverId != null && !serverId.isBlank()) ? serverId.trim() : "local";
        String safeProvider = (provider != null && !provider.isBlank()) ? provider.trim().toUpperCase() : "UNKNOWN";
        try {
            if (orderDao.idExists(payment.getPaymentID())) {
                return false;
            }
            ActivePendingOrder row = new ActivePendingOrder(
                    payment.getPaymentID(),
                    payment.getPlayerUUID(),
                    detail.getGiftSenderUUID() != null ? detail.getGiftSenderUUID() : payment.getPlayerUUID(),
                    detail.getGiftSenderName(),
                    safeServer,
                    safeProvider,
                    detail.getRefID().trim(),
                    detail.getDescription(),
                    detail.getAmount(),
                    detail.getCouponCode(),
                    detail.getBundleId(),
                    detail.getPassId(),
                    createdAtMillis,
                    expiresAtMillis,
                    ActivePendingOrder.STATUS_PENDING
            );
            orderDao.create(row);
            return true;
        } catch (SQLException e) {
            logStandalone("Failed to record active pending order " + payment.getPaymentID() + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Marks a pending order terminal (COMPLETED / FAILED / CANCELLED / EXPIRED).
     */
    public int markTerminal(UUID paymentId, String terminalStatus) {
        if (orderDao == null || paymentId == null || terminalStatus == null || terminalStatus.isBlank()) {
            return 0;
        }
        try {
            UpdateBuilder<ActivePendingOrder, UUID> ub = orderDao.updateBuilder();
            ub.updateColumnValue("status", terminalStatus.trim().toUpperCase());
            ub.where().eq("payment_id", paymentId).and().eq("status", ActivePendingOrder.STATUS_PENDING);
            return ub.update();
        } catch (SQLException e) {
            logStandalone("Failed to mark pending order " + paymentId + " as " + terminalStatus + ": " + e.getMessage());
            return 0;
        }
    }

    /**
     * Marks any pending recovery row matching {@code refId} terminal (used when admin manually reconciles an order).
     */
    public int markTerminalByRefId(String refId, String terminalStatus) {
        if (orderDao == null || refId == null || refId.isBlank() || terminalStatus == null || terminalStatus.isBlank()) {
            return 0;
        }
        try {
            UpdateBuilder<ActivePendingOrder, UUID> ub = orderDao.updateBuilder();
            ub.updateColumnValue("status", terminalStatus.trim().toUpperCase());
            ub.where().eq("ref_id", refId.trim()).and().eq("status", ActivePendingOrder.STATUS_PENDING);
            return ub.update();
        } catch (SQLException e) {
            logStandalone("Failed to mark pending order by refId " + refId + " as " + terminalStatus + ": " + e.getMessage());
            return 0;
        }
    }

    public List<ActivePendingOrder> findPendingForServer(String serverId) {
        if (orderDao == null) {
            return Collections.emptyList();
        }
        String safeServer = (serverId != null && !serverId.isBlank()) ? serverId.trim() : "local";
        try {
            return orderDao.queryBuilder()
                    .orderBy("created_at", true)
                    .where()
                    .eq("server_id", safeServer).and()
                    .eq("status", ActivePendingOrder.STATUS_PENDING)
                    .query();
        } catch (SQLException e) {
            logStandalone("Failed to query pending orders for recovery: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    public int purgeOldTerminalOrders(long nowMillis) {
        if (orderDao == null) {
            return 0;
        }
        try {
            long cutoff = nowMillis - CLEANUP_RETENTION_MILLIS;
            DeleteBuilder<ActivePendingOrder, UUID> db = orderDao.deleteBuilder();
            db.where().ne("status", ActivePendingOrder.STATUS_PENDING).and().lt("created_at", cutoff);
            return db.delete();
        } catch (SQLException e) {
            return 0;
        }
    }

    /**
     * Schedules asynchronous crash-recovery on server startup (60 ticks after enable so DB/gateways are ready).
     */
    public void scheduleStartupRecovery(SPPlugin plugin) {
        if (plugin == null || orderDao == null) {
            return;
        }
        plugin.getFoliaLib().getScheduler().runLaterAsync(task -> {
            if (!plugin.isEnabled() || plugin.getPaymentService() == null || plugin.getDatabaseService() == null) {
                return;
            }
            PaymentHandler bankHandler = plugin.getPaymentService().getHandlerRegistry().getBankHandler();
            String activeProvider = String.valueOf(PaymentService.getBankAPI());
            String serverId = resolveCurrentServerId();
            PaymentLogService logService = plugin.getDatabaseService().getPaymentLogService();

            RecoveryActions actions = new RecoveryActions() {
                @Override
                public boolean isAlreadySettledInDbOrJvm(String refId) {
                    return plugin.getPaymentService().isSettledRefIdClaimed(refId)
                            || logService.existsBankingRefIdOrOrderPrefix(refId);
                }

                @Override
                public boolean tryClaimSettlement(UUID paymentId, String refId) {
                    return plugin.getPaymentService().tryClaimSettledRefId(refId)
                            && plugin.getPaymentService().tryClaimTerminalState(paymentId);
                }

                @Override
                public void resumePolling(Payment payment) {
                    plugin.getPaymentService().getPayments().putIfAbsent(payment.getPaymentID(), payment);
                    plugin.getFoliaLib().getScheduler().runNextTick(t ->
                            Bukkit.getPluginManager().callEvent(new PaymentQueueSuccessEvent(payment)));
                }

                @Override
                public void dispatchRecoveredSuccess(Payment payment) {
                    plugin.getFoliaLib().getScheduler().runNextTick(t ->
                            Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment)));
                }

                @Override
                public void logInfo(String message) {
                    plugin.getLogger().info("[SimpPay-Recovery] " + message);
                }

                @Override
                public void logWarning(String message) {
                    plugin.getLogger().warning("[SimpPay-Recovery] " + message);
                }
            };

            RecoverySummary summary = recoverUnfinishedOrders(
                    serverId, activeProvider, bankHandler, System.currentTimeMillis(), actions);
            purgeOldTerminalOrders(System.currentTimeMillis());

            if (summary.totalFound() > 0) {
                String msg = "Crash/restart recovery completed for server=" + serverId
                        + ": found=" + summary.totalFound()
                        + ", resumed=" + summary.resumedPolling()
                        + ", settledImmediately=" + summary.settledImmediately()
                        + ", alreadySettledSkipped=" + summary.alreadySettledSkipped()
                        + ", expired=" + summary.expiredOrClosed()
                        + (summary.providerMismatchSkipped() > 0 ? ", providerMismatch=" + summary.providerMismatchSkipped() : "");
                plugin.getLogger().info("[SimpPay-Audit] " + msg);
                if ((summary.settledImmediately() > 0 || summary.resumedPolling() > 0)
                        && plugin.getDiscordWebhookService() != null) {
                    plugin.getDiscordWebhookService().sendAuditWarning("Tự động khôi phục đơn VietQR sau khi khởi động lại", msg);
                }
            }
        }, 60L);
    }

    /**
     * Core deterministic crash-recovery algorithm (fully unit-testable without Bukkit runtime).
     */
    public RecoverySummary recoverUnfinishedOrders(
            String serverId,
            String activeProvider,
            PaymentHandler bankHandler,
            long nowMillis,
            RecoveryActions actions
    ) {
        List<ActivePendingOrder> rows = findPendingForServer(serverId);
        if (rows.isEmpty()) {
            return new RecoverySummary(0, 0, 0, 0, 0, 0);
        }

        int alreadySettled = 0;
        int resumed = 0;
        int settledNow = 0;
        int expired = 0;
        int mismatch = 0;

        for (ActivePendingOrder row : rows) {
            String refId = row.getRefId();
            if (refId == null || refId.isBlank()) {
                markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_EXPIRED);
                expired++;
                continue;
            }

            // 1. Hard dedup check: if already recorded in banking_payments (or claimed in JVM), NEVER re-credit!
            if (actions.isAlreadySettledInDbOrJvm(refId)) {
                markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_COMPLETED);
                alreadySettled++;
                continue;
            }

            // 2. Ignore ancient stale rows (> 24h)
            if ((nowMillis - row.getCreatedAt()) > MAX_RECOVERY_AGE_MILLIS) {
                markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_EXPIRED);
                expired++;
                continue;
            }

            // 3. Only recover orders matching the currently configured banking gateway
            if (bankHandler == null || (activeProvider != null && row.getProvider() != null
                    && !row.getProvider().equalsIgnoreCase(activeProvider))) {
                actions.logWarning("Skipping pending order " + row.getPaymentId() + " (ref=" + refId
                        + "): saved provider=" + row.getProvider() + " differs from active provider=" + activeProvider);
                mismatch++;
                continue;
            }

            // Reconstruct BankingDetail + Payment (preserving coupon, bundle, and gift sender!)
            UUID giftSender = (row.getBuyerUUID() != null && !row.getBuyerUUID().equals(row.getPlayerUUID()))
                    ? row.getBuyerUUID()
                    : null;
            BankingDetail detail = BankingDetail.builder()
                    .amount(row.getAmountVnd())
                    .refID(refId)
                    .description(row.getDescription() != null ? row.getDescription() : refId)
                    .couponCode(row.getCouponCode())
                    .bundleId(row.getBundleId())
                    .passId(row.getPassId())
                    .giftSenderUUID(giftSender)
                    .giftSenderName(giftSender != null ? row.getBuyerName() : null)
                    .build();
            Payment payment = new Payment(row.getPaymentId(), row.getPlayerUUID(), detail);

            // Restore SePay in-memory order entry before polling/checking
            if (bankHandler instanceof SepayHandler sepayHandler) {
                sepayHandler.restorePendingOrder(refId, Math.round(row.getAmountVnd()), row.getCreatedAt(), row.getExpiresAt());
            }

            boolean stillWithinPollingWindow = nowMillis <= (row.getExpiresAt() + GRACE_WINDOW_MILLIS);
            if (stillWithinPollingWindow) {
                actions.logInfo("Resuming active polling for recovered order payment=" + row.getPaymentId()
                        + ", ref=" + refId + ", amount=" + Math.round(row.getAmountVnd()) + "đ");
                actions.resumePolling(payment);
                resumed++;
                continue;
            }

            // Order's polling window elapsed during downtime -> perform one final authoritative check
            // (SepayHandler already has the exact original createdAt/expiresAt restored in pendingOrders above)
            PaymentResult result = bankHandler.getTransactionResult(detail);

            if (result != null && result.getStatus() == PaymentStatus.SUCCESS) {
                String canonicalRef = detail.getRefID() != null && !detail.getRefID().isBlank() ? detail.getRefID() : refId;
                if (actions.isAlreadySettledInDbOrJvm(canonicalRef)) {
                    markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_COMPLETED);
                    alreadySettled++;
                } else if (actions.tryClaimSettlement(row.getPaymentId(), canonicalRef)) {
                    if (!canonicalRef.equals(refId)) {
                        actions.tryClaimSettlement(UUID.randomUUID(), refId);
                    }
                    markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_COMPLETED);
                    actions.logInfo("Recovered & settled post-downtime paid order payment=" + row.getPaymentId()
                            + ", ref=" + canonicalRef + ", amount=" + Math.round(detail.getAmount()) + "đ");
                    actions.dispatchRecoveredSuccess(payment);
                    settledNow++;
                } else {
                    alreadySettled++;
                }
            } else if (result != null && result.getStatus() == PaymentStatus.EXIST) {
                markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_COMPLETED);
                alreadySettled++;
            } else if (result == null || result.getStatus() == PaymentStatus.PENDING) {
                // Transient network/429/5xx error or still genuinely pending on gateway -> NEVER drop real money!
                // Resume polling so PaymentHandlingListener retries safely until gateway returns a definitive state.
                actions.logWarning("Authoritative recovery check returned PENDING/transient for payment=" + row.getPaymentId()
                        + ", ref=" + refId + "; resuming polling instead of expiring.");
                actions.resumePolling(payment);
                resumed++;
            } else {
                markTerminal(row.getPaymentId(), ActivePendingOrder.STATUS_EXPIRED);
                expired++;
            }
        }

        return new RecoverySummary(rows.size(), alreadySettled, resumed, settledNow, expired, mismatch);
    }

    private static void logStandalone(String msg) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning("[SimpPay-Recovery] " + msg);
        } else {
            System.err.println("[SimpPay-Recovery] " + msg);
        }
    }
}
