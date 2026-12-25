package org.simpmc.simppay.database.entities;

import com.j256.ormlite.field.DataType;
import com.j256.ormlite.field.DatabaseField;
import com.j256.ormlite.table.DatabaseTable;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.handler.data.CardAPI;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.service.PaymentService;

import java.time.Instant;
import java.util.UUID;

@Data
@NoArgsConstructor
@DatabaseTable(tableName = "card_payments")
public class CardPayment {

    @DatabaseField(columnName = "payment_id", id = true, dataType = DataType.UUID)
    private UUID paymentID;

    @DatabaseField(columnName = "player_uuid", foreign = true, foreignAutoRefresh = true, canBeNull = false)
    private SPPlayer player;

    @DatabaseField(columnName = "pin", canBeNull = false)
    private String pin;

    @DatabaseField(columnName = "serial", canBeNull = false)
    private String serial;

    @DatabaseField(columnName = "price_value", canBeNull = false)
    private double priceValue;

    @DatabaseField(columnName = "card_type", canBeNull = false, dataType = DataType.ENUM_NAME)
    private CardType cardType;

    @DatabaseField(columnName = "ref_id", canBeNull = false)
    private String refID;

    @DatabaseField(columnName = "true_amount", canBeNull = false)
    private double trueAmount; // the amount that the server receive after the service provider cut the fee

    @DatabaseField(columnName = "amount", canBeNull = false)
    private double amount;

    @DatabaseField(columnName = "timestamp", canBeNull = false, dataType = DataType.LONG)
    private long timestamp;

    @DatabaseField(columnName = "api_provider", canBeNull = false)
    private CardAPI apiProvider;

    public CardPayment(Payment payment) {
        CardDetail detail = (CardDetail) payment.getDetail();
        this.paymentID = payment.getPaymentID();
        this.player = SPPlugin.getInstance().getDatabaseService().getPlayerService().findOrCreateByUuid(payment.getPlayerUUID());
        this.pin = detail.getPin();
        this.serial = detail.getSerial();
        this.priceValue = detail.getPrice().getValue();
        this.cardType = detail.getType();
        this.refID = detail.getRefID() != null ? detail.getRefID() : "";
        this.trueAmount = detail.getTrueAmount();
        this.amount = detail.getAmount();
        this.apiProvider = PaymentService.getCardAPI();
        this.timestamp = Instant.now().toEpochMilli();
    }
}
