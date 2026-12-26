package org.simpmc.simppay.model.detail;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@AllArgsConstructor
@Builder
public class BankingDetail implements PaymentDetail {

    private double amount;
    private String refID;
    private String description;
    private String QRCode;
    private String couponCode;
    private String bundleId;
    private UUID giftSenderUUID;
    private String giftSenderName;

    public BankingDetail(double amount, String refID, String description, String QRCode) {
        this(amount, refID, description, QRCode, null, null, null, null);
    }

    public BankingDetail(double amount, String refID, String description, String QRCode, String couponCode, String bundleId) {
        this(amount, refID, description, QRCode, couponCode, bundleId, null, null);
    }

    public boolean isGift() {
        return giftSenderUUID != null;
    }

    @Override
    public double getAmount() {
        return amount;
    }

    @Override
    public String getRefID() {
        return refID;
    }

    @Override
    public PaymentDetail setAmount(int amount) {
        this.amount = amount;
        return this;
    }

    public BankingDetail setAmount(double amount) {
        this.amount = amount;
        return this;
    }

}
