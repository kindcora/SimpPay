package org.simpmc.simppay.handler.banking.redis;

import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.PaymentDetail;

/**
 * Safeguarded placeholder for legacy {@code BankAPI.REDIS} config values.
 * Multi-server Redis synchronization is now handled orthogonally via {@code network-sync-config.yml}
 * alongside a real banking gateway ({@code PAYOS} or {@code SEPAY}).
 */
public class RedisHandler implements PaymentHandler {
    @Override
    public PaymentStatus processPayment(Payment payment) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning("[SimpPay] bank-api: REDIS is not a standalone VietQR gateway. "
                    + "Set bank-api to PAYOS or SEPAY in banking/banking-config.yml and enable Redis multi-server sync in network-sync-config.yml.");
        }
        return PaymentStatus.INVALID;
    }

    @Override
    public PaymentResult getTransactionResult(PaymentDetail detail) {
        return new PaymentResult(PaymentStatus.INVALID, 0, null);
    }

    @Override
    public PaymentStatus cancel(Payment payment) {
        return PaymentStatus.CANCELLED;
    }
}
