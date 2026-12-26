package org.simpmc.simppay.handler.banking.payos;

import com.google.gson.JsonSyntaxException;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.banking.PayosConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.bank.payos.PayosAdapter;
import org.simpmc.simppay.event.PaymentBankPromptEvent;
import org.simpmc.simppay.event.PaymentQueueSuccessEvent;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.handler.banking.data.BankingData;
import org.simpmc.simppay.handler.banking.payos.data.PayosPayment;
import org.simpmc.simppay.handler.banking.payos.data.PayosResponse;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.service.OrderIDService;
import org.simpmc.simppay.util.GsonUtil;
import org.simpmc.simppay.util.HashUtils;
import org.simpmc.simppay.util.MessageUtil;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class PayosHandler implements PaymentHandler {
    private static final String DEFAULT_API_BASE = "https://api-merchant.payos.vn";
    String RETURN_CANCEL_URl = "https://payos.vn";

    private final String apiBaseUrl;
    private final Supplier<PayosConfig> payosConfigSupplier;
    private final Supplier<BankingConfig> bankingConfigSupplier;
    private final LongSupplier orderIdSupplier;

    public PayosHandler() {
        this(
                DEFAULT_API_BASE,
                () -> ConfigManager.getInstance().getConfig(PayosConfig.class),
                () -> ConfigManager.getInstance().getConfig(BankingConfig.class),
                OrderIDService::getNextId
        );
    }

    PayosHandler(
            String apiBaseUrl,
            Supplier<PayosConfig> payosConfigSupplier,
            Supplier<BankingConfig> bankingConfigSupplier,
            LongSupplier orderIdSupplier
    ) {
        this.apiBaseUrl = apiBaseUrl;
        this.payosConfigSupplier = payosConfigSupplier;
        this.bankingConfigSupplier = bankingConfigSupplier;
        this.orderIdSupplier = orderIdSupplier;
    }

    @Override
    public PaymentStatus processPayment(Payment payment) {
        // Create payment through payos and call queue success event, ref id should contain payos payment link id
        BankingDetail detail = (BankingDetail) payment.getDetail();

        HttpResult httpResult = requestTransaction(detail);
        if (httpResult == null) {
            MessageUtil.debug("[PayOS-ProcessPayment] Request returned null");
            return PaymentStatus.FAILED;
        }
        PayosResponse request = parseResponse(httpResult.body());
        if (request == null) {
            MessageUtil.debug("[PayOS-ProcessPayment] Unparseable response (HTTP " + httpResult.statusCode() + ")");
            return PaymentStatus.FAILED;
        }
        if ("231".equals(request.getCode())) {
            MessageUtil.info("[PayOS-ProcessPayment] Payment orderCode already exists (code 231). "
                    + "Lỗi này xảy ra khi bạn reset config và mất file last_id.txt, hãy lên cổng PayOS tìm lại orderCode mới nhất và điền vào last_id.txt");
            MessageUtil.debug("[PayOS-ProcessPayment]" + request);
            return PaymentStatus.EXIST;
        }
        if (request.getData() == null) {
            MessageUtil.debug("[PayOS-ProcessPayment] Request data is null: " + request);
            return PaymentStatus.FAILED;
        }
        PaymentStatus status = PayosAdapter.getStatus(request.getData().getStatus());
        if (status == PaymentStatus.FAILED) {
            MessageUtil.debug("[PayOS-ProcessPayment]" + request);
            return PaymentStatus.FAILED;
        }
        // this means PayOS accepted the payment link creation
        if (status == PaymentStatus.PENDING) {
            MessageUtil.debug("[PayOS-ProcessPayment]" + request);
            String refID = request.getData().getPaymentLinkId();
            if (isBlank(refID)) {
                MessageUtil.debug("[PayOS-ProcessPayment] Missing paymentLinkId in response: " + request);
                return PaymentStatus.FAILED;
            }
            payment.getDetail().setRefID(refID);

            // If player ran /bank cancel while the create POST was in flight, cancel immediately on PayOS
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin != null && plugin.getPaymentService() != null
                    && plugin.getPaymentService().consumePendingCancel(payment.getPaymentID())) {
                MessageUtil.debug("[PayOS-ProcessPayment] Pending cancel detected during creation, cancelling " + refID);
                PaymentStatus cancelStatus = cancel(payment);
                if (cancelStatus == PaymentStatus.CANCELLED) {
                    return PaymentStatus.CANCELLED;
                }
                // If PayOS cancel failed or order was somehow paid, continue tracking/polling so no money is lost
            }

            UUID qrRecipient = detail.isGift() ? detail.getGiftSenderUUID() : payment.getPlayerUUID();
            BankingData bankData = BankingData.builder()
                    .bin(request.getData().getBin())
                    .playerUUID(qrRecipient)
                    .desc(request.getData().getDescription())
                    .amount(request.getData().getAmount())
                    .url(request.getData().getCheckoutUrl())
                    .accountNumber(request.getData().getAccountNumber())
                    .qrString(request.getData().getQrCode())
                    .build();

            if (plugin != null) {
                if (plugin.getPendingOrderRecoveryService() != null) {
                    BankingConfig bCfg = bankingConfigSupplier.get();
                    int timeoutSec = bCfg != null && bCfg.bankingTimeout > 0 ? bCfg.bankingTimeout : 300;
                    long now = System.currentTimeMillis();
                    plugin.getPendingOrderRecoveryService().recordPending(
                            payment,
                            "PAYOS",
                            org.simpmc.simppay.service.PendingOrderRecoveryService.resolveCurrentServerId(),
                            now,
                            now + (timeoutSec * 1000L)
                    );
                }
                plugin.getPaymentService().getPayments().putIfAbsent(payment.getPaymentID(), payment);
                plugin.getFoliaLib().getScheduler().runNextTick(task -> {
                    Bukkit.getPluginManager().callEvent(new PaymentQueueSuccessEvent(payment));
                    Bukkit.getPluginManager().callEvent(new PaymentBankPromptEvent(bankData));
                });
            }
            return PaymentStatus.PENDING;
        }
        MessageUtil.debug("[PayOS-ProcessPayment]" + request);
        // default to failed if other status codes
        return PaymentStatus.FAILED;
    }

    @Override
    public PaymentResult getTransactionResult(PaymentDetail detail) {
        if (detail == null || isBlank(detail.getRefID())) {
            return new PaymentResult(PaymentStatus.FAILED, 0, null);
        }
        HttpResult httpResult = getTransactionStatus(detail.getRefID());
        if (httpResult == null) {
            MessageUtil.debug("[PayOS-GetTransactionStatus] Network error, keeping PENDING");
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }
        // Treat HTTP 429 (rate limit) and 5xx (gateway/server errors) as transient
        if (httpResult.statusCode() == 429 || httpResult.statusCode() >= 500) {
            MessageUtil.debug("[PayOS-GetTransactionStatus] Transient HTTP " + httpResult.statusCode() + ", keeping PENDING");
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }
        PayosResponse res = parseResponse(httpResult.body());
        if (res == null) {
            MessageUtil.debug("[PayOS-GetTransactionStatus] Unparseable body (HTTP " + httpResult.statusCode() + "), keeping PENDING");
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }
        if ("231".equals(res.getCode())) {
            MessageUtil.debug("[PayOS-GetTransactionStatus] Payment id exist: " + res);
            return new PaymentResult(PaymentStatus.EXIST, 0, null);
        }
        if ("101".equals(res.getCode())) {
            MessageUtil.debug("[PayOS-GetTransactionStatus] Payment link does not exist (code 101): " + res);
            return new PaymentResult(PaymentStatus.FAILED, 0, null);
        }
        if (res.getData() == null) {
            // Do not prematurely fail an active payment on transient non-00 responses (e.g. rate limit code)
            MessageUtil.debug("[PayOS-GetTransactionStatus] Data is null (HTTP " + httpResult.statusCode() + ", code " + res.getCode() + "), keeping PENDING");
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }
        MessageUtil.debug("[PayOS-GetTransactionStatus]" + res);
        PaymentStatus paymentStatus = PayosAdapter.getStatus(res.getData().getStatus());
        if (paymentStatus == PaymentStatus.SUCCESS) {
            long expectedAmount = (long) detail.getAmount();
            long apiAmount = (long) res.getData().getAmount();
            long amountPaid = res.getData().getAmountPaid();
            long amountRemaining = res.getData().getAmountRemaining();

            if (apiAmount > 0 && expectedAmount > 0 && apiAmount != expectedAmount) {
                MessageUtil.info("[PayOS-GetTransactionStatus] Order amount mismatch! expected=" + expectedAmount
                        + ", apiAmount=" + apiAmount + ", refID=" + detail.getRefID());
                return new PaymentResult(PaymentStatus.FAILED, 0, null);
            }
            if (amountRemaining > 0 || (amountPaid > 0 && amountPaid < expectedAmount)) {
                MessageUtil.info("[PayOS-GetTransactionStatus] Order marked PAID but underpaid! expected=" + expectedAmount
                        + ", amountPaid=" + amountPaid + ", amountRemaining=" + amountRemaining + ", refID=" + detail.getRefID());
                return new PaymentResult(PaymentStatus.PENDING, (int) Math.min(amountPaid, Integer.MAX_VALUE), res.getData().getCheckoutUrl());
            }
            if (!isBlank(res.getData().getPaymentLinkId())) {
                detail.setRefID(res.getData().getPaymentLinkId().trim());
            }
        }
        return new PaymentResult(paymentStatus, (int) Math.min((long) res.getData().getAmount(), Integer.MAX_VALUE), res.getData().getCheckoutUrl());
    }

    @Override
    public PaymentStatus cancel(Payment payment) {
        if (payment == null || payment.getDetail() == null || isBlank(payment.getDetail().getRefID())) {
            MessageUtil.debug("[PayOS-Cancel] Payment or refID is null");
            return PaymentStatus.FAILED;
        }
        HttpResult httpResult = cancelRequest(payment.getDetail().getRefID());
        if (httpResult != null) {
            PayosResponse response = parseResponse(httpResult.body());
            if (response != null && response.getData() != null) {
                MessageUtil.debug("[PayOS-Cancel]" + response);
                PaymentStatus status = PayosAdapter.getStatus(response.getData().getStatus());
                if (status == PaymentStatus.CANCELLED || status == PaymentStatus.EXPIRED) {
                    return PaymentStatus.CANCELLED;
                }
                if (status == PaymentStatus.SUCCESS) {
                    // Order was already PAID on PayOS! Never drop it.
                    return PaymentStatus.SUCCESS;
                }
            }
        }

        // Cancel call failed or returned null data (e.g., already PAID or already CANCELLED on PayOS).
        // Query authoritative status so an already-paid order is NEVER dropped.
        PaymentResult current = getTransactionResult(payment.getDetail());
        if (current != null) {
            if (current.getStatus() == PaymentStatus.SUCCESS) {
                return PaymentStatus.SUCCESS;
            }
            if (current.getStatus() == PaymentStatus.CANCELLED || current.getStatus() == PaymentStatus.EXPIRED) {
                return PaymentStatus.CANCELLED;
            }
        }
        return PaymentStatus.FAILED;
    }

    private HttpResult getTransactionStatus(String paymentID) {
        PayosConfig config = payosConfigSupplier.get();
        if (config == null || isBlank(config.apiKey) || isBlank(config.clientId)) {
            return null;
        }
        String url = apiBaseUrl + "/v2/payment-requests/" + URLEncoder.encode(paymentID, StandardCharsets.UTF_8);
        try {
            return get(url, config);
        } catch (IOException e) {
            MessageUtil.debug("[PayOS-GetTransactionStatus] IO error: " + e.getMessage());
            return null;
        }
    }

    private HttpResult cancelRequest(String paymentID) {
        PayosConfig config = payosConfigSupplier.get();
        if (config == null || isBlank(config.apiKey) || isBlank(config.clientId)) {
            return null;
        }
        String url = apiBaseUrl + "/v2/payment-requests/" + URLEncoder.encode(paymentID, StandardCharsets.UTF_8) + "/cancel";
        try {
            return post(url, config, "{\n" +
                    "    \"cancellationReason\": \"Changed my mind\"\n" +
                    "}");
        } catch (IOException e) {
            MessageUtil.debug("[PayOS-Cancel] IO error: " + e.getMessage());
            return null;
        }
    }

    private HttpResult requestTransaction(BankingDetail bank) {
        PayosConfig config = payosConfigSupplier.get();
        BankingConfig bankConfig = bankingConfigSupplier.get();

        if (config == null || isBlank(config.apiKey) || isBlank(config.clientId) || isBlank(config.checksumKey)) {
            MessageUtil.info("[PayOS-RequestTransaction] API key, client ID, or checksum key is not set");
            return null;
        }
        int timeoutSeconds = bankConfig != null && bankConfig.bankingTimeout > 0 ? bankConfig.bankingTimeout : 300;
        String base = apiBaseUrl + "/v2/payment-requests";
        try {
            long orderId = orderIdSupplier.getAsLong();
            long amount = (long) bank.getAmount();
            String valuetoBeHashed = String.format(
                    Locale.ROOT,
                    "amount=%d&cancelUrl=%s&description=%s&orderCode=%d&returnUrl=%s",
                    amount,
                    RETURN_CANCEL_URl,
                    "payos",
                    orderId,
                    RETURN_CANCEL_URl
            );
            String hash = HashUtils.hmacSha256Hex(config.checksumKey, valuetoBeHashed);
            MessageUtil.debug("[PayOS-RequestTransaction] Hash: " + hash);
            PayosPayment payosPayment = PayosPayment.builder()
                    .amount(amount)
                    .cancelUrl(RETURN_CANCEL_URl)
                    .returnUrl(RETURN_CANCEL_URl)
                    .description("payos")
                    .orderCode(orderId)
                    .signature(hash)
                    .expiredAt((System.currentTimeMillis() / 1000L) + timeoutSeconds)
                    .build();

            String payload = GsonUtil.getGson().toJson(payosPayment, PayosPayment.class);
            MessageUtil.debug("[PayOS-RequestTransaction] Payload: " + payload);
            HttpResult response = post(base, config, payload);
            MessageUtil.debug("[PayOS-RequestTransaction] Response (HTTP " + response.statusCode() + "): " + response.body());
            return response;
        } catch (Exception e) {
            MessageUtil.info("[PayOS-RequestTransaction] Failed to create transaction: " + e.getMessage());
            return null;
        }
    }

    private static PayosResponse parseResponse(String body) {
        if (isBlank(body)) {
            return null;
        }
        try {
            return GsonUtil.getGson().fromJson(body, PayosResponse.class);
        } catch (JsonSyntaxException e) {
            MessageUtil.debug("[PayOS] Invalid JSON response: " + e.getMessage());
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private @NotNull HttpResult post(String base, PayosConfig config, String payload) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) (new URL(base)).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setRequestProperty("x-api-key", config.apiKey);
            connection.setRequestProperty("x-client-id", config.clientId);
            connection.setRequestProperty("x-partner-code", "simpmc");
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setDoOutput(true);
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(7000);

            try (var outputStream = connection.getOutputStream()) {
                outputStream.write(payload.getBytes(StandardCharsets.UTF_8));
                outputStream.flush();
            }

            return readResponse(connection);
        } finally {
            connection.disconnect();
        }
    }

    private @NotNull HttpResult get(String base, PayosConfig config) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) (new URL(base)).openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setRequestProperty("x-api-key", config.apiKey);
            connection.setRequestProperty("x-client-id", config.clientId);
            connection.setRequestProperty("x-partner-code", "simpmc");
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(7000);

            return readResponse(connection);
        } finally {
            connection.disconnect();
        }
    }

    private @NotNull HttpResult readResponse(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) {
            return new HttpResult(status, "");
        }
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            return new HttpResult(status, reader.lines().collect(Collectors.joining()));
        }
    }

    private record HttpResult(int statusCode, String body) {
    }
}
