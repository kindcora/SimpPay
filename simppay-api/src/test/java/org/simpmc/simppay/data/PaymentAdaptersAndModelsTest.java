package org.simpmc.simppay.data;

import org.junit.jupiter.api.Test;
import org.simpmc.simppay.data.bank.payos.PayosAdapter;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.data.card.thesieutoc.TSTCardAdapter;
import org.simpmc.simppay.model.detail.CardDetail;

import static org.junit.jupiter.api.Assertions.*;

class PaymentAdaptersAndModelsTest {

    @Test
    void payosAdapterMapsAllKnownAndEdgeStatuses() {
        assertEquals(PaymentStatus.SUCCESS, PayosAdapter.getStatus("PAID"));
        assertEquals(PaymentStatus.PENDING, PayosAdapter.getStatus("PENDING"));
        assertEquals(PaymentStatus.PENDING, PayosAdapter.getStatus("PROCESSING"));
        assertEquals(PaymentStatus.PENDING, PayosAdapter.getStatus("UNDERPAID"));
        assertEquals(PaymentStatus.CANCELLED, PayosAdapter.getStatus("CANCELLED"));
        assertEquals(PaymentStatus.EXPIRED, PayosAdapter.getStatus("EXPIRED"));
        assertEquals(PaymentStatus.FAILED, PayosAdapter.getStatus(null));
        assertEquals(PaymentStatus.FAILED, PayosAdapter.getStatus("UNKNOWN_STATE"));
    }

    @Test
    void tstCardAdapterMapsAllStatusCodesAndPrices() {
        assertEquals(PaymentStatus.SUCCESS, TSTCardAdapter.getCardStatus(0));
        assertEquals(PaymentStatus.WRONG_PRICE, TSTCardAdapter.getCardStatus(10));
        assertEquals(PaymentStatus.INVALID, TSTCardAdapter.getCardStatus(-10));
        assertEquals(PaymentStatus.PENDING, TSTCardAdapter.getCardStatus(-9));
        assertEquals(PaymentStatus.FAILED, TSTCardAdapter.getCardStatus(2));
        assertEquals(PaymentStatus.FAILED, TSTCardAdapter.getCardStatus(999));

        assertEquals(1, TSTCardAdapter.getCardPriceID(CardPrice._10K));
        assertEquals(5, TSTCardAdapter.getCardPriceID(CardPrice._100K));
        assertEquals(9, TSTCardAdapter.getCardPriceID(CardPrice._1000K));
    }

    @Test
    void cardPriceLookupsHandleInvalidInputsSafely() {
        assertEquals(CardPrice._50K, CardPrice.fromValue(50000));
        assertNull(CardPrice.fromValue(12345));
        assertEquals(CardPrice._100K, CardPrice.fromString("100000"));
        assertNull(CardPrice.fromString("invalid"));
        assertNull(CardPrice.getCardPriceByIndex(-1));
        assertNull(CardPrice.getCardPriceByIndex(999));
        assertEquals(CardPrice._10K, CardPrice.getCardPriceByIndex(0));
    }

    @Test
    void cardDetailHandlesNullPriceAndInvalidSetAmountWithoutCorruptingPrice() {
        CardDetail nullPriceDetail = CardDetail.builder()
                .serial("123456")
                .pin("654321")
                .type(CardType.VIETTEL)
                .build();
        assertEquals(0.0, nullPriceDetail.getAmount());

        CardDetail validDetail = CardDetail.builder()
                .serial("123456")
                .pin("654321")
                .price(CardPrice._100K)
                .type(CardType.VIETTEL)
                .build();
        assertEquals(100000.0, validDetail.getAmount());

        // Unknown amount must NOT overwrite valid price with null
        validDetail.setAmount(999999);
        assertEquals(CardPrice._100K, validDetail.getPrice());
        assertEquals(100000.0, validDetail.getAmount());

        // Known amount updates price cleanly
        validDetail.setAmount(50000);
        assertEquals(CardPrice._50K, validDetail.getPrice());
        assertEquals(50000.0, validDetail.getAmount());
    }
}
