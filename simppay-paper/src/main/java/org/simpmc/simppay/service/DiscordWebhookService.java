package org.simpmc.simppay.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.DiscordConfig;
import org.simpmc.simppay.data.PaymentType;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Asynchronous Discord Webhook client for payment receipts and real-money {@code [SimpPay-Audit]} alerts.
 * Uses a single-threaded bounded queue so bursts never block server ticks or exhaust memory.
 */
public class DiscordWebhookService {
    private static final Set<String> ALLOWED_DISCORD_HOSTS = Set.of(
            "discord.com",
            "discordapp.com",
            "ptb.discord.com",
            "canary.discord.com"
    );
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 10_000;
    private static final long MAX_RETRY_AFTER_MS = 5_000L;

    private final Supplier<DiscordConfig> configSupplier;
    private final boolean allowLocalhostForTests;
    private final ExecutorService executor;

    public DiscordWebhookService() {
        this(() -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(DiscordConfig.class)
                : null, false);
    }

    DiscordWebhookService(Supplier<DiscordConfig> configSupplier, boolean allowLocalhostForTests) {
        this.configSupplier = configSupplier;
        this.allowLocalhostForTests = allowLocalhostForTests;
        this.executor = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(128),
                runnable -> {
                    Thread t = new Thread(runnable, "SimpPay-DiscordWebhook");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy()
        );
    }

    public void sendPaymentSuccess(
            String playerName,
            String playerUuid,
            PaymentType paymentType,
            String provider,
            double amountVnd,
            long coinsGranted,
            String refId,
            boolean wrongPrice
    ) {
        DiscordConfig config = configSupplier.get();
        if (config == null || !config.enabled || !config.notifySuccess) {
            return;
        }
        if (paymentType == PaymentType.BANKING && !config.notifyBank) {
            return;
        }
        if (paymentType == PaymentType.CARD && !config.notifyCard) {
            return;
        }
        String url = normalizeUrl(config.webhookUrl);
        if (!isAllowedWebhookUrl(url, allowLocalhostForTests)) {
            return;
        }

        String title = paymentType == PaymentType.BANKING
                ? "💳 Nạp chuyển khoản thành công"
                : (wrongPrice ? "🎴 Nạp thẻ thành công (Sai mệnh giá)" : "🎴 Nạp thẻ thành công");
        int color = wrongPrice ? config.warningColor : config.successColor;
        String safePlayer = (playerName != null && !playerName.isBlank()) ? playerName : String.valueOf(playerUuid);
        String formattedAmount = String.format("%,.0fđ", amountVnd);

        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("color", clampColor(color));
        embed.addProperty("timestamp", Instant.now().toString());

        JsonArray fields = new JsonArray();
        fields.add(field("Người chơi", "`" + safePlayer + "`", true));
        fields.add(field("Cổng thanh toán", "`" + (provider != null ? provider : String.valueOf(paymentType)) + "`", true));
        fields.add(field("Số tiền", "**" + formattedAmount + "**", true));
        fields.add(field("Xu đã cộng", "**" + String.format("%,d", coinsGranted) + " xu**", true));
        if (refId != null && !refId.isBlank()) {
            fields.add(field("Mã tham chiếu", "`" + truncate(refId, 128) + "`", false));
        }
        embed.add("fields", fields);
        embed.add("footer", footer(config.serverName));

        String payload = wrapEmbed(embed).toString();
        enqueue(url, payload);
    }

    public void sendAuditWarning(String title, String details) {
        sendAudit(title, details, false);
    }

    public void sendAuditError(String title, String details) {
        sendAudit(title, details, true);
    }

    private void sendAudit(String title, String details, boolean severe) {
        DiscordConfig config = configSupplier.get();
        if (config == null || !config.enabled || !config.notifyAuditAlerts) {
            return;
        }
        String targetUrl = normalizeUrl(config.auditWebhookUrl);
        if (targetUrl.isEmpty()) {
            targetUrl = normalizeUrl(config.webhookUrl);
        }
        if (!isAllowedWebhookUrl(targetUrl, allowLocalhostForTests)) {
            return;
        }

        JsonObject embed = new JsonObject();
        embed.addProperty("title", (severe ? "🚨 [SimpPay-Audit] " : "⚠️ [SimpPay-Audit] ") + truncate(title, 200));
        embed.addProperty("description", truncate(details, 3500));
        embed.addProperty("color", clampColor(severe ? config.errorColor : config.warningColor));
        embed.addProperty("timestamp", Instant.now().toString());
        embed.add("footer", footer(config.serverName));

        enqueue(targetUrl, wrapEmbed(embed).toString());
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    private void enqueue(String webhookUrl, String jsonPayload) {
        if (executor.isShutdown()) {
            return;
        }
        executor.execute(() -> postWithSingleRetry(webhookUrl, jsonPayload));
    }

    boolean postWithSingleRetry(String webhookUrl, String jsonPayload) {
        int status = postOnce(webhookUrl, jsonPayload);
        if (status >= 200 && status < 300) {
            return true;
        }
        if (status == 429 || status >= 500) {
            try {
                Thread.sleep(Math.min(1_500L, MAX_RETRY_AFTER_MS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            int retryStatus = postOnce(webhookUrl, jsonPayload);
            return retryStatus >= 200 && retryStatus < 300;
        }
        return false;
    }

    private int postOnce(String webhookUrl, String jsonPayload) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(webhookUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "SimpPay-Minecraft-Plugin");

            byte[] bytes = jsonPayload.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            if (code == 429) {
                String retryAfter = conn.getHeaderField("Retry-After");
                if (retryAfter != null) {
                    try {
                        long waitMs = Math.min(MAX_RETRY_AFTER_MS, (long) (Double.parseDouble(retryAfter.trim()) * 1000L));
                        if (waitMs > 0) {
                            Thread.sleep(waitMs);
                        }
                    } catch (NumberFormatException ignored) {
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            return code;
        } catch (IOException e) {
            logWarning("[SimpPay-Discord] Failed to send webhook: " + e.getMessage());
            return -1;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static boolean isAllowedWebhookUrl(String url, boolean allowLocalhost) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
            String path = uri.getPath() != null ? uri.getPath() : "";
            if (allowLocalhost && ("127.0.0.1".equals(host) || "localhost".equals(host))
                    && ("http".equals(scheme) || "https".equals(scheme))) {
                return true;
            }
            return "https".equals(scheme)
                    && ALLOWED_DISCORD_HOSTS.contains(host)
                    && path.startsWith("/api/webhooks/");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static JsonObject wrapEmbed(JsonObject embed) {
        JsonObject root = new JsonObject();
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        root.add("embeds", embeds);
        return root;
    }

    private static JsonObject field(String name, String value, boolean inline) {
        JsonObject f = new JsonObject();
        f.addProperty("name", name);
        f.addProperty("value", value);
        f.addProperty("inline", inline);
        return f;
    }

    private static JsonObject footer(String serverName) {
        JsonObject f = new JsonObject();
        f.addProperty("text", (serverName != null && !serverName.isBlank()) ? truncate(serverName, 100) : "SimpPay");
        return f;
    }

    private static int clampColor(int color) {
        return Math.max(0, Math.min(0xFFFFFF, color));
    }

    private static String normalizeUrl(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String truncate(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        return raw.length() <= maxLen ? raw : raw.substring(0, maxLen - 3) + "...";
    }

    private static void logWarning(String msg) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning(msg);
        }
    }
}
