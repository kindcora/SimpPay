package org.simpmc.simppay.handler.card;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.card.ThesieutocConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.data.card.thesieutoc.TSTCardAdapter;
import org.simpmc.simppay.event.PaymentQueueSuccessEvent;
import org.simpmc.simppay.handler.CardAdapter;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.util.HashUtils;
import org.simpmc.simppay.util.HttpUtils;
import org.simpmc.simppay.util.MessageUtil;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

public class TSTHandler implements PaymentHandler, CardAdapter {

    String TST_CREATE_URL;
    String TST_GET_STATUS_URL;
    private final Supplier<ThesieutocConfig> configSupplier;

    public TSTHandler() {
        this(
                "http://vnpt.thesieutoc.net/API/transaction",
                "http://vnpt.thesieutoc.net/API/get_status_card.php",
                () -> ConfigManager.getInstance().getConfig(ThesieutocConfig.class)
        );
    }

    TSTHandler(String createUrl, String getStatusUrl, Supplier<ThesieutocConfig> configSupplier) {
        this.TST_CREATE_URL = createUrl;
        this.TST_GET_STATUS_URL = getStatusUrl;
        this.configSupplier = configSupplier;
    }

    @Override
    public PaymentStatus processPayment(Payment payment) {
        CardDetail detail = (CardDetail) payment.getDetail();

        JsonObject request = requestTransaction(detail);
        if (request == null || !hasNonNull(request, "status")) {
            MessageUtil.debug("[Thesieutoc-ProcessPayment] Request or status is null: " + request);
            return PaymentStatus.FAILED;
        }
        int status;
        try {
            status = parseFlexibleInt(request.get("status"));
        } catch (NumberFormatException | UnsupportedOperationException e) {
            MessageUtil.debug("[Thesieutoc-ProcessPayment] Invalid status value: " + request);
            return PaymentStatus.FAILED;
        }
        if (status == 2) {
            MessageUtil.debug("[Thesieutoc-ProcessPayment]" + request);
            return PaymentStatus.FAILED;
        }
        if (status == 0) {
            MessageUtil.debug("[Thesieutoc-ProcessPayment]" + request);
            String refID = getStringOrDefault(request, "transaction_id", null);
            if (refID == null || refID.isEmpty()) {
                MessageUtil.debug("[Thesieutoc-ProcessPayment] Missing transaction_id: " + request);
                return PaymentStatus.FAILED;
            }
            payment.getDetail().setRefID(refID);
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin != null) {
                plugin.getFoliaLib().getScheduler().runNextTick(task ->
                        Bukkit.getPluginManager().callEvent(new PaymentQueueSuccessEvent(payment))
                );
            }
            return PaymentStatus.PENDING;
        }
        MessageUtil.debug("[Thesieutoc-ProcessPayment]" + request);
        // default to failed if other status codes
        return PaymentStatus.FAILED;
    }

    private JsonObject requestTransaction(CardDetail card) {
        ThesieutocConfig config = configSupplier.get();

        if (config == null || config.apiKey == null || config.secretKey == null
                || config.apiKey.isBlank() || config.secretKey.isBlank()) {
            MessageUtil.info("[TST-RequestTransaction] API key or secret key is not set");
            return null;
        }
        String adaptedType = adaptCardType(card.type);
        if (adaptedType == null || card.price == null || card.pin == null || card.serial == null) {
            MessageUtil.debug("[TST-RequestTransaction] Invalid card detail");
            return null;
        }
        String rnd = HashUtils.randomMD5();
        String url = TST_CREATE_URL
                + "?APIkey=" + urlEncode(config.apiKey)
                + "&APIsecret=" + urlEncode(config.secretKey)
                + "&mathe=" + urlEncode(card.pin.replace("\"", ""))
                + "&seri=" + urlEncode(card.serial.replace("\"", ""))
                + "&type=" + urlEncode(adaptedType)
                + "&menhgia=" + TSTCardAdapter.getCardPriceID(card.price);

        JsonObject json = HttpUtils.getJsonResponse(url);
        if (json != null) {
            json.addProperty("randomMD5", rnd);
        }
        return json;
    }

    @Override
    public PaymentResult getTransactionResult(PaymentDetail card) {
        // {
        //    "status": "10",
        //    "msg": "Thẻ Viettel mệnh giá 100,000VNĐ với số seri 10010570741249 Nạp Thất Bại",
        //    "amount": "10000"
        //}
        ThesieutocConfig config = configSupplier.get();
        if (config == null || config.apiKey == null || config.secretKey == null || card == null || card.getRefID() == null) {
            MessageUtil.debug("[Thesieutoc-GetTransactionStatus] Missing config or refID");
            return new PaymentResult(PaymentStatus.FAILED, 0, null);
        }
        String url = TST_GET_STATUS_URL
                + "?APIkey=" + urlEncode(config.apiKey)
                + "&APIsecret=" + urlEncode(config.secretKey)
                + "&transaction_id=" + urlEncode(card.getRefID());

        JsonObject json = HttpUtils.getJsonResponse(url);
        if (json == null) {
            MessageUtil.debug("[Thesieutoc-GetTransactionStatus] Network error / null response, keeping PENDING");
            return new PaymentResult(PaymentStatus.PENDING, 0, null);
        }
        json.addProperty("randomMD5", card.getRefID());
        MessageUtil.debug("[Thesieutoc-GetTransactionStatus]" + json);
        if (!hasNonNull(json, "status")) {
            MessageUtil.debug("[Thesieutoc-GetTransactionStatus] Missing status field, keeping PENDING");
            return new PaymentResult(PaymentStatus.PENDING, 0, getStringOrDefault(json, "msg", null));
        }
        int status;
        try {
            status = parseFlexibleInt(json.get("status"));
        } catch (NumberFormatException | UnsupportedOperationException e) {
            MessageUtil.debug("[Thesieutoc-GetTransactionStatus] Invalid status value: " + json);
            return new PaymentResult(PaymentStatus.PENDING, 0, getStringOrDefault(json, "msg", null));
        }
        String msg = getStringOrDefault(json, "msg", "");
        PaymentStatus paymentStatus = TSTCardAdapter.getCardStatus(status);
        if (paymentStatus == PaymentStatus.WRONG_PRICE) {
            int actualAmount = getIntOrDefault(json, "amount", 0);
            return new PaymentResult(
                    PaymentStatus.WRONG_PRICE,
                    actualAmount,
                    msg
            );
        }
        if (paymentStatus == PaymentStatus.SUCCESS) {
            return new PaymentResult(
                    PaymentStatus.SUCCESS,
                    (int) card.getAmount(),
                    msg
            );
        }
        if (paymentStatus == PaymentStatus.FAILED) {
            return new PaymentResult(
                    PaymentStatus.FAILED,
                    (int) card.getAmount(),
                    msg
            );
        }
        return new PaymentResult(paymentStatus, 0, msg);
    }

    @Override
    public PaymentStatus cancel(Payment payment) {
        throw new UnsupportedOperationException("Cannot cancel card payment");
    }

    @Override
    public String adaptCardType(CardType cardType) {
        if (cardType == null) {
            return null;
        }
        return switch (cardType) {
            case VIETTEL -> "Viettel";
            case VINAPHONE -> "Vinaphone";
            case VIETNAMOBILE -> "Vietnamobile";
            case MOBIFONE -> "Mobifone";
            case GATE -> "Gate";
            case ZING -> "Zing";
            case GARENA -> "Garena";
            case VCOIN -> "Vcoin";
        };
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static boolean hasNonNull(JsonObject json, String memberName) {
        JsonElement element = json.get(memberName);
        return element != null && !element.isJsonNull();
    }

    private static String getStringOrDefault(JsonObject json, String memberName, String fallback) {
        if (!hasNonNull(json, memberName)) {
            return fallback;
        }
        try {
            return json.get(memberName).getAsString();
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int parseFlexibleInt(JsonElement element) {
        String raw = element.getAsString().trim().replace(",", "").replace(" ", "");
        if (raw.contains(".")) {
            return (int) Math.round(Double.parseDouble(raw));
        }
        return Integer.parseInt(raw);
    }

    private static int getIntOrDefault(JsonObject json, String memberName, int fallback) {
        if (!hasNonNull(json, memberName)) {
            return fallback;
        }
        try {
            return parseFlexibleInt(json.get(memberName));
        } catch (Exception e) {
            return fallback;
        }
    }
}

