package org.simpmc.simppay.listener.internal.payment;

import com.tcoded.folialib.wrapper.task.WrappedTask;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.MainConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.event.PaymentFailedEvent;
import org.simpmc.simppay.event.PaymentQueueSuccessEvent;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.handler.banking.redis.RedisHandler;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.util.MessageUtil;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public class PaymentHandlingListener implements Listener {
    private static final long CARD_MAX_POLL_SECONDS = 45L * 60L; // 45 minutes safety cap for stuck telco cards
    private static final long BANK_EXPIRE_GRACE_SECONDS = 10L * 60L; // 10 minutes grace past PayOS expiredAt

    public PaymentHandlingListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void paymentQueue(PaymentQueueSuccessEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();

        if (event.getPaymentType() == PaymentType.CARD) {
            addTaskChecking(event);
        }
        if (event.getPaymentType() == PaymentType.BANKING) {
            if (plugin.getPaymentService().getHandlerRegistry().getBankHandler() instanceof RedisHandler) {
                return; // Skip timer task for redis as it is event based later on
                // Whatever logic is handling should call PaymentSuccessEvent or PaymentFailedEvent on their own
                // TODO: added later on in the future
            }
            addTaskChecking(event);
        }
    }


    private void addTaskChecking(PaymentQueueSuccessEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        UUID paymentID = event.getPaymentID();
        long interval = Math.max(1L, ConfigManager.getInstance().getConfig(MainConfig.class).intervalApiCall);

        long maxPollSeconds;
        if (event.getPaymentType() == PaymentType.BANKING) {
            BankingConfig bankConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
            int timeout = bankConfig != null && bankConfig.bankingTimeout > 0 ? bankConfig.bankingTimeout : 300;
            maxPollSeconds = timeout + BANK_EXPIRE_GRACE_SECONDS;
        } else {
            maxPollSeconds = CARD_MAX_POLL_SECONDS;
        }
        final long deadlineMillis = System.currentTimeMillis() + (maxPollSeconds * 1000L);
        final AtomicBoolean pollInFlight = new AtomicBoolean(false);

        if (plugin.getPaymentService().getPollingPayments().putIfAbsent(paymentID, event.getPayment()) != null) {
            // Already polling this paymentID
            return;
        }

        plugin.getFoliaLib().getScheduler().runTimerAsync(task -> {
            if (!plugin.getPaymentService().getPollingPayments().containsKey(paymentID)) {
                plugin.getPaymentService().getPollingTasks().remove(paymentID);
                task.cancel();
                return;
            }
            plugin.getPaymentService().getPollingTasks().putIfAbsent(paymentID, task);

            // Prevent overlapping polls if an HTTP request takes longer than intervalApiCall
            if (!pollInFlight.compareAndSet(false, true)) {
                return;
            }

            try {
                if (System.currentTimeMillis() > deadlineMillis) {
                    if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                        String msg = "Polling deadline exceeded for payment " + paymentID
                                + " (type=" + event.getPaymentType()
                                + ", player=" + event.getPlayerUUID()
                                + ", refID=" + event.getPaymentDetail().getRefID()
                                + ", amount=" + event.getAmount()
                                + "). Stopping poller; verify on gateway dashboard if customer reports payment.";
                        plugin.getLogger().severe("[SimpPay-Audit] " + msg);
                        if (plugin.getDiscordWebhookService() != null) {
                            plugin.getDiscordWebhookService().sendAuditError("Quá thời hạn kiểm tra giao dịch", msg);
                        }
                        callEventSync(new PaymentFailedEvent(event.getPayment()));
                    }
                    finishPolling(plugin, paymentID, task);
                    return;
                }

                // Check transaction status (single API call per poll)
                PaymentResult result = null;
                if (event.getPaymentType() == PaymentType.CARD) {
                    result = plugin.getPaymentService().getHandlerRegistry().getCardHandler().getTransactionResult(event.getPaymentDetail());
                } else if (event.getPaymentType() == PaymentType.BANKING) {
                    result = plugin.getPaymentService().getHandlerRegistry().getBankHandler().getTransactionResult(event.getPaymentDetail());
                }
                PaymentStatus status = result != null ? result.getStatus() : null;

                switch (status) {
                    case SUCCESS -> {
                        boolean refClaimed = event.getPaymentType() != PaymentType.BANKING
                                || plugin.getPaymentService().tryClaimSettledRefId(event.getPaymentDetail().getRefID());
                        if (refClaimed && plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentSuccessEvent(event.getPayment()));
                        }
                        finishPolling(plugin, paymentID, task);
                    }
                    case FAILED -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentFailedEvent(event.getPayment()));
                        }
                        finishPolling(plugin, paymentID, task);
                    }
                    case PENDING -> {
                        // do nothing, wait for next check
                    }
                    case WRONG_PRICE -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            CardPrice actualPrice = CardPrice.fromValue(result.getAmount());
                            if (actualPrice != null && event.getPaymentDetail() instanceof CardDetail cardDetail) {
                                cardDetail.setPrice(actualPrice);
                                callEventSync(new PaymentSuccessEvent(event.getPayment().setDetail(cardDetail), true));
                            } else {
                                plugin.getLogger().severe("[SimpPay-Audit] WRONG_PRICE card returned unrecognized amount="
                                        + result.getAmount() + " for payment=" + paymentID
                                        + ", player=" + event.getPlayerUUID()
                                        + ", refID=" + event.getPaymentDetail().getRefID());
                                callEventSync(new PaymentFailedEvent(event.getPayment()));
                            }
                        }
                        finishPolling(plugin, paymentID, task);
                    }
                    case null -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentFailedEvent(event.getPayment()));
                        }
                        MessageUtil.debug("[Payment-Poller] Payment status is null");
                        finishPolling(plugin, paymentID, task);
                    }

                    // Bank Zone
                    case INVALID -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentFailedEvent(event.getPayment()));
                        }
                        finishPolling(plugin, paymentID, task);
                    }
                    case EXIST -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentFailedEvent(event.getPayment()));
                        }
                        MessageUtil.debug("[Payment-Poller] Payment already exists on payment api");
                        finishPolling(plugin, paymentID, task);
                    }
                    case EXPIRED -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentFailedEvent(event.getPayment()));
                        }
                        MessageUtil.debug("[Payment-Poller] Payment expired on payment api");
                        finishPolling(plugin, paymentID, task);
                    }
                    case CANCELLED -> {
                        if (plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                            callEventSync(new PaymentFailedEvent(event.getPayment()));
                        }
                        MessageUtil.debug("[Payment-Poller] Payment cancelled on payment api");
                        finishPolling(plugin, paymentID, task);
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().warning("[Payment-Poller] Unexpected error while polling payment " + paymentID + ": " + e.getMessage());
                e.printStackTrace();
            } finally {
                pollInFlight.set(false);
            }
        }, 1L, interval * 20L);
    }

    private void finishPolling(SPPlugin plugin, UUID paymentID, WrappedTask task) {
        plugin.getPaymentService().getPollingPayments().remove(paymentID);
        plugin.getPaymentService().getPollingTasks().remove(paymentID);
        task.cancel();
    }

    private void callEventSync(Event event) {
        SPPlugin plugin = SPPlugin.getInstance();
        plugin.getFoliaLib().getScheduler().runNextTick(wrappedTask -> Bukkit.getPluginManager().callEvent(event));
    }


}
