package org.simpmc.simppay.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.database.dto.PaymentRecord;
import org.simpmc.simppay.database.entities.BankingPayment;
import org.simpmc.simppay.database.entities.CardPayment;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.handler.data.BankAPI;
import org.simpmc.simppay.handler.data.CardAPI;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.service.database.PaymentLogService;
import org.simpmc.simppay.service.database.PlayerDataService;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseAndPaymentLogServiceTest {

    private static final DatabaseSettings H2_SETTINGS = new DatabaseSettings() {
        @Override public String getType() { return "h2"; }
        @Override public String getHost() { return "localhost"; }
        @Override public int getPort() { return 0; }
        @Override public String getDatabase() { return "simppay"; }
        @Override public String getUsername() { return "sa"; }
        @Override public String getPassword() { return ""; }
    };

    @Test
    void databaseSurvivesRestartIdempotentlyAndQueriesTotalsAndRecordsAccurately(@TempDir Path tempDir) throws Exception {
        File dbFolder = tempDir.toFile();
        UUID player1Id = UUID.randomUUID();
        UUID player2Id = UUID.randomUUID();
        UUID bankIdToday = UUID.randomUUID();
        UUID bankIdOld = UUID.randomUUID();
        UUID cardIdToday = UUID.randomUUID();

        long now = System.currentTimeMillis();
        long twoDaysAgo = now - (2L * 24 * 60 * 60 * 1000L);

        // First boot: create schema + indexes + data
        Database db1 = new Database(H2_SETTINGS, dbFolder);
        try {
            SPPlayer p1 = new SPPlayer();
            p1.setUuid(player1Id);
            p1.setName("Alice");
            db1.getPlayerDao().create(p1);

            SPPlayer p2 = new SPPlayer();
            p2.setUuid(player2Id);
            p2.setName("Bob");
            db1.getPlayerDao().create(p2);

            // PlayerData composite unique key: multiple keys per player + update existing key
            PlayerDataService pds = new PlayerDataService(db1.getPlayerDataDao());
            pds.upsertKeyValue(p1, "first_charge", "true");
            pds.upsertKeyValue(p1, "custom_tag", "vip1");
            pds.upsertKeyValue(p1, "custom_tag", "vip2");
            assertEquals("true", pds.getValue(p1, "first_charge"));
            assertEquals("vip2", pds.getValue(p1, "custom_tag"));

            // Insert 2-day-old bank payment for Bob (should NOT count in todaysPaymentExists or daily totals)
            BankingPayment bpOld = new BankingPayment();
            bpOld.setPaymentID(bankIdOld);
            bpOld.setPlayer(p2);
            bpOld.setAmount(100_000);
            bpOld.setTimestamp(twoDaysAgo);
            bpOld.setRefID("ref-old");
            bpOld.setApiProvider(BankAPI.PAYOS);
            db1.getBankDao().create(bpOld);

            PaymentLogService log1 = new PaymentLogService(db1);
            assertFalse(log1.todaysPaymentExists(player2Id), "2-day-old payment must NOT match todaysPaymentExists");

            // Insert today's bank & card payments for Alice
            BankingPayment bpToday = new BankingPayment();
            bpToday.setPaymentID(bankIdToday);
            bpToday.setPlayer(p1);
            bpToday.setAmount(250_000);
            bpToday.setTimestamp(now - 5_000);
            bpToday.setRefID("ref-bank-today");
            bpToday.setApiProvider(BankAPI.PAYOS);
            db1.getBankDao().create(bpToday);

            CardPayment cpToday = new CardPayment();
            cpToday.setPaymentID(cardIdToday);
            cpToday.setPlayer(p1);
            cpToday.setPin("111222333");
            cpToday.setSerial("999888777");
            cpToday.setPriceValue(50_000);
            cpToday.setCardType(CardType.VIETTEL);
            cpToday.setRefID("ref-card-today");
            cpToday.setTrueAmount(40_000);
            cpToday.setAmount(50_000);
            cpToday.setTimestamp(now);
            cpToday.setApiProvider(CardAPI.THESIEUTOC);
            db1.getCardDao().create(cpToday);
        } finally {
            db1.close();
        }

        // Second boot on SAME database file: must NOT fail creating tables or indexes!
        Database db2 = new Database(H2_SETTINGS, dbFolder);
        try {
            PaymentLogService log = new PaymentLogService(db2);
            SPPlayer p1 = db2.getPlayerDao().queryForId(player1Id);
            SPPlayer p2 = db2.getPlayerDao().queryForId(player2Id);
            assertNotNull(p1);
            assertNotNull(p2);

            assertTrue(log.paymentExists(bankIdToday));
            assertTrue(log.paymentExists(cardIdToday));
            assertTrue(log.existsBankingRefId("ref-bank-today"));
            assertFalse(log.existsBankingRefId("SEPAY:SP999999:nonexistent"));
            assertTrue(log.todaysPaymentExists(player1Id));
            assertFalse(log.todaysPaymentExists(player2Id));

            // Verify SEPAY provider persists cleanly and existsBankingRefId detects it
            BankingPayment sepayRow = new BankingPayment();
            sepayRow.setPaymentID(UUID.randomUUID());
            sepayRow.setPlayer(p2);
            sepayRow.setAmount(20_000);
            sepayRow.setTimestamp(twoDaysAgo);
            sepayRow.setRefID("SEPAY:SP000042:uuid-sepay-1");
            sepayRow.setApiProvider(BankAPI.SEPAY);
            db2.getBankDao().create(sepayRow);
            assertTrue(log.existsBankingRefId("SEPAY:SP000042:uuid-sepay-1"));
            assertEquals("SEPAY", PaymentRecord.fromBank(sepayRow).getProvider());
            db2.getBankDao().delete(sepayRow);
            assertFalse(log.existsBankingRefId("SEPAY:SP000042:uuid-sepay-1"));

            // SQL COALESCE(SUM(amount), 0) totals
            assertEquals(300_000.0, log.getPlayerTotalAmount(p1));
            assertEquals(100_000.0, log.getPlayerTotalAmount(p2));
            assertEquals(400_000L, log.getEntireServerAmount());
            assertEquals(350_000L, log.getEntireServerBankAmount());
            assertEquals(50_000L, log.getEntireServerCardAmount());

            assertEquals(300_000L, log.getPlayerDailyAmount(p1));
            assertEquals(0L, log.getPlayerDailyAmount(p2));
            assertEquals(300_000L, log.getEntireServerDailyAmount());
            assertTrue(log.getEntireServerYearlyAmount() >= 300_000L);

            // PaymentRecord timestamp fidelity (must be exact epoch ms, not corrupted * 1000) & newest-first order
            List<PaymentRecord> aliceRecords = log.getPaymentsByPlayer(p1);
            assertEquals(2, aliceRecords.size());
            assertEquals(PaymentType.CARD, aliceRecords.get(0).getPaymentType());
            assertEquals(now, aliceRecords.get(0).getTimestamp().getTime());
            assertEquals(PaymentType.BANKING, aliceRecords.get(1).getPaymentType());
            assertEquals(now - 5_000, aliceRecords.get(1).getTimestamp().getTime());

            // removePayment must NOT throw IllegalArgumentException for BANKING or CARD
            Payment bankModel = new Payment(bankIdToday, player1Id, BankingDetail.builder().amount(250_000).build());
            Payment cardModel = new Payment(cardIdToday, player1Id, CardDetail.builder().price(CardPrice._50K).build());
            assertDoesNotThrow(() -> log.removePayment(bankModel));
            assertFalse(log.paymentExists(bankIdToday));
            assertEquals(50_000.0, log.getPlayerTotalAmount(p1));

            assertDoesNotThrow(() -> log.removePayment(cardModel));
            assertFalse(log.paymentExists(cardIdToday));
            assertEquals(0.0, log.getPlayerTotalAmount(p1));

            // resetPlayerPaymentLog removes Bob's records cleanly
            log.resetPlayerPaymentLog(p2);
            assertEquals(0.0, log.getPlayerTotalAmount(p2));
            assertEquals(0L, log.getEntireServerAmount());
        } finally {
            db2.close();
        }
    }
}
