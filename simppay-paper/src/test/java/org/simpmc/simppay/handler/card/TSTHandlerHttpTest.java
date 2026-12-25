package org.simpmc.simppay.handler.card;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.config.types.card.ThesieutocConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.CardDetail;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TSTHandlerHttpTest {

    private HttpServer server;
    private String baseUrl;
    private ThesieutocConfig config;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        config = new ThesieutocConfig();
        config.apiKey = "key+with&special=chars";
        config.secretKey = "secret&extra=1";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private TSTHandler createHandler() {
        return new TSTHandler(baseUrl + "/API/transaction", baseUrl + "/API/get_status_card.php", () -> config);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Test
    void processPaymentUrlEncodesParametersAndSetsRefId() {
        AtomicReference<String> rawQuery = new AtomicReference<>();
        server.createContext("/API/transaction", ex -> {
            rawQuery.set(ex.getRequestURI().getRawQuery());
            respond(ex, 200, "{\"status\":\"00\",\"transaction_id\":\"tst-tx-999\",\"msg\":\"ok\"}");
        });

        CardDetail detail = CardDetail.builder()
                .serial("1000123456")
                .pin("999888777")
                .price(CardPrice._50K)
                .type(CardType.VIETTEL)
                .build();
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(), detail);

        PaymentStatus status = createHandler().processPayment(payment);

        assertEquals(PaymentStatus.PENDING, status);
        assertEquals("tst-tx-999", detail.getRefID());
        // Special characters in API keys must be percent-encoded so they cannot inject query params
        assertTrue(rawQuery.get().contains("APIkey=key%2Bwith%26special%3Dchars"));
        assertTrue(rawQuery.get().contains("APIsecret=secret%26extra%3D1"));
        assertTrue(rawQuery.get().contains("menhgia=4")); // _50K -> ID 4
    }

    @Test
    void getTransactionResultParsesStatusesAndFlexibleWrongPriceAmounts() {
        AtomicInteger step = new AtomicInteger(0);
        server.createContext("/API/get_status_card.php", ex -> {
            int s = step.incrementAndGet();
            switch (s) {
                case 1 -> respond(ex, 200, "{\"status\":\"-9\",\"msg\":\"Cho duyet\"}");
                case 2 -> respond(ex, 200, "{\"status\":\"00\",\"msg\":\"Thanh cong\"}");
                case 3 -> respond(ex, 200, "{\"status\":\"10\",\"amount\":\"50,000\",\"msg\":\"Sai menh gia\"}");
                case 4 -> respond(ex, 200, "{\"status\":10,\"amount\":\"20000.00\",\"msg\":\"Sai menh gia\"}");
                case 5 -> respond(ex, 200, "{\"status\":\"-10\",\"msg\":\"The loi\"}");
                default -> respond(ex, 200, "{\"status\":\"2\",\"msg\":\"That bai\"}");
            }
        });

        CardDetail detail = CardDetail.builder()
                .serial("1000123456")
                .pin("999888777")
                .price(CardPrice._100K)
                .type(CardType.VIETTEL)
                .refID("tst-tx-1")
                .build();
        TSTHandler handler = createHandler();

        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());

        PaymentResult ok = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.SUCCESS, ok.getStatus());
        assertEquals(100000, ok.getAmount());

        PaymentResult wrongComma = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.WRONG_PRICE, wrongComma.getStatus());
        assertEquals(50000, wrongComma.getAmount());

        PaymentResult wrongDecimal = handler.getTransactionResult(detail);
        assertEquals(PaymentStatus.WRONG_PRICE, wrongDecimal.getStatus());
        assertEquals(20000, wrongDecimal.getAmount());

        assertEquals(PaymentStatus.INVALID, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.FAILED, handler.getTransactionResult(detail).getStatus());
    }

    @Test
    void getTransactionResultKeepsPendingOnHttp429And5xxAndHtmlErrors() {
        AtomicInteger step = new AtomicInteger(0);
        server.createContext("/API/get_status_card.php", ex -> {
            int s = step.incrementAndGet();
            switch (s) {
                // Even if a proxy sends HTTP 429 or 500 with status=2 JSON, it MUST stay PENDING
                case 1 -> respond(ex, 429, "{\"status\":\"2\",\"msg\":\"Rate limited\"}");
                case 2 -> respond(ex, 502, "<html>Bad Gateway</html>");
                case 3 -> respond(ex, 503, "");
                default -> respond(ex, 200, "{\"msg\":\"missing status\"}");
            }
        });

        CardDetail detail = CardDetail.builder()
                .serial("1000123456")
                .pin("999888777")
                .price(CardPrice._50K)
                .type(CardType.VIETTEL)
                .refID("tst-tx-transient")
                .build();
        TSTHandler handler = createHandler();

        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
        assertEquals(PaymentStatus.PENDING, handler.getTransactionResult(detail).getStatus());
    }
}
