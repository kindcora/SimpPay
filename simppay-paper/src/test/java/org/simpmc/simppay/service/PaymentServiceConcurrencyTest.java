package org.simpmc.simppay.service;

import org.junit.jupiter.api.Test;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.handler.CoinsHandler;
import org.simpmc.simppay.handler.HandlerRegistry;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class PaymentServiceConcurrencyTest {

    private static class StubBankHandler implements PaymentHandler {
        final AtomicReference<PaymentStatus> cancelResponse = new AtomicReference<>(PaymentStatus.CANCELLED);
        final AtomicInteger cancelCalls = new AtomicInteger(0);

        @Override
        public PaymentStatus processPayment(Payment payment) {
            return PaymentStatus.PENDING;
        }

        @Override
        public PaymentResult getTransactionResult(PaymentDetail detail) {
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }

        @Override
        public PaymentStatus cancel(Payment payment) {
            cancelCalls.incrementAndGet();
            return cancelResponse.get();
        }
    }

    private static final CoinsHandler NOOP_COINS = new CoinsHandler() {
        @Override public void take(UUID uuid, int amount) {}
        @Override public int look(UUID uuid) { return 0; }
        @Override public void give(UUID uuid, int amount) {}
        @Override public void set(UUID uuid, int amount) {}
    };

    @Test
    void tryClaimTerminalStateAllowsExactlyOneWinnerAcross32RacingThreads() throws Exception {
        PaymentService service = new PaymentService(new HandlerRegistry(null, new StubBankHandler(), NOOP_COINS));
        UUID paymentId = UUID.randomUUID();
        int threads = 32;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (service.tryClaimTerminalState(paymentId)) {
                    winners.incrementAndGet();
                }
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        assertEquals(1, winners.get(), "Exactly ONE thread must claim terminal settlement for a paymentID");
    }

    @Test
    void tryClaimSettledRefIdAllowsExactlyOneWinnerAcrossConcurrentPaths() throws Exception {
        PaymentService service = new PaymentService(new HandlerRegistry(null, new StubBankHandler(), NOOP_COINS));
        String refId = "payos-canonical-link-999";
        int threads = 32;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (service.tryClaimSettledRefId(" " + refId + " ")) {
                    winners.incrementAndGet();
                }
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        assertEquals(1, winners.get(), "Exactly ONE path (polling/cancel/reconcile) may claim a banking refId");
        assertTrue(service.isSettledRefIdClaimed(refId));
    }

    @Test
    void tryRegisterCardSessionBlocksConcurrentSameSerialAndAllowsCleanRetryAfterRelease() throws Exception {
        PaymentService service = new PaymentService(new HandlerRegistry(null, new StubBankHandler(), NOOP_COINS));
        String serial = "1000999888777";
        UUID playerUuid = UUID.randomUUID();
        int threads = 24;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger registered = new AtomicInteger(0);
        AtomicReference<Payment> winnerPayment = new AtomicReference<>();

        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                Payment p = new Payment(UUID.randomUUID(), playerUuid, CardDetail.builder()
                        .serial(serial).pin("111222333").price(CardPrice._50K).type(CardType.VIETTEL).build());
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (service.tryRegisterCardSession(p)) {
                    registered.incrementAndGet();
                    winnerPayment.set(p);
                }
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        assertEquals(1, registered.get(), "Concurrent identical serial submissions must be deduplicated");
        assertNotNull(winnerPayment.get());

        // Release session (e.g., player made PIN typo and card failed) -> retry with new UUID must succeed!
        service.releaseCardSession(winnerPayment.get());
        Payment retry = new Payment(UUID.randomUUID(), playerUuid, CardDetail.builder()
                .serial(serial).pin("999888777").price(CardPrice._50K).type(CardType.VIETTEL).build());
        assertTrue(service.tryRegisterCardSession(retry));
    }

    @Test
    void cancelPlayerQRSessionProtectsAlreadyPaidAndUnreachableGatewayAndInFlightInit() {
        StubBankHandler stubBank = new StubBankHandler();
        PaymentService service = new PaymentService(new HandlerRegistry(null, stubBank, NOOP_COINS));
        UUID playerUuid = UUID.randomUUID();

        // 1. No session
        assertEquals(PaymentService.CancelResult.NO_SESSION, service.cancelPlayerQRSession(playerUuid));

        // 2. Order creation HTTP POST still in flight (refID == null) -> queues pending cancel
        UUID initPaymentId = UUID.randomUUID();
        service.getPlayerBankingSessionPayment().put(playerUuid, initPaymentId);
        assertEquals(PaymentService.CancelResult.PENDING_INIT_QUEUED, service.cancelPlayerQRSession(playerUuid));
        assertTrue(service.consumePendingCancel(initPaymentId));
        assertFalse(service.consumePendingCancel(initPaymentId)); // consumed once only
        service.clearPlayerBankCache(playerUuid, initPaymentId);

        // 3. Gateway unreachable during cancel -> MUST keep pollingPayments & session intact!
        UUID activeId = UUID.randomUUID();
        Payment activePayment = new Payment(activeId, playerUuid,
                BankingDetail.builder().amount(100_000).refID("link-unreachable").build());
        service.getPlayerBankingSessionPayment().put(playerUuid, activeId);
        service.getPayments().put(activeId, activePayment);
        service.getPollingPayments().put(activeId, activePayment);
        stubBank.cancelResponse.set(PaymentStatus.FAILED);

        assertEquals(PaymentService.CancelResult.FAILED, service.cancelPlayerQRSession(playerUuid));
        assertEquals(3, stubBank.cancelCalls.get());
        assertTrue(service.getPollingPayments().containsKey(activeId), "Polling MUST remain active when gateway cancel fails");
        assertEquals(activeId, service.getPlayerBankingSessionPayment().get(playerUuid));

        // 4. Gateway reports ALREADY PAID -> returns ALREADY_PAID, claims terminal state, clears session
        stubBank.cancelResponse.set(PaymentStatus.SUCCESS);
        assertEquals(PaymentService.CancelResult.ALREADY_PAID, service.cancelPlayerQRSession(playerUuid));
        assertFalse(service.tryClaimTerminalState(activeId), "Terminal state must already be claimed to prevent double-credit");
        assertNull(service.getPlayerBankingSessionPayment().get(playerUuid));
        assertFalse(service.getPollingPayments().containsKey(activeId));

        // 5. Gateway confirms CANCELLED -> clears session & claims terminal state
        UUID cancelId = UUID.randomUUID();
        Payment cancelPayment = new Payment(cancelId, playerUuid,
                BankingDetail.builder().amount(50_000).refID("link-cancelled").build());
        service.getPlayerBankingSessionPayment().put(playerUuid, cancelId);
        service.getPayments().put(cancelId, cancelPayment);
        service.getPollingPayments().put(cancelId, cancelPayment);
        service.getPlayerBankQRCode().put(playerUuid, new byte[]{1, 2, 3});
        stubBank.cancelResponse.set(PaymentStatus.CANCELLED);

        assertEquals(PaymentService.CancelResult.CANCELLED, service.cancelPlayerQRSession(playerUuid));
        assertNull(service.getPlayerBankingSessionPayment().get(playerUuid));
        assertNull(service.getPlayerBankQRCode().get(playerUuid));
        assertFalse(service.getPollingPayments().containsKey(cancelId));
        assertFalse(service.tryClaimTerminalState(cancelId));
    }

    @Test
    void conditionalClearPlayerBankCacheDoesNotWipeNewerSession() {
        PaymentService service = new PaymentService(new HandlerRegistry(null, new StubBankHandler(), NOOP_COINS));
        UUID playerUuid = UUID.randomUUID();
        UUID oldId = UUID.randomUUID();
        UUID newId = UUID.randomUUID();

        service.getPlayerBankingSessionPayment().put(playerUuid, newId);
        service.getPlayerBankQRCode().put(playerUuid, new byte[]{9, 9});

        // Stale event for oldId must NOT clear newId!
        service.clearPlayerBankCache(playerUuid, oldId);
        assertEquals(newId, service.getPlayerBankingSessionPayment().get(playerUuid));
        assertNotNull(service.getPlayerBankQRCode().get(playerUuid));

        // Matching event for newId DOES clear!
        service.clearPlayerBankCache(playerUuid, newId);
        assertNull(service.getPlayerBankingSessionPayment().get(playerUuid));
        assertNull(service.getPlayerBankQRCode().get(playerUuid));
    }
}
