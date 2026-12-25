package org.simpmc.simppay.model.detail;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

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

    public BankingDetail(double amount, String refID, String description, String QRCode) {
        this(amount, refID, description, QRCode, null, null);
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
