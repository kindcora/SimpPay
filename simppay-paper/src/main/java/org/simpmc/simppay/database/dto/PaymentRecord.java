package org.simpmc.simppay.database.dto;

import lombok.Builder;
import lombok.Data;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.database.entities.BankingPayment;
import org.simpmc.simppay.database.entities.CardPayment;

import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

@Data
@Builder
public class PaymentRecord {
    private UUID paymentId;
    private Date timestamp;
    private String playerName; // optional
    private PaymentType paymentType;      // e.g. "Bank" or "Card"
    private String provider;      // bank API name or card type
    private Optional<String> serial;
    private Optional<String> pin;
    private double amount;        // face‐value amount
    private Optional<Double> trueAmount; // only for cards
    private Optional<CardType> telco;
    private String refId;

    public static PaymentRecord fromBank(BankingPayment bp) {
        return PaymentRecord.builder()
                .paymentId(bp.getPaymentID())
                .timestamp(Date.from(Instant.ofEpochMilli(bp.getTimestamp())))
                .playerName(bp.getPlayer() != null ? bp.getPlayer().getName() : "Unknown")
                .paymentType(PaymentType.BANKING)
                .provider(bp.getApiProvider() != null ? bp.getApiProvider().name() : "Unknown")
                .serial(Optional.empty())
                .pin(Optional.empty())
                .amount(bp.getAmount())
                .trueAmount(Optional.empty())
                .telco(Optional.empty())
                .refId(bp.getRefID() != null ? bp.getRefID() : "")
                .build();
    }

    public static PaymentRecord fromCard(CardPayment cp) {
        return PaymentRecord.builder()
                .paymentId(cp.getPaymentID())
                .timestamp(Date.from(Instant.ofEpochMilli(cp.getTimestamp())))
                .paymentType(PaymentType.CARD)
                .playerName(cp.getPlayer() != null ? cp.getPlayer().getName() : "Unknown")
                .provider(cp.getApiProvider() != null ? cp.getApiProvider().name() : "Unknown")
                .serial(Optional.ofNullable(cp.getSerial()))
                .pin(Optional.ofNullable(cp.getPin()))
                .amount(cp.getAmount())
                .trueAmount(Optional.of(cp.getTrueAmount()))
                .refId(cp.getRefID() != null ? cp.getRefID() : "")
                .telco(Optional.ofNullable(cp.getCardType()))
                .build();
    }

    public String getTelco() {
        if (telco == null || telco.isEmpty()) {
            return "?";
        }
        return telco.map(CardType::toString).orElse("?");
    }
}
