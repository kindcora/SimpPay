package org.simpmc.simppay.service;

import com.tcoded.folialib.wrapper.task.WrappedTask;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CardConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.handler.HandlerRegistry;
import org.simpmc.simppay.handler.data.BankAPI;
import org.simpmc.simppay.handler.data.CardAPI;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.util.MessageUtil;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Getter
public class PaymentService {

    public enum CancelResult {
        CANCELLED,
        ALREADY_PAID,
        PENDING_INIT_QUEUED,
        NO_SESSION,
        FAILED
    }

    private final ConcurrentHashMap<UUID, Payment> pollingPayments = new ConcurrentHashMap<>(); // payment id is key
    private final ConcurrentHashMap<UUID, WrappedTask> pollingTasks = new ConcurrentHashMap<>(); // payment id -> polling task
    private final HandlerRegistry handlerRegistry;
    private final ConcurrentHashMap<UUID, Payment> payments = new ConcurrentHashMap<>(); // payment id is key
    private final ConcurrentHashMap<String, UUID> activeCardSerials = new ConcurrentHashMap<>(); // serial -> payment id
    private final ConcurrentHashMap<UUID, UUID> playerBankingSessionPayment = new ConcurrentHashMap<>(); // Store player uuid and payment id
    private final ConcurrentHashMap<UUID, byte[]> playerBankQRCode = new ConcurrentHashMap<>(); // Store player uuid and VietQR map bytes
    private final ConcurrentHashMap<UUID, org.simpmc.simppay.handler.banking.data.BankingData> playerActiveBankingData = new ConcurrentHashMap<>();
    private final Set<UUID> pendingCancelPaymentIds = ConcurrentHashMap.newKeySet();
    private final org.simpmc.simppay.util.BoundedConcurrentSet<UUID> terminalClaimedPaymentIds = new org.simpmc.simppay.util.BoundedConcurrentSet<>(20_000);
    private final org.simpmc.simppay.util.BoundedConcurrentSet<String> settledBankingRefIds = new org.simpmc.simppay.util.BoundedConcurrentSet<>(20_000);

    public PaymentService() {
        this(new HandlerRegistry());
    }

    public PaymentService(HandlerRegistry handlerRegistry) {
        this.handlerRegistry = handlerRegistry;
    }

    // use for storing data and pulling data out of the db later on
    public static BankAPI getBankAPI() {
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        return bankingConfig.bankApi;
    }

    public static CardAPI getCardAPI() {
        CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);
        return cardConfig.cardApi;
    }

    /**
     * Atomically reserves a card session by serial number so concurrent identical card submissions are rejected.
     */
    public boolean tryRegisterCardSession(Payment payment) {
        if (payment == null || !(payment.getDetail() instanceof CardDetail cardDetail) || cardDetail.getSerial() == null) {
            return false;
        }
        String serial = cardDetail.getSerial();
        if (activeCardSerials.putIfAbsent(serial, payment.getPaymentID()) != null) {
            return false;
        }
        payments.putIfAbsent(payment.getPaymentID(), payment);
        return true;
    }

    /**
     * Releases an in-flight card session so the player can retry if needed (e.g. typo in PIN).
     */
    public void releaseCardSession(Payment payment) {
        if (payment == null) {
            return;
        }
        payments.remove(payment.getPaymentID(), payment);
        if (payment.getDetail() instanceof CardDetail cardDetail && cardDetail.getSerial() != null) {
            activeCardSerials.remove(cardDetail.getSerial(), payment.getPaymentID());
        }
    }

    /**
     * Atomically claims terminal settlement for a paymentID.
     * Guarantees at most ONE thread/path can ever emit a terminal event (SUCCESS/FAILED) for a payment.
     */
    public boolean tryClaimTerminalState(UUID paymentID) {
        if (paymentID == null) {
            return false;
        }
        return terminalClaimedPaymentIds.add(paymentID);
    }

    /**
     * Atomically claims a banking gateway reference ID across all settlement paths
     * (live polling, cancel recovery, and {@code /simppayadmin reconcile}) so the same
     * real-money gateway order can NEVER be credited twice in the same JVM even before DB commit finishes.
     */
    public boolean tryClaimSettledRefId(String refId) {
        if (refId == null || refId.isBlank()) {
            return true;
        }
        return settledBankingRefIds.add(refId.trim());
    }

    public boolean isSettledRefIdClaimed(String refId) {
        return refId != null && !refId.isBlank() && settledBankingRefIds.contains(refId.trim());
    }

    public boolean consumePendingCancel(UUID paymentID) {
        return paymentID != null && pendingCancelPaymentIds.remove(paymentID);
    }

    public PaymentStatus sendCard(Payment payment) {
        PaymentStatus status = handlerRegistry.getCardHandler().processPayment(payment);
        if (status == PaymentStatus.PENDING) {
            payments.putIfAbsent(payment.getPaymentID(), payment);
        }
        return status;
    }

    public PaymentStatus sendBank(Payment payment) {
        PaymentStatus status = handlerRegistry.getBankHandler().processPayment(payment);
        if (status == PaymentStatus.PENDING) {
            payments.putIfAbsent(payment.getPaymentID(), payment);
        }
        return status;
    }

    public void cancelPollingTask(UUID paymentID) {
        if (paymentID == null) {
            return;
        }
        WrappedTask task = pollingTasks.remove(paymentID);
        if (task != null) {
            task.cancel();
        }
        pollingPayments.remove(paymentID);
    }

    public void clearPlayerBankCache(UUID playerUUID) {
        playerBankQRCode.remove(playerUUID);
        playerActiveBankingData.remove(playerUUID);
        playerBankingSessionPayment.remove(playerUUID);
    }

    public void clearPlayerBankCache(UUID playerUUID, UUID expectedPaymentID) {
        if (playerUUID == null) {
            return;
        }
        if (expectedPaymentID == null) {
            clearPlayerBankCache(playerUUID);
            return;
        }
        if (playerBankingSessionPayment.remove(playerUUID, expectedPaymentID)) {
            playerBankQRCode.remove(playerUUID);
            playerActiveBankingData.remove(playerUUID);
        }
    }

    public void removePlayerQRSession(UUID playerUUID) {
        cancelPlayerQRSession(playerUUID);
    }

    /**
     * Safely cancels a player's active banking session on the remote gateway BEFORE clearing local state.
     * If the gateway reports the order was ALREADY PAID, credits the player instead of dropping the payment.
     * If the gateway is unreachable, preserves polling so an active QR payment is never silently abandoned.
     */
    public CancelResult cancelPlayerQRSession(UUID playerUUID) {
        UUID paymentID = playerBankingSessionPayment.get(playerUUID);
        if (paymentID == null) {
            MessageUtil.debug("[PaymentService-Cancel] No payment found for " + playerUUID);
            return CancelResult.NO_SESSION;
        }

        Payment payment = payments.get(paymentID);
        if (payment == null || payment.getDetail() == null || payment.getDetail().getRefID() == null) {
            // Order creation HTTP POST is still in flight; flag for immediate auto-cancel once refID arrives
            pendingCancelPaymentIds.add(paymentID);
            MessageUtil.debug("[PaymentService-Cancel] Payment still initializing, queued pending cancel for " + paymentID);
            return CancelResult.PENDING_INIT_QUEUED;
        }

        int retryCount = 0;
        PaymentStatus lastStatus = PaymentStatus.FAILED;
        while (retryCount < 3) {
            lastStatus = handlerRegistry.getBankHandler().cancel(payment);
            if (lastStatus == PaymentStatus.CANCELLED || lastStatus == PaymentStatus.SUCCESS) {
                break;
            }
            MessageUtil.debug("[PaymentService-Cancel] " + payment + " failed to cancel, retrying...");
            retryCount++;
            if (retryCount < 3) {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        if (lastStatus == PaymentStatus.SUCCESS) {
            // CRITICAL: Player already paid on their bank app before /bank cancel ran!
            // Claim both refId and terminal state atomically so real money is credited ONCE and NEVER lost.
            if (tryClaimSettledRefId(payment.getDetail().getRefID()) && tryClaimTerminalState(paymentID)) {
                cancelPollingTask(paymentID);
                payments.remove(paymentID);
                playerBankingSessionPayment.remove(playerUUID, paymentID);
                playerBankQRCode.remove(playerUUID);
                playerActiveBankingData.remove(playerUUID);
                SPPlugin plugin = SPPlugin.getInstance();
                if (plugin != null) {
                    if (plugin.getPendingOrderRecoveryService() != null) {
                        plugin.getPendingOrderRecoveryService().markTerminal(
                                paymentID, org.simpmc.simppay.database.entities.ActivePendingOrder.STATUS_COMPLETED);
                    }
                    if (plugin.getNetworkSyncService() != null) {
                        plugin.getNetworkSyncService().releaseBankingLock(playerUUID, paymentID);
                    }
                    plugin.getLogger().info("[SimpPay-Audit] Cancel discovered PAID order " + paymentID
                            + " for player " + playerUUID + " (amount=" + payment.getDetail().getAmount() + "); crediting player.");
                    plugin.getFoliaLib().getScheduler().runNextTick(task ->
                            Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment))
                    );
                }
            }
            return CancelResult.ALREADY_PAID;
        }

        if (lastStatus == PaymentStatus.CANCELLED) {
            tryClaimTerminalState(paymentID);
            cancelPollingTask(paymentID);
            payments.remove(paymentID);
            playerBankingSessionPayment.remove(playerUUID, paymentID);
            playerBankQRCode.remove(playerUUID);
            playerActiveBankingData.remove(playerUUID);
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin != null) {
                if (plugin.getPendingOrderRecoveryService() != null) {
                    plugin.getPendingOrderRecoveryService().markTerminal(
                            paymentID, org.simpmc.simppay.database.entities.ActivePendingOrder.STATUS_CANCELLED);
                }
                if (plugin.getNetworkSyncService() != null) {
                    plugin.getNetworkSyncService().releaseBankingLock(playerUUID, paymentID);
                }
            }
            MessageUtil.debug("[PaymentService-Cancel] Confirmed cancelled " + payment);
            return CancelResult.CANCELLED;
        }

        // Gateway unreachable / could not confirm cancel: KEEP polling active so live QR code cannot lose money!
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning("[PaymentService-Cancel] Could not confirm cancellation on gateway for " + payment
                    + "; keeping polling active to protect against lost payment.");
        }
        return CancelResult.FAILED;
    }

}
