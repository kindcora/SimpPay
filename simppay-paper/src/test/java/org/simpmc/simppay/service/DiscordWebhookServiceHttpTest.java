package org.simpmc.simppay.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.config.types.DiscordConfig;
import org.simpmc.simppay.data.PaymentType;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DiscordWebhookServiceHttpTest {
    private HttpServer server;
    private String mainWebhookUrl;
    private String auditWebhookUrl;
    private DiscordConfig config;
    private DiscordWebhookService service;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        mainWebhookUrl = base + "/api/webhooks/main";
        auditWebhookUrl = base + "/api/webhooks/audit";

        config = new DiscordConfig();
        config.enabled = true;
        config.webhookUrl = mainWebhookUrl;
        config.auditWebhookUrl = auditWebhookUrl;
        config.serverName = "TestMC";
        service = new DiscordWebhookService(() -> config, true);
    }

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.shutdown();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Test
    void validatesDiscordWebhookUrlsStrictlyInProductionMode() {
        assertTrue(DiscordWebhookService.isAllowedWebhookUrl("https://discord.com/api/webhooks/123456/abcdef", false));
        assertTrue(DiscordWebhookService.isAllowedWebhookUrl("https://discordapp.com/api/webhooks/123456/abcdef", false));
        assertTrue(DiscordWebhookService.isAllowedWebhookUrl("https://ptb.discord.com/api/webhooks/123456/abcdef", false));
        assertTrue(DiscordWebhookService.isAllowedWebhookUrl("https://canary.discord.com/api/webhooks/123456/abcdef", false));

        assertFalse(DiscordWebhookService.isAllowedWebhookUrl("http://discord.com/api/webhooks/123456/abcdef", false));
        assertFalse(DiscordWebhookService.isAllowedWebhookUrl("https://evil.example.com/api/webhooks/123/abc", false));
        assertFalse(DiscordWebhookService.isAllowedWebhookUrl("https://discord.com/channels/123/456", false));
        assertFalse(DiscordWebhookService.isAllowedWebhookUrl("http://127.0.0.1:8080/api/webhooks/1", false));
        assertFalse(DiscordWebhookService.isAllowedWebhookUrl("", false));
        assertFalse(DiscordWebhookService.isAllowedWebhookUrl(null, false));
    }

    @Test
    void sendsPaymentSuccessEmbedToMainWebhookAndAuditAlertsToAuditWebhook() throws Exception {
        CountDownLatch mainLatch = new CountDownLatch(1);
        CountDownLatch auditLatch = new CountDownLatch(1);
        AtomicReference<JsonObject> mainPayload = new AtomicReference<>();
        AtomicReference<JsonObject> auditPayload = new AtomicReference<>();

        server.createContext("/api/webhooks/main", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            mainPayload.set(JsonParser.parseString(body).getAsJsonObject());
            respond(ex, 204, "");
            mainLatch.countDown();
        });
        server.createContext("/api/webhooks/audit", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            auditPayload.set(JsonParser.parseString(body).getAsJsonObject());
            respond(ex, 204, "");
            auditLatch.countDown();
        });

        service.sendPaymentSuccess("Steve", "uuid-1", PaymentType.BANKING, "SEPAY", 100_000, 150, "SEPAY:SP000001:tx1", false);
        service.sendAuditError("PlayerPoints thất bại", "PlayerPoints.give returned false");

        assertTrue(mainLatch.await(5, TimeUnit.SECONDS), "Main webhook was not called");
        assertTrue(auditLatch.await(5, TimeUnit.SECONDS), "Audit webhook was not called");

        JsonObject mainEmbed = mainPayload.get().getAsJsonArray("embeds").get(0).getAsJsonObject();
        assertEquals(config.successColor, mainEmbed.get("color").getAsInt());
        assertEquals("TestMC", mainEmbed.getAsJsonObject("footer").get("text").getAsString());
        assertTrue(mainEmbed.toString().contains("Steve"));
        assertTrue(mainEmbed.toString().contains("SEPAY"));
        assertTrue(mainEmbed.toString().contains("SEPAY:SP000001:tx1"));

        JsonObject auditEmbed = auditPayload.get().getAsJsonArray("embeds").get(0).getAsJsonObject();
        assertEquals(config.errorColor, auditEmbed.get("color").getAsInt());
        assertTrue(auditEmbed.get("title").getAsString().contains("[SimpPay-Audit]"));
        assertTrue(auditEmbed.get("description").getAsString().contains("PlayerPoints.give"));
    }

    @Test
    void auditFallsBackToMainWebhookWhenAuditUrlBlankAndRetriesOnHttp503() throws Exception {
        config.auditWebhookUrl = "";
        AtomicInteger attempts = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(1);

        server.createContext("/api/webhooks/main", ex -> {
            int n = attempts.incrementAndGet();
            ex.getRequestBody().readAllBytes();
            if (n == 1) {
                respond(ex, 503, "Service Unavailable");
            } else {
                respond(ex, 204, "");
                latch.countDown();
            }
        });

        service.sendAuditWarning("Khách chuyển thiếu tiền", "Expected 50000, got 10000");
        assertTrue(latch.await(6, TimeUnit.SECONDS), "Retry after HTTP 503 did not complete");
        assertEquals(2, attempts.get());
    }

    @Test
    void respectsEnabledAndChannelFlags() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        server.createContext("/api/webhooks/main", ex -> {
            calls.incrementAndGet();
            ex.getRequestBody().readAllBytes();
            respond(ex, 204, "");
        });

        config.enabled = false;
        service.sendPaymentSuccess("Alex", "u", PaymentType.BANKING, "PAYOS", 50_000, 75, "ref", false);

        config.enabled = true;
        config.notifyBank = false;
        service.sendPaymentSuccess("Alex", "u", PaymentType.BANKING, "PAYOS", 50_000, 75, "ref", false);

        config.notifyAuditAlerts = false;
        service.sendAuditError("Error", "Details");

        service.shutdown();
        assertEquals(0, calls.get());
    }
}
