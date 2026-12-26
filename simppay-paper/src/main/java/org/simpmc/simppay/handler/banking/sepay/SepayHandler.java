package org.simpmc.simppay.handler.banking.sepay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import org.bukkit.Bukkit;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.banking.SepayConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.event.PaymentBankPromptEvent;
import org.simpmc.simppay.event.PaymentQueueSuccessEvent;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.handler.banking.data.BankingData;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.service.OrderIDService;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.qrcode.vietqr.VietQr;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * SePay VietQR banking payment handler supporting SePay API v2 (default, including Sandbox)
 * and SePay API v1 legacy endpoints using the same Bearer API token.
 */
public class SepayHandler implements PaymentHandler {
    public static final String DEFAULT_API_BASE = "https://userapi.sepay.vn/v2";
    private static final String VIETQR_IMAGE_BASE = "https://vietqr.app/img";
    private static final String SETTLED_REF_PREFIX = "SEPAY:";
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter SEPAY_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final long CACHE_TTL_MILLIS = 2_000L;
    private static final long CLOCK_SKEW_TOLERANCE_MILLIS = 120_000L; // 2 minutes tolerance for minor clock skew
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 15_000;

    private final Supplier<SepayConfig> sepayConfigSupplier;
    private final Supplier<BankingConfig> bankingConfigSupplier;
    private final LongSupplier orderIdSupplier;
    private final LongSupplier clockMillis;
    private final Predicate<String> dbRefExistsCheck;

    private final ConcurrentHashMap<String, PendingOrder> pendingOrders = new ConcurrentHashMap<>();
    private final org.simpmc.simppay.util.BoundedConcurrentSet<String> settledOrderCodes = new org.simpmc.simppay.util.BoundedConcurrentSet<>(20_000);
    private final org.simpmc.simppay.util.BoundedConcurrentSet<String> cancelledOrders = new org.simpmc.simppay.util.BoundedConcurrentSet<>(20_000);
    private final org.simpmc.simppay.util.BoundedConcurrentSet<String> claimedTransactionKeys = new org.simpmc.simppay.util.BoundedConcurrentSet<>(20_000);
    private final org.simpmc.simppay.util.BoundedConcurrentSet<String> underpaidAuditLogged = new org.simpmc.simppay.util.BoundedConcurrentSet<>(10_000);

    private final Object fetchLock = new Object();
    private volatile long lastFetchMillis = 0L;
    private volatile String lastCacheKey = "";
    private volatile List<SepayTransaction> cachedTransactions = Collections.emptyList();

    public SepayHandler() {
        this(
                () -> ConfigManager.getInstance().getConfig(SepayConfig.class),
                () -> ConfigManager.getInstance().getConfig(BankingConfig.class),
                OrderIDService::getNextId,
                System::currentTimeMillis,
                SepayHandler::defaultDbRefExists
        );
    }

    SepayHandler(
            Supplier<SepayConfig> sepayConfigSupplier,
            Supplier<BankingConfig> bankingConfigSupplier,
            LongSupplier orderIdSupplier,
            LongSupplier clockMillis,
            Predicate<String> dbRefExistsCheck
    ) {
        this.sepayConfigSupplier = sepayConfigSupplier;
        this.bankingConfigSupplier = bankingConfigSupplier;
        this.orderIdSupplier = orderIdSupplier;
        this.clockMillis = clockMillis;
        this.dbRefExistsCheck = dbRefExistsCheck;
    }

    private static boolean defaultDbRefExists(String refId) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getDatabaseService() == null || plugin.getDatabaseService().getPaymentLogService() == null) {
            return false;
        }
        return plugin.getDatabaseService().getPaymentLogService().existsBankingRefIdOrOrderPrefix(refId);
    }

    @Override
    public PaymentStatus processPayment(Payment payment) {
        if (payment == null || !(payment.getDetail() instanceof BankingDetail detail)) {
            return PaymentStatus.FAILED;
        }
        SepayConfig config = sepayConfigSupplier.get();
        if (!isConfigValid(config)) {
            logWarning("[SePay-ProcessPayment] SePay configuration is incomplete (check api-token, bank-bin, account-number in banking/sepay/sepay-config.yml)");
            return PaymentStatus.FAILED;
        }

        double rawAmount = detail.getAmount();
        if (!Double.isFinite(rawAmount) || rawAmount < 1000.0 || rawAmount > 500_000_000.0) {
            MessageUtil.debug("[SePay-ProcessPayment] Invalid banking amount: " + rawAmount);
            return PaymentStatus.FAILED;
        }
        long expectedAmount = Math.round(rawAmount);

        String prefix = normalizePrefix(config.descriptionPrefix);
        long orderId = orderIdSupplier.getAsLong();
        String orderCode = prefix + String.format(Locale.ROOT, "%06d", orderId);

        String bankBin = config.bankBin.trim();
        String accountNumber = config.accountNumber.trim();
        String qrString = VietQr.getVietQr(bankBin, accountNumber, String.valueOf(expectedAmount), orderCode);
        if (isBlank(qrString)) {
            logWarning("[SePay-ProcessPayment] Failed to generate VietQR string for bankBin=" + bankBin + ", accountNumber=" + accountNumber);
            return PaymentStatus.FAILED;
        }

        BankingConfig bankingConfig = bankingConfigSupplier.get();
        int timeoutSeconds = bankingConfig != null && bankingConfig.bankingTimeout > 0 ? bankingConfig.bankingTimeout : 300;
        long now = clockMillis.getAsLong();
        PendingOrder order = new PendingOrder(orderCode, expectedAmount, now, now + (timeoutSeconds * 1000L));

        if (pendingOrders.putIfAbsent(orderCode, order) != null) {
            MessageUtil.debug("[SePay-ProcessPayment] Duplicate active orderCode: " + orderCode);
            return PaymentStatus.EXIST;
        }

        detail.setRefID(orderCode);
        detail.setDescription(orderCode);
        detail.setQRCode(qrString);

        // If player ran /bank cancel while creation was in flight, cancel cleanly before emitting QR
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getPaymentService() != null
                && plugin.getPaymentService().consumePendingCancel(payment.getPaymentID())) {
            synchronized (order) {
                order.cancelled = true;
            }
            pendingOrders.remove(orderCode, order);
            cancelledOrders.add(orderCode);
            return PaymentStatus.CANCELLED;
        }

        String checkoutUrl = buildQrImageUrl(config, expectedAmount, orderCode);
        UUID qrRecipient = detail.isGift() ? detail.getGiftSenderUUID() : payment.getPlayerUUID();
        BankingData bankData = BankingData.builder()
                .bin(bankBin)
                .playerUUID(qrRecipient)
                .desc(orderCode)
                .amount(expectedAmount)
                .url(checkoutUrl)
                .accountNumber(accountNumber)
                .qrString(qrString)
                .build();

        if (plugin != null) {
            if (plugin.getPendingOrderRecoveryService() != null) {
                plugin.getPendingOrderRecoveryService().recordPending(
                        payment,
                        "SEPAY",
                        org.simpmc.simppay.service.PendingOrderRecoveryService.resolveCurrentServerId(),
                        now,
                        now + (timeoutSeconds * 1000L)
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

    /**
     * Restores an in-flight SePay pending order into memory after a server crash or restart
     * so normal polling preserves the exact original created/expiry timestamps.
     */
    public void restorePendingOrder(String orderCode, long expectedAmount, long createdAtMillis, long expiresAtMillis) {
        if (isBlank(orderCode) || expectedAmount <= 0L) {
            return;
        }
        String cleanCode = orderCode.trim();
        cancelledOrders.remove(cleanCode);
        pendingOrders.putIfAbsent(cleanCode, new PendingOrder(cleanCode, expectedAmount, createdAtMillis, expiresAtMillis));
    }

    @Override
    public PaymentResult getTransactionResult(PaymentDetail detail) {
        if (detail == null || isBlank(detail.getRefID())) {
            return new PaymentResult(PaymentStatus.FAILED, 0, null);
        }
        String refId = detail.getRefID().trim();
        if (refId.startsWith(SETTLED_REF_PREFIX) || settledOrderCodes.contains(refId)) {
            return new PaymentResult(PaymentStatus.SUCCESS, (int) Math.min(Math.round(detail.getAmount()), Integer.MAX_VALUE), refId);
        }
        if (cancelledOrders.contains(refId)) {
            return new PaymentResult(PaymentStatus.CANCELLED, 0, null);
        }
        PendingOrder order = pendingOrders.get(refId);
        if (order == null) {
            return new PaymentResult(PaymentStatus.FAILED, 0, null);
        }

        SepayConfig config = sepayConfigSupplier.get();
        if (!isConfigValid(config)) {
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }

        long now = clockMillis.getAsLong();
        boolean expired = now > order.expiresAtMillis;

        // If expired, bypass cache for one final authoritative check before expiring
        FetchResult fetch = fetchRecentTransactions(config, expired);
        if (!fetch.ok()) {
            // Transient network/429/5xx error: keep PENDING so real money is never dropped
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }

        PaymentResult matched = matchOrder(order, detail, config, fetch.transactions());
        if (matched != null) {
            return matched;
        }

        if (expired) {
            synchronized (order) {
                if (order.settled) {
                    return new PaymentResult(PaymentStatus.SUCCESS, (int) Math.min(Math.round(detail.getAmount()), Integer.MAX_VALUE), detail.getRefID());
                }
                if (order.cancelled) {
                    return new PaymentResult(PaymentStatus.CANCELLED, 0, null);
                }
                order.cancelled = true;
            }
            pendingOrders.remove(refId, order);
            return new PaymentResult(PaymentStatus.EXPIRED, 0, null);
        }
        return new PaymentResult(PaymentStatus.PENDING, 0, null);
    }

    /**
     * Authoritative admin reconciliation lookup for an expired or post-restart SePay order code.
     * Bypasses the in-memory pending map and queries SePay's live recent transactions while preserving
     * all verification layers (incoming-only, account/VA match, strict order-code boundary match,
     * persistent DB ref_id deduplication, and underpayment protection).
     */
    public PaymentResult reconcileOrder(String rawOrderCode, long minExpectedAmount, BankingDetail detail) {
        if (isBlank(rawOrderCode) || detail == null) {
            return new PaymentResult(PaymentStatus.FAILED, 0, null);
        }
        String orderCode = rawOrderCode.trim();
        if (settledOrderCodes.contains(orderCode)) {
            return new PaymentResult(PaymentStatus.EXIST, 0, null);
        }
        if (dbRefExistsCheck != null && dbRefExistsCheck.test(orderCode)) {
            return new PaymentResult(PaymentStatus.EXIST, 0, null);
        }
        SepayConfig config = sepayConfigSupplier.get();
        if (!isConfigValid(config)) {
            return new PaymentResult(PaymentStatus.INVALID, 0, null);
        }
        FetchResult fetch = fetchRecentTransactions(config, true);
        if (!fetch.ok()) {
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }
        long expected = Math.max(0L, minExpectedAmount);
        PendingOrder synthetic = new PendingOrder(orderCode, expected, 0L, Long.MAX_VALUE);
        detail.setAmount((double) expected);
        detail.setRefID(orderCode);
        PaymentResult matched = matchOrder(synthetic, detail, config, fetch.transactions());
        if (matched != null) {
            return matched;
        }
        return new PaymentResult(PaymentStatus.FAILED, 0, null);
    }

    @Override
    public PaymentStatus cancel(Payment payment) {
        if (payment == null || payment.getDetail() == null || isBlank(payment.getDetail().getRefID())) {
            return PaymentStatus.FAILED;
        }
        String refId = payment.getDetail().getRefID().trim();
        if (refId.startsWith(SETTLED_REF_PREFIX) || settledOrderCodes.contains(refId)) {
            return PaymentStatus.SUCCESS;
        }
        if (cancelledOrders.contains(refId)) {
            return PaymentStatus.CANCELLED;
        }
        PendingOrder order = pendingOrders.get(refId);
        if (order == null) {
            return settledOrderCodes.contains(refId) ? PaymentStatus.SUCCESS : PaymentStatus.CANCELLED;
        }

        SepayConfig config = sepayConfigSupplier.get();
        if (!isConfigValid(config)) {
            return PaymentStatus.FAILED;
        }

        // Always perform a fresh check (bypass cache) before cancelling so an already-paid transfer is NEVER lost!
        FetchResult fetch = fetchRecentTransactions(config, true);
        if (!fetch.ok()) {
            MessageUtil.debug("[SePay-Cancel] Unable to verify SePay before cancel; keeping session active for " + refId);
            return PaymentStatus.FAILED;
        }

        PaymentResult matched = matchOrder(order, payment.getDetail(), config, fetch.transactions());
        if (matched != null && matched.getStatus() == PaymentStatus.SUCCESS) {
            return PaymentStatus.SUCCESS;
        }

        synchronized (order) {
            if (order.settled) {
                return PaymentStatus.SUCCESS;
            }
            order.cancelled = true;
        }
        pendingOrders.remove(refId, order);
        cancelledOrders.add(refId);
        return PaymentStatus.CANCELLED;
    }

    private PaymentResult matchOrder(
            PendingOrder order,
            PaymentDetail detail,
            SepayConfig config,
            List<SepayTransaction> transactions
    ) {
        if (transactions == null || transactions.isEmpty()) {
            return null;
        }
        String expectedAccount = config.accountNumber != null ? config.accountNumber.trim() : "";

        for (SepayTransaction tx : transactions) {
            if (tx == null || tx.amountIn <= 0L || tx.amountOut > 0L) {
                continue;
            }
            if (!isBlank(tx.transferType) && !"in".equalsIgnoreCase(tx.transferType.trim())) {
                continue;
            }
            if (!accountMatches(expectedAccount, tx.accountNumber, tx.subAccount)) {
                continue;
            }
            if (!matchesOrderCode(order.orderCode, tx.code, tx.transactionContent)) {
                continue;
            }
            if (tx.transactionDateMillis != null && tx.transactionDateMillis < order.createdAtMillis - CLOCK_SKEW_TOLERANCE_MILLIS) {
                continue;
            }

            String txKey = buildTransactionKey(tx, order.orderCode);
            String auditRefId = SETTLED_REF_PREFIX + order.orderCode + ":" + txKey;

            if (claimedTransactionKeys.contains(txKey)) {
                continue;
            }
            if (dbRefExistsCheck != null && (dbRefExistsCheck.test(auditRefId) || dbRefExistsCheck.test(order.orderCode))) {
                claimedTransactionKeys.add(txKey);
                continue;
            }

            if (tx.amountIn < order.expectedAmount) {
                String underpayKey = order.orderCode + ":" + txKey;
                if (underpaidAuditLogged.add(underpayKey)) {
                    String msg = "SePay UNDERPAID transfer for order=" + order.orderCode
                            + ": expected=" + order.expectedAmount + "đ, received=" + tx.amountIn
                            + "đ, txId=" + txKey + ", content=\"" + tx.transactionContent
                            + "\". Keeping PENDING; do NOT auto-credit full amount.";
                    logWarning("[SimpPay-Audit] " + msg);
                    notifyDiscordAudit(false, "Khách chuyển thiếu tiền (SePay)", msg);
                }
                continue;
            }

            // Atomically claim the transaction key and finalize the pending order under lock
            synchronized (order) {
                if (order.settled) {
                    return new PaymentResult(PaymentStatus.SUCCESS, (int) Math.min(Math.round(detail.getAmount()), Integer.MAX_VALUE), detail.getRefID());
                }
                if (order.cancelled) {
                    return new PaymentResult(PaymentStatus.CANCELLED, 0, null);
                }
                if (!claimedTransactionKeys.add(txKey)) {
                    continue;
                }
                order.settled = true;
                settledOrderCodes.add(order.orderCode);
                pendingOrders.remove(order.orderCode, order);

                if (tx.amountIn > order.expectedAmount) {
                    if (order.expectedAmount > 0L) {
                        String msg = "SePay OVERPAID transfer for order=" + order.orderCode
                                + ": expected=" + order.expectedAmount + "đ, received=" + tx.amountIn
                                + "đ, txId=" + txKey + ". Crediting actual received amount.";
                        logInfo("[SimpPay-Audit] " + msg);
                        notifyDiscordAudit(false, "Khách chuyển dư tiền (SePay)", msg);
                    }
                    if (detail instanceof BankingDetail bankingDetail) {
                        bankingDetail.setAmount((double) tx.amountIn);
                    } else {
                        detail.setAmount((int) Math.min(tx.amountIn, Integer.MAX_VALUE));
                    }
                }
                detail.setRefID(auditRefId);
            }
            return new PaymentResult(PaymentStatus.SUCCESS, (int) Math.min(tx.amountIn, Integer.MAX_VALUE), txKey);
        }
        return null;
    }

    private FetchResult fetchRecentTransactions(SepayConfig config, boolean forceRefresh) {
        String endpointUrl = buildTransactionsUrl(config);
        String cacheKey = endpointUrl + "|" + config.apiToken.trim();
        long now = clockMillis.getAsLong();
        if (!forceRefresh && lastFetchMillis > 0L && cacheKey.equals(lastCacheKey) && (now - lastFetchMillis) < CACHE_TTL_MILLIS) {
            return FetchResult.success(cachedTransactions);
        }

        synchronized (fetchLock) {
            now = clockMillis.getAsLong();
            if (!forceRefresh && lastFetchMillis > 0L && cacheKey.equals(lastCacheKey) && (now - lastFetchMillis) < CACHE_TTL_MILLIS) {
                return FetchResult.success(cachedTransactions);
            }

            HttpResult httpResult = httpGet(endpointUrl, config.apiToken.trim());
            if (httpResult == null) {
                return FetchResult.transientError();
            }
            if (httpResult.statusCode == 401 || httpResult.statusCode == 403) {
                String msg = "SePay API returned HTTP " + httpResult.statusCode
                        + " (invalid or revoked API token). Check banking/sepay/sepay-config.yml!";
                logSevere("[SimpPay-Audit] " + msg);
                notifyDiscordAudit(true, "SePay API Token không hợp lệ", msg);
                return FetchResult.transientError();
            }
            if (httpResult.statusCode == 429 || httpResult.statusCode >= 500 || httpResult.statusCode != 200) {
                MessageUtil.debug("[SePay-Poll] Transient HTTP " + httpResult.statusCode + " from SePay API");
                return FetchResult.transientError();
            }

            List<SepayTransaction> parsed = parseTransactionsResponse(httpResult.body);
            if (parsed == null) {
                MessageUtil.debug("[SePay-Poll] Unparseable SePay JSON response");
                return FetchResult.transientError();
            }

            cachedTransactions = parsed;
            lastCacheKey = cacheKey;
            lastFetchMillis = clockMillis.getAsLong();
            return FetchResult.success(parsed);
        }
    }

    static String buildTransactionsUrl(SepayConfig config) {
        String base = !isBlank(config.apiBaseUrl) ? config.apiBaseUrl.trim() : DEFAULT_API_BASE;
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/userapi")) {
            // SePay API v1 legacy endpoint
            StringBuilder url = new StringBuilder(base).append("/transactions/list?limit=50");
            if (!isBlank(config.accountNumber)) {
                url.append("&account_number=").append(urlEncode(config.accountNumber.trim()));
            }
            return url.toString();
        }
        // SePay API v2 endpoint (production or sandbox)
        StringBuilder url = new StringBuilder(base)
                .append("/transactions?transfer_type=in&per_page=50&transaction_date_sort=desc");
        if (!isBlank(config.bankAccountId)) {
            url.append("&bank_account_id=").append(urlEncode(config.bankAccountId.trim()));
        }
        return url.toString();
    }

    static String buildQrImageUrl(SepayConfig config, long amount, String orderCode) {
        String acc = config.accountNumber.trim();
        String bank = !isBlank(config.bankCode) ? config.bankCode.trim() : config.bankBin.trim();
        StringBuilder url = new StringBuilder(VIETQR_IMAGE_BASE)
                .append("?acc=").append(urlEncode(acc))
                .append("&bank=").append(urlEncode(bank))
                .append("&amount=").append(amount)
                .append("&des=").append(urlEncode(orderCode));
        if (!isBlank(config.qrTemplate)) {
            url.append("&template=").append(urlEncode(config.qrTemplate.trim()));
        }
        return url.toString();
    }

    static List<SepayTransaction> parseTransactionsResponse(String body) {
        if (isBlank(body)) {
            return null;
        }
        try {
            JsonElement rootEl = JsonParser.parseString(body);
            if (!rootEl.isJsonObject()) {
                return null;
            }
            JsonObject root = rootEl.getAsJsonObject();

            JsonArray arr;
            if (root.has("data") && root.get("data").isJsonArray()) {
                // SePay API v2 format
                arr = root.getAsJsonArray("data");
            } else if (root.has("transactions") && root.get("transactions").isJsonArray()) {
                // SePay API v1 format
                arr = root.getAsJsonArray("transactions");
            } else {
                return null;
            }

            List<SepayTransaction> result = new ArrayList<>(arr.size());
            for (JsonElement element : arr) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject obj = element.getAsJsonObject();
                String id = getAsNullableString(obj, "id");
                String referenceNumber = getAsNullableString(obj, "reference_number");
                String accountNumber = getAsNullableString(obj, "account_number");
                String subAccount = getAsNullableString(obj, "va");
                if (isBlank(subAccount)) {
                    subAccount = getAsNullableString(obj, "sub_account");
                }
                String transferType = getAsNullableString(obj, "transfer_type");
                long amountIn = parseVndAmount(obj.get("amount_in"));
                long amountOut = parseVndAmount(obj.get("amount_out"));
                String content = getAsNullableString(obj, "transaction_content");
                String code = getAsNullableString(obj, "code");
                Long txDateMillis = parseTransactionDateMillis(getAsNullableString(obj, "transaction_date"));

                result.add(new SepayTransaction(
                        id,
                        referenceNumber,
                        accountNumber,
                        subAccount,
                        transferType,
                        amountIn,
                        amountOut,
                        content,
                        code,
                        txDateMillis
                ));
            }
            return result;
        } catch (JsonSyntaxException | IllegalStateException e) {
            return null;
        }
    }

    static boolean matchesOrderCode(String orderCode, String sepayCodeField, String transactionContent) {
        if (isBlank(orderCode)) {
            return false;
        }
        String target = orderCode.trim().toUpperCase(Locale.ROOT);
        if (!isBlank(sepayCodeField) && sepayCodeField.trim().equalsIgnoreCase(target)) {
            return true;
        }
        if (isBlank(transactionContent)) {
            return false;
        }
        String normalizedContent = transactionContent.toUpperCase(Locale.ROOT);
        Pattern pattern = Pattern.compile("(?<![A-Z0-9])" + Pattern.quote(target) + "(?![A-Z0-9])");
        return pattern.matcher(normalizedContent).find();
    }

    static boolean accountMatches(String expectedAccount, String txAccountNumber, String txSubAccount) {
        if (isBlank(expectedAccount)) {
            return true;
        }
        if (isBlank(txAccountNumber) && isBlank(txSubAccount)) {
            return true;
        }
        String normalizedExpected = expectedAccount.trim();
        if (!isBlank(txAccountNumber) && txAccountNumber.trim().equalsIgnoreCase(normalizedExpected)) {
            return true;
        }
        return !isBlank(txSubAccount) && txSubAccount.trim().equalsIgnoreCase(normalizedExpected);
    }

    static String normalizePrefix(String rawPrefix) {
        if (rawPrefix == null) {
            return "SP";
        }
        String cleaned = rawPrefix.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        if (cleaned.isEmpty()) {
            return "SP";
        }
        if (cleaned.length() > 10) {
            cleaned = cleaned.substring(0, 10);
        }
        return cleaned;
    }

    static long parseVndAmount(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return 0L;
        }
        try {
            String raw = element.getAsString().trim();
            if (raw.isEmpty()) {
                return 0L;
            }
            BigDecimal bd = new BigDecimal(raw);
            if (bd.signum() <= 0) {
                return 0L;
            }
            return bd.longValue();
        } catch (NumberFormatException | UnsupportedOperationException | IllegalStateException e) {
            return 0L;
        }
    }

    static Long parseTransactionDateMillis(String rawDate) {
        if (isBlank(rawDate)) {
            return null;
        }
        String trimmed = rawDate.trim();
        try {
            LocalDateTime ldt = LocalDateTime.parse(trimmed, SEPAY_DATE_FORMATTER);
            return ldt.atZone(VIETNAM_ZONE).toInstant().toEpochMilli();
        } catch (Exception ignored) {
            // Try ISO-8601 formats if timestamp_format differs
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli();
        } catch (Exception ignored) {
        }
        try {
            return Instant.parse(trimmed).toEpochMilli();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String buildTransactionKey(SepayTransaction tx, String orderCode) {
        if (!isBlank(tx.id)) {
            return tx.id.trim();
        }
        if (!isBlank(tx.referenceNumber)) {
            return tx.referenceNumber.trim();
        }
        return "TX-" + orderCode + "-" + tx.amountIn + "-" + (tx.transactionDateMillis != null ? tx.transactionDateMillis : 0L);
    }

    private static boolean isConfigValid(SepayConfig config) {
        if (config == null) {
            return false;
        }
        if (isBlank(config.apiToken) || "your-sepay-api-token".equals(config.apiToken.trim())) {
            return false;
        }
        if (isBlank(config.bankBin) || !config.bankBin.trim().matches("\\d{6,10}")) {
            return false;
        }
        if (isBlank(config.accountNumber) || "your-account-number".equals(config.accountNumber.trim())) {
            return false;
        }
        return config.accountNumber.trim().matches("[A-Za-z0-9]{4,30}");
    }

    private HttpResult httpGet(String urlString, String apiToken) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Authorization", "Bearer " + apiToken);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");

            int responseCode = conn.getResponseCode();
            InputStream stream = responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = readStream(stream);
            return new HttpResult(responseCode, body);
        } catch (IOException e) {
            MessageUtil.debug("[SePay-HTTP] IO error calling SePay API: " + e.getMessage());
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining());
        }
    }

    private static String getAsNullableString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsString();
        } catch (UnsupportedOperationException | IllegalStateException e) {
            return null;
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static void logInfo(String message) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().info(message);
        } else {
            System.out.println(message);
        }
    }

    private static void logWarning(String message) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning(message);
        } else {
            System.err.println(message);
        }
    }

    private static void logSevere(String message) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().severe(message);
        } else {
            System.err.println(message);
        }
    }

    private static void notifyDiscordAudit(boolean severe, String title, String details) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getDiscordWebhookService() != null) {
            if (severe) {
                plugin.getDiscordWebhookService().sendAuditError(title, details);
            } else {
                plugin.getDiscordWebhookService().sendAuditWarning(title, details);
            }
        }
    }

    static final class PendingOrder {
        final String orderCode;
        final long expectedAmount;
        final long createdAtMillis;
        final long expiresAtMillis;
        boolean settled;
        boolean cancelled;

        PendingOrder(String orderCode, long expectedAmount, long createdAtMillis, long expiresAtMillis) {
            this.orderCode = orderCode;
            this.expectedAmount = expectedAmount;
            this.createdAtMillis = createdAtMillis;
            this.expiresAtMillis = expiresAtMillis;
        }
    }

    record SepayTransaction(
            String id,
            String referenceNumber,
            String accountNumber,
            String subAccount,
            String transferType,
            long amountIn,
            long amountOut,
            String transactionContent,
            String code,
            Long transactionDateMillis
    ) {
    }

    private record HttpResult(int statusCode, String body) {
    }

    private record FetchResult(boolean ok, List<SepayTransaction> transactions) {
        static FetchResult success(List<SepayTransaction> transactions) {
            return new FetchResult(true, transactions);
        }

        static FetchResult transientError() {
            return new FetchResult(false, Collections.emptyList());
        }
    }
}
