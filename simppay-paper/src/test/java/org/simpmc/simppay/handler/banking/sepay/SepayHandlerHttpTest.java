package org.simpmc.simppay.handler.banking.sepay;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.banking.SepayConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SepayHandlerHttpTest {
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter SEPAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private HttpServer server;
    private String baseV2Url;
    private String baseV1Url;
    private SepayConfig sepayConfig;
    private BankingConfig bankingConfig;
    private AtomicLong orderIdSeq;
    private AtomicLong clockMillis;
    private Set<String> persistedRefIds;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        String host = "http://127.0.0.1:" + server.getAddress().getPort();
        baseV2Url = host + "/v2";
        baseV1Url = host + "/userapi";

        sepayConfig = new SepayConfig();
        sepayConfig.apiToken = "sepay-live-token-xyz";
        sepayConfig.bankBin = "970422";
        sepayConfig.bankCode = "MB";
        sepayConfig.accountNumber = "0123456789";
        sepayConfig.descriptionPrefix = "SP";
        sepayConfig.apiBaseUrl = baseV2Url;
        sepayConfig.qrTemplate = "compact";

        bankingConfig = new BankingConfig();
        bankingConfig.bankingTimeout = 300;

        orderIdSeq = new AtomicLong(0L);
        clockMillis = new AtomicLong(Instant.parse("2026-12-25T05:00:00Z").toEpochMilli()); // 12:00:00 GMT+7
        persistedRefIds = new HashSet<>();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private SepayHandler createHandler() {
        return new SepayHandler(
                () -> sepayConfig,
                () -> bankingConfig,
                orderIdSeq::incrementAndGet,
                clockMillis::get,
                persistedRefIds::contains
        );
    }

    private String vnTimestamp(long epochMillis) {
        return SEPAY_FMT.format(Instant.ofEpochMilli(epochMillis).atZone(VIETNAM_ZONE));
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Test
    void processPaymentRejectsUnconfiguredOrInvalidConfigAndGeneratesValidVietQrWhenValid() {
        SepayHandler handler = createHandler();

        // Placeholder token must fail cleanly
        sepayConfig.apiToken = "your-sepay-api-token";
        Payment badPayment = new Payment(UUID.randomUUID(), UUID.randomUUID(), BankingDetail.builder().amount(50_000).build());
        assertEquals(PaymentStatus.FAILED, handler.processPayment(badPayment));

        // Invalid BIN must fail cleanly
        sepayConfig.apiToken = "real-token";
        sepayConfig.bankBin = "123";
        assertEquals(PaymentStatus.FAILED, handler.processPayment(badPayment));

        // Restore valid config
        sepayConfig.bankBin = "970422";
        BankingDetail detail = BankingDetail.builder().amount(50_000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment));
        assertEquals("SP000001", detail.getRefID());
        assertEquals("SP000001", detail.getDescription());
        assertNotNull(detail.getQRCode());
        assertTrue(detail.getQRCode().contains("970422"));
        assertTrue(detail.getQRCode().contains("0123456789"));
        assertTrue(detail.getQRCode().contains("SP000001"));

        String qrUrl = SepayHandler.buildQrImageUrl(sepayConfig, 50_000, "SP000001");
        assertTrue(qrUrl.startsWith("https://vietqr.app/img?"));
        assertTrue(qrUrl.contains("acc=0123456789"));
        assertTrue(qrUrl.contains("bank=MB"));
        assertTrue(qrUrl.contains("amount=50000"));
        assertTrue(qrUrl.contains("des=SP000001"));
    }

    @Test
    void sepayV2MatchesIncomingTransferWithBearerAuthAndSetsAuditRefId() {
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedQuery = new AtomicReference<>();
        long orderTime = clockMillis.get();

        server.createContext("/v2/transactions", ex -> {
            capturedAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            capturedQuery.set(ex.getRequestURI().getRawQuery());
            respond(ex, 200, """
                    {
                      "status": "success",
                      "data": [
                        {
                          "id": "tx-uuid-001",
                          "transaction_date": "%s",
                          "account_number": "0123456789",
                          "va": null,
                          "transfer_type": "in",
                          "amount_in": 50000,
                          "amount_out": 0,
                          "transaction_content": "MBVCB.99881.SP000001.CT tu NGUYEN VAN A",
                          "reference_number": "FT26069ABC",
                          "code": null
                        }
                      ]
                    }
                    """.formatted(vnTimestamp(orderTime + 5_000L)));
        });

        SepayHandler handler = createHandler();
        BankingDetail detail = BankingDetail.builder().amount(50_000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment));

        PaymentResult result = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.SUCCESS, result.getStatus());
        assertEquals(50_000, result.getAmount());
        assertEquals("SEPAY:SP000001:tx-uuid-001", detail.getRefID());
        assertEquals("Bearer sepay-live-token-xyz", capturedAuth.get());
        assertNotNull(capturedQuery.get());
        assertTrue(capturedQuery.get().contains("transfer_type=in"));
    }

    @Test
    void sepayV1LegacyEndpointParsesDecimalStringsAndSubAccountVa() {
        sepayConfig.apiBaseUrl = baseV1Url;
        sepayConfig.accountNumber = "VCB0011ABC004"; // VA account
        long orderTime = clockMillis.get();

        server.createContext("/userapi/transactions/list", ex -> respond(ex, 200, """
                {
                  "status": 200,
                  "error": null,
                  "messages": { "success": true },
                  "transactions": [
                    {
                      "id": "49682",
                      "account_number": "0071000888888",
                      "sub_account": "VCB0011ABC004",
                      "transaction_date": "%s",
                      "amount_out": "0.00",
                      "amount_in": "100000.00",
                      "transaction_content": "KHACH CHUYEN KHOAN SP000001",
                      "reference_number": "677760.050523.080001",
                      "code": null
                    }
                  ]
                }
                """.formatted(vnTimestamp(orderTime + 3_000L))));

        SepayHandler handler = createHandler();
        BankingDetail detail = BankingDetail.builder().amount(100_000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment));

        PaymentResult result = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.SUCCESS, result.getStatus());
        assertEquals(100_000, result.getAmount());
        assertEquals("SEPAY:SP000001:49682", detail.getRefID());
    }

    @Test
    void strictBoundaryMatchingPreventsOrderCodePrefixCollisions() {
        assertTrue(SepayHandler.matchesOrderCode("SP000001", null, "MBVCB.1234.SP000001.CT"));
        assertTrue(SepayHandler.matchesOrderCode("SP000001", null, "sp000001"));
        assertTrue(SepayHandler.matchesOrderCode("SP000001", "SP000001", "unrelated content"));

        // Must NEVER collide with superstrings / adjacent alphanumerics
        assertFalse(SepayHandler.matchesOrderCode("SP000001", null, "CHUYEN KHOAN SP0000010"));
        assertFalse(SepayHandler.matchesOrderCode("SP000001", null, "CHUYEN KHOAN SP0000012"));
        assertFalse(SepayHandler.matchesOrderCode("SP000001", null, "CHUYEN KHOAN XSP000001"));
        assertFalse(SepayHandler.matchesOrderCode("SP000001", null, "CHUYEN KHOAN SP000001A"));
        assertFalse(SepayHandler.matchesOrderCode("SP000001", null, "CHUYEN KHOAN SP000002"));
    }

    @Test
    void rejectsUnderpaymentOutgoingWrongAccountAndStaleHistoricalTransactions() {
        long orderTime = clockMillis.get();

        server.createContext("/v2/transactions", ex -> respond(ex, 200, """
                {
                  "status": "success",
                  "data": [
                    {
                      "id": "tx-underpaid",
                      "transaction_date": "%s",
                      "account_number": "0123456789",
                      "transfer_type": "in",
                      "amount_in": 49000,
                      "amount_out": 0,
                      "transaction_content": "SP000001"
                    },
                    {
                      "id": "tx-outgoing",
                      "transaction_date": "%s",
                      "account_number": "0123456789",
                      "transfer_type": "out",
                      "amount_in": 0,
                      "amount_out": 50000,
                      "transaction_content": "SP000001"
                    },
                    {
                      "id": "tx-wrong-acc",
                      "transaction_date": "%s",
                      "account_number": "9999999999",
                      "transfer_type": "in",
                      "amount_in": 50000,
                      "amount_out": 0,
                      "transaction_content": "SP000001"
                    },
                    {
                      "id": "tx-stale",
                      "transaction_date": "%s",
                      "account_number": "0123456789",
                      "transfer_type": "in",
                      "amount_in": 50000,
                      "amount_out": 0,
                      "transaction_content": "SP000001"
                    }
                  ]
                }
                """.formatted(
                vnTimestamp(orderTime + 2_000L),
                vnTimestamp(orderTime + 2_000L),
                vnTimestamp(orderTime + 2_000L),
                vnTimestamp(orderTime - 300_000L) // 5 minutes before order creation
        )));

        SepayHandler handler = createHandler();
        BankingDetail detail = BankingDetail.builder().amount(50_000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment));

        // None of those 4 transactions may trigger SUCCESS
        PaymentResult result = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.PENDING, result.getStatus());
        assertEquals("SP000001", detail.getRefID());
    }

    @Test
    void overpaymentCreditsActualReceivedAmountAndUpdatesDetail() {
        long orderTime = clockMillis.get();
        server.createContext("/v2/transactions", ex -> respond(ex, 200, """
                {
                  "status": "success",
                  "data": [
                    {
                      "id": "tx-overpay",
                      "transaction_date": "%s",
                      "account_number": "0123456789",
                      "transfer_type": "in",
                      "amount_in": 75000,
                      "amount_out": 0,
                      "transaction_content": "NAP SP000001"
                    }
                  ]
                }
                """.formatted(vnTimestamp(orderTime + 1_000L))));

        SepayHandler handler = createHandler();
        BankingDetail detail = BankingDetail.builder().amount(50_000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment));

        PaymentResult result = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.SUCCESS, result.getStatus());
        assertEquals(75_000, result.getAmount());
        assertEquals(75_000.0, detail.getAmount());
    }

    @Test
    void deduplicatesAlreadyPersistedDbRefIdAndCachesRapidPollsAcrossPlayers() {
        AtomicInteger httpCalls = new AtomicInteger(0);
        long orderTime = clockMillis.get();

        // Pretend SP000001 + tx-replay was already saved in DB before restart
        persistedRefIds.add("SEPAY:SP000001:tx-replay");

        server.createContext("/v2/transactions", ex -> {
            httpCalls.incrementAndGet();
            respond(ex, 200, """
                    {
                      "status": "success",
                      "data": [
                        {
                          "id": "tx-replay",
                          "transaction_date": "%s",
                          "account_number": "0123456789",
                          "transfer_type": "in",
                          "amount_in": 50000,
                          "amount_out": 0,
                          "transaction_content": "SP000001"
                        }
                      ]
                    }
                    """.formatted(vnTimestamp(orderTime + 1_000L)));
        });

        SepayHandler handler = createHandler();
        BankingDetail d1 = BankingDetail.builder().amount(50_000).build();
        BankingDetail d2 = BankingDetail.builder().amount(50_000).build();
        handler.processPayment(new Payment(UUID.randomUUID(), UUID.randomUUID(), d1));
        handler.processPayment(new Payment(UUID.randomUUID(), UUID.randomUUID(), d2));

        // Poll both players within 2 seconds: shared cache ensures ONLY 1 HTTP call!
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(d1).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(d2).getStatus());
        assertEquals(1, httpCalls.get());

        // Advance clock past 2-second TTL -> second HTTP call happens
        clockMillis.addAndGet(2_500L);
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(d2).getStatus());
        assertEquals(2, httpCalls.get());
    }

    @Test
    void transientHttpErrorsKeepPendingAndSafeCancelProtectsPaidOrders() {
        AtomicInteger mode = new AtomicInteger(0); // 0=429, 1=502, 2=unpaid, 3=paid
        long orderTime = clockMillis.get();

        server.createContext("/v2/transactions", ex -> {
            int m = mode.get();
            if (m == 0) {
                respond(ex, 429, "{\"status\":\"error\",\"message\":\"Too Many Requests\"}");
            } else if (m == 1) {
                respond(ex, 502, "<html>Bad Gateway</html>");
            } else if (m == 2) {
                respond(ex, 200, "{\"status\":\"success\",\"data\":[]}");
            } else {
                respond(ex, 200, """
                        {
                          "status": "success",
                          "data": [
                            {
                              "id": "tx-paid-before-cancel",
                              "transaction_date": "%s",
                              "account_number": "0123456789",
                              "transfer_type": "in",
                              "amount_in": 100000,
                              "amount_out": 0,
                              "transaction_content": "SP000001"
                            }
                          ]
                        }
                        """.formatted(vnTimestamp(orderTime + 5_000L)));
            }
        });

        SepayHandler handler = createHandler();
        BankingDetail detail1 = BankingDetail.builder().amount(100_000).build();
        Payment payment1 = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail1);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment1));

        // HTTP 429 & 502 keep polling PENDING and refuse to cancel blindly!
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail1).getStatus());
        assertEquals(PaymentStatus.FAILED, handler.cancel(payment1));

        mode.set(1);
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail1).getStatus());
        assertEquals(PaymentStatus.FAILED, handler.cancel(payment1));

        // Payment arrived right before /bank cancel -> cancel() MUST return SUCCESS!
        mode.set(3);
        assertEquals(PaymentStatus.SUCCESS, handler.cancel(payment1));
        assertEquals("SEPAY:SP000001:tx-paid-before-cancel", detail1.getRefID());
        // Repeated cancel or poll on already-settled order stays SUCCESS (never returns CANCELLED!)
        assertEquals(PaymentStatus.SUCCESS, handler.cancel(payment1));
        assertEquals(PaymentStatus.SUCCESS, handler.getTransactionResult(detail1).getStatus());

        // Second order verified unpaid -> cancel returns CANCELLED
        mode.set(2);
        BankingDetail detail2 = BankingDetail.builder().amount(50_000).build();
        Payment payment2 = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail2);
        assertEquals(PaymentStatus.PENDING, handler.processPayment(payment2));
        assertEquals(PaymentStatus.CANCELLED, handler.cancel(payment2));
        assertEquals(PaymentStatus.CANCELLED, handler.getTransactionResult(detail2).getStatus());
    }

    @Test
    void expiryPerformsFinalFreshCheckBeforeExpiring() {
        AtomicInteger stage = new AtomicInteger(0); // 0=empty, 1=paid on last second
        long orderTime = clockMillis.get();

        server.createContext("/v2/transactions", ex -> {
            if (stage.get() == 0) {
                respond(ex, 200, "{\"status\":\"success\",\"data\":[]}");
            } else {
                respond(ex, 200, """
                        {
                          "status": "success",
                          "data": [
                            {
                              "id": "tx-last-second",
                              "transaction_date": "%s",
                              "account_number": "0123456789",
                              "transfer_type": "in",
                              "amount_in": 50000,
                              "amount_out": 0,
                              "transaction_content": "SP000001"
                            }
                          ]
                        }
                        """.formatted(vnTimestamp(orderTime + 299_000L)));
            }
        });

        SepayHandler handler = createHandler();
        BankingDetail detail1 = BankingDetail.builder().amount(50_000).build();
        handler.processPayment(new Payment(UUID.randomUUID(), UUID.randomUUID(), detail1));

        // Warm cache right before timeout
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail1).getStatus());

        // Payment lands at last second and clock passes timeout (within cache TTL!)
        stage.set(1);
        clockMillis.addAndGet(301_000L);
        assertEquals(PaymentStatus.SUCCESS, handler.getTransactionResult(detail1).getStatus());

        // Another order with genuinely no payment expires cleanly after timeout
        stage.set(0);
        BankingDetail detail2 = BankingDetail.builder().amount(50_000).build();
        handler.processPayment(new Payment(UUID.randomUUID(), UUID.randomUUID(), detail2));
        clockMillis.addAndGet(301_000L);
        assertEquals(PaymentStatus.EXPIRED, handler.getTransactionResult(detail2).getStatus());
    }

    @Test
    void reconcileOrderRecoversLatePaymentAndBlocksDuplicateReconciliation() {
        long orderTime = clockMillis.get();
        server.createContext("/v2/transactions", ex -> respond(ex, 200, """
                {
                  "status": "success",
                  "data": [
                    {
                      "id": "tx-late-900",
                      "transaction_date": "%s",
                      "account_number": "0123456789",
                      "transfer_type": "in",
                      "amount_in": 100000,
                      "amount_out": 0,
                      "transaction_content": "Chuyen khoan SP000900 cam on"
                    }
                  ]
                }
                """.formatted(vnTimestamp(orderTime - 600_000L))));

        SepayHandler handler = createHandler();
        BankingDetail detail = BankingDetail.builder().amount(100_000).build();

        // Even though SP000900 is NOT in pendingOrders (post-restart/post-expiry), reconcileOrder recovers it
        // Passing expectedAmount=0L adopts actual received amount (100,000 VND) cleanly without spurious overpaid alerts
        PaymentResult first = handler.reconcileOrder("SP000900", 0L, detail);
        assertEquals(PaymentStatus.SUCCESS, first.getStatus());
        assertEquals(100_000, first.getAmount());
        assertEquals(100_000.0, detail.getAmount());
        assertEquals("SEPAY:SP000900:tx-late-900", detail.getRefID());

        // Second reconciliation attempt for the same orderCode is rejected as EXIST (no double credit!)
        BankingDetail secondDetail = BankingDetail.builder().amount(100_000).build();
        PaymentResult second = handler.reconcileOrder("SP000900", 100_000L, secondDetail);
        assertEquals(PaymentStatus.EXIST, second.getStatus());
    }
}
