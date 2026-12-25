package org.simpmc.simppay.handler.banking.payos;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.banking.PayosConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.util.HashUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class PayosHandlerHttpTest {

    private HttpServer server;
    private String baseUrl;
    private PayosConfig payosConfig;
    private BankingConfig bankingConfig;
    private AtomicLong orderIdSeq;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        payosConfig = new PayosConfig();
        payosConfig.clientId = "client-123";
        payosConfig.apiKey = "api-key-456";
        payosConfig.checksumKey = "checksum-secret-789";

        bankingConfig = new BankingConfig();
        bankingConfig.bankingTimeout = 300;
        orderIdSeq = new AtomicLong(3_000_000_000L); // > Integer.MAX_VALUE to verify 64-bit orderCode support
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private PayosHandler createHandler() {
        return new PayosHandler(baseUrl, () -> payosConfig, () -> bankingConfig, orderIdSeq::incrementAndGet);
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
    void processPaymentSendsValidHmacSignatureLongOrderCodeAndParsesPendingLink() throws Exception {
        AtomicReference<JsonObject> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedApiKey = new AtomicReference<>();
        AtomicReference<String> capturedClientId = new AtomicReference<>();

        server.createContext("/v2/payment-requests", ex -> {
            capturedApiKey.set(ex.getRequestHeaders().getFirst("x-api-key"));
            capturedClientId.set(ex.getRequestHeaders().getFirst("x-client-id"));
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBody.set(JsonParser.parseString(req).getAsJsonObject());
            respond(ex, 200, """
                    {
                      "code": "00",
                      "desc": "success",
                      "data": {
                        "bin": "970422",
                        "accountNumber": "0123456789",
                        "amount": 50000,
                        "description": "payos",
                        "orderCode": 3000000001,
                        "curency": "VND",
                        "paymentLinkId": "link-abc-001",
                        "status": "PENDING",
                        "checkoutUrl": "https://pay.payos.vn/web/link-abc-001",
                        "qrCode": "000201010212..."
                      }
                    }
                    """);
        });

        BankingDetail detail = BankingDetail.builder().amount(50000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);

        PaymentStatus status = createHandler().processPayment(payment);

        assertEquals(PaymentStatus.PENDING, status);
        assertEquals("link-abc-001", detail.getRefID());
        assertEquals("api-key-456", capturedApiKey.get());
        assertEquals("client-123", capturedClientId.get());

        JsonObject sent = capturedBody.get();
        assertNotNull(sent);
        assertEquals(50000L, sent.get("amount").getAsLong());
        assertEquals(3_000_000_001L, sent.get("orderCode").getAsLong());

        String expectedCanonical = "amount=50000&cancelUrl=https://payos.vn&description=payos&orderCode=3000000001&returnUrl=https://payos.vn";
        String expectedSig = HashUtils.hmacSha256Hex(payosConfig.checksumKey, expectedCanonical);
        assertEquals(expectedSig, sent.get("signature").getAsString());
    }

    @Test
    void processPaymentReturnsExistOnCode231() {
        server.createContext("/v2/payment-requests", ex ->
                respond(ex, 200, "{\"code\":\"231\",\"desc\":\"Đơn thanh toán đã tồn tại\",\"data\":null}")
        );

        BankingDetail detail = BankingDetail.builder().amount(50000).build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);
        assertEquals(PaymentStatus.EXIST, createHandler().processPayment(payment));
    }

    @Test
    void getTransactionResultKeepsPendingOnTransientHttp429And5xxAndNullData() {
        AtomicInteger call = new AtomicInteger(0);
        server.createContext("/v2/payment-requests/link-transient", ex -> {
            int n = call.incrementAndGet();
            if (n == 1) {
                respond(ex, 429, "{\"code\":\"429\",\"desc\":\"Too Many Requests\"}");
            } else if (n == 2) {
                respond(ex, 502, "<html><body>Bad Gateway</body></html>");
            } else if (n == 3) {
                respond(ex, 200, "{\"code\":\"99\",\"desc\":\"Temporary error\",\"data\":null}");
            } else {
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "orderCode": 3000000001,
                            "amount": 100000,
                            "amountPaid": 40000,
                            "amountRemaining": 60000,
                            "status": "UNDERPAID"
                          }
                        }
                        """);
            }
        });

        BankingDetail detail = BankingDetail.builder().amount(100000).refID("link-transient").build();
        PayosHandler handler = createHandler();

        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
    }

    @Test
    void getTransactionResultFailsOnlyOnCode101OrAmountTamperingAndBlocksUnderpaidPaid() {
        server.createContext("/v2/payment-requests/link-notfound", ex ->
                respond(ex, 200, "{\"code\":\"101\",\"desc\":\"Không tồn tại thông tin thanh toán\",\"data\":null}")
        );
        server.createContext("/v2/payment-requests/link-underpaid", ex ->
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "orderCode": 3000000002,
                            "amount": 100000,
                            "amountPaid": 50000,
                            "amountRemaining": 50000,
                            "status": "PAID"
                          }
                        }
                        """)
        );
        server.createContext("/v2/payment-requests/link-mismatch", ex ->
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "orderCode": 3000000003,
                            "amount": 10000,
                            "amountPaid": 10000,
                            "amountRemaining": 0,
                            "status": "PAID"
                          }
                        }
                        """)
        );
        server.createContext("/v2/payment-requests/link-paid", ex ->
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "orderCode": 3000000004,
                            "amount": 100000,
                            "amountPaid": 100000,
                            "amountRemaining": 0,
                            "currency": "VND",
                            "status": "PAID",
                            "checkoutUrl": "https://pay.payos.vn/web/link-paid"
                          }
                        }
                        """)
        );

        PayosHandler handler = createHandler();

        assertEquals(PaymentStatus.FAILED, handler.getTransactionResult(
                BankingDetail.builder().amount(100000).refID("link-notfound").build()).getStatus());

        // Underpaid PAID must NOT credit player!
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(
                BankingDetail.builder().amount(100000).refID("link-underpaid").build()).getStatus());

        // Amount mismatch (expected 100k, gateway says 10k) must FAIL!
        assertEquals(PaymentStatus.FAILED, handler.getTransactionResult(
                BankingDetail.builder().amount(100000).refID("link-mismatch").build()).getStatus());

        // Exact full payment succeeds!
        PaymentResult paid = handler.getTransactionResult(
                BankingDetail.builder().amount(100000).refID("link-paid").build());
        assertEquals(PaymentStatus.SUCCESS, paid.getStatus());
        assertEquals(100000, paid.getAmount());
    }

    @Test
    void cancelRecoversAlreadyPaidOrderInsteadOfDroppingRealMoney() {
        // PayOS rejects /cancel when order is already paid, returning error with null data
        server.createContext("/v2/payment-requests/link-already-paid/cancel", ex ->
                respond(ex, 400, "{\"code\":\"224\",\"desc\":\"Payment link has already been paid\",\"data\":null}")
        );
        // Authoritative GET confirms order is PAID!
        server.createContext("/v2/payment-requests/link-already-paid", ex ->
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "orderCode": 3000000005,
                            "amount": 200000,
                            "amountPaid": 200000,
                            "amountRemaining": 0,
                            "status": "PAID"
                          }
                        }
                        """)
        );

        BankingDetail detail = BankingDetail.builder().amount(200000).refID("link-already-paid").build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);

        assertEquals(PaymentStatus.SUCCESS, createHandler().cancel(payment));
    }

    @Test
    void cancelReturnsCancelledWhenConfirmedAndFailedWhenGatewayUnreachable() {
        server.createContext("/v2/payment-requests/link-ok-cancel/cancel", ex ->
                respond(ex, 200, "{\"code\":\"00\",\"data\":{\"status\":\"CANCELLED\"}}")
        );
        server.createContext("/v2/payment-requests/link-down/cancel", ex ->
                respond(ex, 503, "Service Unavailable")
        );
        server.createContext("/v2/payment-requests/link-down", ex ->
                respond(ex, 503, "Service Unavailable")
        );

        PayosHandler handler = createHandler();

        Payment cancelOk = new Payment(UUID.randomUUID(), UUID.randomUUID(),
                BankingDetail.builder().amount(50000).refID("link-ok-cancel").build());
        assertEquals(PaymentStatus.CANCELLED, handler.cancel(cancelOk));

        Payment gatewayDown = new Payment(UUID.randomUUID(), UUID.randomUUID(),
                BankingDetail.builder().amount(50000).refID("link-down").build());
        assertEquals(PaymentStatus.FAILED, handler.cancel(gatewayDown));
    }

    @Test
    void endToEndPaymentServiceCancelWithRealPayosHandlerRecoversAlreadyPaid() {
        server.createContext("/v2/payment-requests/link-e2e-paid/cancel", ex ->
                respond(ex, 400, "{\"code\":\"224\",\"desc\":\"Already paid\",\"data\":null}")
        );
        server.createContext("/v2/payment-requests/link-e2e-paid", ex ->
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "orderCode": 3000000099,
                            "amount": 150000,
                            "amountPaid": 150000,
                            "amountRemaining": 0,
                            "status": "PAID"
                          }
                        }
                        """)
        );

        PayosHandler realPayos = createHandler();
        org.simpmc.simppay.service.PaymentService paymentService =
                new org.simpmc.simppay.service.PaymentService(
                        new org.simpmc.simppay.handler.HandlerRegistry(null, realPayos, null)
                );

        UUID playerUuid = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        Payment payment = new Payment(paymentId, playerUuid,
                BankingDetail.builder().amount(150000).refID("link-e2e-paid").build());

        paymentService.getPlayerBankingSessionPayment().put(playerUuid, paymentId);
        paymentService.getPayments().put(paymentId, payment);
        paymentService.getPollingPayments().put(paymentId, payment);

        org.simpmc.simppay.service.PaymentService.CancelResult result = paymentService.cancelPlayerQRSession(playerUuid);

        assertEquals(org.simpmc.simppay.service.PaymentService.CancelResult.ALREADY_PAID, result);
        assertFalse(paymentService.tryClaimTerminalState(paymentId), "Must atomically claim terminal settlement once");
        assertNull(paymentService.getPlayerBankingSessionPayment().get(playerUuid));
        assertFalse(paymentService.getPollingPayments().containsKey(paymentId));
    }

    @Test
    void reconcileByNumericOrderCodeCanonicalizesRefIdToPaymentLinkId() {
        server.createContext("/v2/payment-requests/3000000777", ex ->
                respond(ex, 200, """
                        {
                          "code": "00",
                          "data": {
                            "id": "canonical-payos-link-777",
                            "orderCode": 3000000777,
                            "amount": 50000,
                            "amountPaid": 50000,
                            "amountRemaining": 0,
                            "status": "PAID"
                          }
                        }
                        """)
        );

        BankingDetail detail = BankingDetail.builder().amount(0).refID("3000000777").build();
        PaymentResult result = createHandler().getTransactionResult(detail);
        assertEquals(PaymentStatus.SUCCESS, result.getStatus());
        assertEquals(50000, result.getAmount());
        assertEquals("canonical-payos-link-777", detail.getRefID());
    }
}
