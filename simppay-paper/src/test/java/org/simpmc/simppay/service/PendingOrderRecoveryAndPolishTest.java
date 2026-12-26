package org.simpmc.simppay.service;

import com.sun.net.httpserver.HttpServer;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CouponConfig;
import org.simpmc.simppay.config.types.SecurityConfig;
import org.simpmc.simppay.config.types.banking.SepayConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.ActivePendingOrder;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.forms.BankForm;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.handler.banking.data.BankingData;
import org.simpmc.simppay.handler.banking.sepay.SepayHandler;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
import org.simpmc.simppay.util.qrcode.vietqr.VietQr;

import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class PendingOrderRecoveryAndPolishTest {

    private static Database openH2Database(Path tempDir) throws Exception {
        DatabaseSettings settings = new DatabaseSettings() {
            @Override public String getType() { return "h2"; }
            @Override public String getHost() { return "localhost"; }
            @Override public int getPort() { return 3306; }
            @Override public String getUsername() { return "sa"; }
            @Override public String getPassword() { return ""; }
            @Override public String getDatabase() { return "simppay"; }
            @Override public String getMysqlParams() { return ""; }
        };
        return new Database(settings, tempDir.toFile());
    }

    private static Player stubPlayer(UUID uuid, String name) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "isOnline" -> true;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> uuid.hashCode();
                    case "toString" -> "StubPlayer(" + name + ")";
                    default -> null;
                }
        );
    }

    private static SepayHandler createTestSepayHandler(
            SepayConfig sepayCfg,
            BankingConfig bankCfg,
            LongSupplier clockMillis,
            Predicate<String> dbRefExists
    ) throws Exception {
        Constructor<SepayHandler> ctor = SepayHandler.class.getDeclaredConstructor(
                Supplier.class, Supplier.class, LongSupplier.class, LongSupplier.class, Predicate.class);
        ctor.setAccessible(true);
        return ctor.newInstance(
                (Supplier<SepayConfig>) () -> sepayCfg,
                (Supplier<BankingConfig>) () -> bankCfg,
                (LongSupplier) () -> 777L,
                clockMillis,
                dbRefExists
        );
    }

    private static class RecordingActions implements PendingOrderRecoveryService.RecoveryActions {
        final Set<String> settledRefs = new HashSet<>();
        final Set<UUID> claimedPayments = new HashSet<>();
        final List<Payment> resumedPayments = new ArrayList<>();
        final List<Payment> recoveredSuccesses = new ArrayList<>();
        final List<String> logs = new ArrayList<>();

        @Override
        public boolean isAlreadySettledInDbOrJvm(String refId) {
            return settledRefs.contains(refId);
        }

        @Override
        public boolean tryClaimSettlement(UUID paymentId, String refId) {
            return settledRefs.add(refId) && claimedPayments.add(paymentId);
        }

        @Override
        public void resumePolling(Payment payment) {
            resumedPayments.add(payment);
        }

        @Override
        public void dispatchRecoveredSuccess(Payment payment) {
            recoveredSuccesses.add(payment);
        }

        @Override
        public void logInfo(String message) {
            logs.add("INFO: " + message);
        }

        @Override
        public void logWarning(String message) {
            logs.add("WARN: " + message);
        }
    }

    @Test
    void recoveryJournalRecordsLifecycleIsolatesServersSkipsAlreadySettledAndResumesActiveWindow(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            PendingOrderRecoveryService svc = new PendingOrderRecoveryService(db.getActivePendingOrderDao());
            long baseNow = 1_770_000_000_000L;

            UUID buyer = UUID.randomUUID();
            UUID recipient = UUID.randomUUID();

            // Order 1: Active gift order within polling window (should resume with full metadata!)
            UUID activeGiftId = UUID.randomUUID();
            BankingDetail giftDetail = BankingDetail.builder()
                    .amount(100_000)
                    .refID("SP000101")
                    .description("SP000101")
                    .couponCode("CREATORX")
                    .bundleId("tan-thu")
                    .giftSenderUUID(buyer)
                    .giftSenderName("GifterPro")
                    .build();
            assertTrue(svc.recordPending(new Payment(activeGiftId, recipient, giftDetail),
                    "SEPAY", "survival-1", baseNow - 60_000L, baseNow + 240_000L));
            // Duplicate insert for same paymentId must be rejected cleanly
            assertFalse(svc.recordPending(new Payment(activeGiftId, recipient, giftDetail),
                    "SEPAY", "survival-1", baseNow - 60_000L, baseNow + 240_000L));

            // Order 2: Already settled in DB before crash -> MUST be skipped & marked COMPLETED (zero double credit!)
            UUID alreadyPaidId = UUID.randomUUID();
            BankingDetail paidDetail = BankingDetail.builder().amount(50_000).refID("SP000102").description("SP000102").build();
            assertTrue(svc.recordPending(new Payment(alreadyPaidId, buyer, paidDetail),
                    "SEPAY", "survival-1", baseNow - 120_000L, baseNow + 180_000L));

            // Order 3: Belongs to another server (skyblock-2) -> MUST NOT be touched by survival-1!
            UUID otherServerId = UUID.randomUUID();
            BankingDetail otherServerDetail = BankingDetail.builder().amount(20_000).refID("SP000103").description("SP000103").build();
            assertTrue(svc.recordPending(new Payment(otherServerId, buyer, otherServerDetail),
                    "SEPAY", "skyblock-2", baseNow - 60_000L, baseNow + 240_000L));

            // Order 4: Ancient (>24h old) -> MUST be marked EXPIRED without hitting gateway
            UUID ancientId = UUID.randomUUID();
            BankingDetail ancientDetail = BankingDetail.builder().amount(30_000).refID("SP000104").description("SP000104").build();
            assertTrue(svc.recordPending(new Payment(ancientId, buyer, ancientDetail),
                    "SEPAY", "survival-1", baseNow - (26L * 3600L * 1000L), baseNow - (25L * 3600L * 1000L)));

            // Order 5: Different provider (PAYOS vs active SEPAY) -> skipped as provider mismatch
            UUID mismatchId = UUID.randomUUID();
            BankingDetail mismatchDetail = BankingDetail.builder().amount(40_000).refID("payos-link-99").description("SP000105").build();
            assertTrue(svc.recordPending(new Payment(mismatchId, buyer, mismatchDetail),
                    "PAYOS", "survival-1", baseNow - 60_000L, baseNow + 240_000L));

            RecordingActions actions = new RecordingActions();
            actions.settledRefs.add("SP000102");

            PaymentHandler stubHandler = new PaymentHandler() {
                @Override public PaymentStatus processPayment(Payment payment) { return PaymentStatus.PENDING; }
                @Override public PaymentResult getTransactionResult(PaymentDetail detail) {
                    fail("Should not call gateway for in-window, already-settled, ancient, or mismatched orders");
                    return null;
                }
                @Override public PaymentStatus cancel(Payment payment) { return PaymentStatus.CANCELLED; }
            };

            PendingOrderRecoveryService.RecoverySummary summary =
                    svc.recoverUnfinishedOrders("survival-1", "SEPAY", stubHandler, baseNow, actions);

            assertEquals(4, summary.totalFound());
            assertEquals(1, summary.alreadySettledSkipped());
            assertEquals(1, summary.resumedPolling());
            assertEquals(0, summary.settledImmediately());
            assertEquals(1, summary.expiredOrClosed());
            assertEquals(1, summary.providerMismatchSkipped());

            // Verify resumed gift payment preserved ALL metadata
            assertEquals(1, actions.resumedPayments.size());
            Payment resumed = actions.resumedPayments.get(0);
            assertEquals(activeGiftId, resumed.getPaymentID());
            assertEquals(recipient, resumed.getPlayerUUID());
            assertInstanceOf(BankingDetail.class, resumed.getDetail());
            BankingDetail resumedBd = (BankingDetail) resumed.getDetail();
            assertTrue(resumedBd.isGift());
            assertEquals(buyer, resumedBd.getGiftSenderUUID());
            assertEquals("GifterPro", resumedBd.getGiftSenderName());
            assertEquals("CREATORX", resumedBd.getCouponCode());
            assertEquals("tan-thu", resumedBd.getBundleId());
            assertEquals(100_000.0, resumedBd.getAmount(), 0.001);

            // Verify DB states
            assertEquals(ActivePendingOrder.STATUS_COMPLETED, db.getActivePendingOrderDao().queryForId(alreadyPaidId).getStatus());
            assertEquals(ActivePendingOrder.STATUS_EXPIRED, db.getActivePendingOrderDao().queryForId(ancientId).getStatus());
            assertEquals(ActivePendingOrder.STATUS_PENDING, db.getActivePendingOrderDao().queryForId(activeGiftId).getStatus());
            assertEquals(ActivePendingOrder.STATUS_PENDING, db.getActivePendingOrderDao().queryForId(otherServerId).getStatus());

            // Purge old terminal orders (> 7 days) leaves active orders untouched
            assertEquals(1, svc.markTerminal(activeGiftId, ActivePendingOrder.STATUS_CANCELLED));
            assertEquals(0, svc.markTerminal(activeGiftId, ActivePendingOrder.STATUS_COMPLETED)); // already terminal
            int purged = svc.purgeOldTerminalOrders(baseNow + (8L * 24L * 3600L * 1000L));
            assertEquals(3, purged); // alreadyPaid, ancient, cancelled activeGiftId purged
            assertNotNull(db.getActivePendingOrderDao().queryForId(otherServerId)); // PENDING kept
            assertNotNull(db.getActivePendingOrderDao().queryForId(mismatchId)); // PENDING kept
        } finally {
            db.close();
        }
    }

    @Test
    void postDowntimeRecoveryWithRealSepayHandlerSettlesPaidOrderOnceAndProtectsTransientHttpErrors(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        AtomicInteger httpStatus = new AtomicInteger(200);
        AtomicLong mockClock = new AtomicLong(1_770_000_000_000L);
        long orderCreatedAt = mockClock.get() - (20L * 60L * 1000L); // 20 min ago
        long orderExpiresAt = mockClock.get() - (15L * 60L * 1000L); // expired 15 min ago (past 10m grace!)

        String txTimeStr = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.of("Asia/Ho_Chi_Minh"))
                .format(Instant.ofEpochMilli(orderCreatedAt + 90_000L));

        String paidJson = """
                {
                  "status": 200,
                  "transactions": [
                    {
                      "id": "TX-CRASH-RECOVER-777",
                      "account_number": "0123456789",
                      "amount_in": "150000.00",
                      "amount_out": "0.00",
                      "transaction_content": "MBVCB.9999.SP000777.CT tu NGUYEN VAN A",
                      "transaction_date": "%s"
                    }
                  ]
                }
                """.formatted(txTimeStr);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v2/transactions", exchange -> {
            int code = httpStatus.get();
            byte[] body = (code == 200 ? paidJson : "{\"error\":\"temporary_unavailable\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            SepayConfig sepayCfg = new SepayConfig();
            sepayCfg.apiToken = "test-bearer-token";
            sepayCfg.bankBin = "970422";
            sepayCfg.accountNumber = "0123456789";
            sepayCfg.apiBaseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v2";
            sepayCfg.descriptionPrefix = "SP";

            BankingConfig bankCfg = new BankingConfig();
            bankCfg.bankingTimeout = 300;

            PendingOrderRecoveryService svc = new PendingOrderRecoveryService(db.getActivePendingOrderDao());

            // 1. Test transient HTTP 503 during startup recovery: MUST resume polling & NEVER expire real money!
            UUID transientOrderId = UUID.randomUUID();
            UUID playerA = UUID.randomUUID();
            BankingDetail transientDetail = BankingDetail.builder()
                    .amount(150_000).refID("SP000777").description("SP000777").build();
            assertTrue(svc.recordPending(new Payment(transientOrderId, playerA, transientDetail),
                    "SEPAY", "local", orderCreatedAt, orderExpiresAt));

            httpStatus.set(503);
            SepayHandler handler503 = createTestSepayHandler(sepayCfg, bankCfg, mockClock::get, ref -> false);
            RecordingActions actions503 = new RecordingActions();
            PendingOrderRecoveryService.RecoverySummary res503 =
                    svc.recoverUnfinishedOrders("local", "SEPAY", handler503, mockClock.get(), actions503);

            assertEquals(1, res503.totalFound());
            assertEquals(1, res503.resumedPolling(), "Transient 503 must resume polling instead of expiring!");
            assertEquals(0, res503.expiredOrClosed());
            assertEquals(ActivePendingOrder.STATUS_PENDING, db.getActivePendingOrderDao().queryForId(transientOrderId).getStatus());

            // 2. Now SePay returns HTTP 200 with the customer's transfer -> settles IMMEDIATELY and atomically!
            httpStatus.set(200);
            SepayHandler handler200 = createTestSepayHandler(sepayCfg, bankCfg, mockClock::get, ref -> false);
            RecordingActions actions200 = new RecordingActions();
            PendingOrderRecoveryService.RecoverySummary res200 =
                    svc.recoverUnfinishedOrders("local", "SEPAY", handler200, mockClock.get(), actions200);

            assertEquals(1, res200.totalFound());
            assertEquals(1, res200.settledImmediately());
            assertEquals(0, res200.expiredOrClosed());
            assertEquals(1, actions200.recoveredSuccesses.size());
            Payment settled = actions200.recoveredSuccesses.get(0);
            assertEquals(transientOrderId, settled.getPaymentID());
            assertEquals(150_000.0, settled.getDetail().getAmount(), 0.001);
            assertTrue(settled.getDetail().getRefID().startsWith("SEPAY:SP000777:"),
                    "Canonical SePay refID should be preserved: " + settled.getDetail().getRefID());
            assertEquals(ActivePendingOrder.STATUS_COMPLETED, db.getActivePendingOrderDao().queryForId(transientOrderId).getStatus());

            // 3. Re-running recovery is strictly idempotent (0 pending orders left -> never double credits)
            PendingOrderRecoveryService.RecoverySummary resAgain =
                    svc.recoverUnfinishedOrders("local", "SEPAY", handler200, mockClock.get(), actions200);
            assertEquals(0, resAgain.totalFound());
            assertEquals(1, actions200.recoveredSuccesses.size());

            // 4. Unpaid expired order after downtime -> cleanly marked EXPIRED
            UUID unpaidId = UUID.randomUUID();
            BankingDetail unpaidDetail = BankingDetail.builder()
                    .amount(50_000).refID("SP000888").description("SP000888").build();
            assertTrue(svc.recordPending(new Payment(unpaidId, playerA, unpaidDetail),
                    "SEPAY", "local", orderCreatedAt, orderExpiresAt));

            RecordingActions actionsUnpaid = new RecordingActions();
            PendingOrderRecoveryService.RecoverySummary resUnpaid =
                    svc.recoverUnfinishedOrders("local", "SEPAY", handler200, mockClock.get(), actionsUnpaid);
            assertEquals(1, resUnpaid.expiredOrClosed());
            assertEquals(0, resUnpaid.settledImmediately());
            assertEquals(ActivePendingOrder.STATUS_EXPIRED, db.getActivePendingOrderDao().queryForId(unpaidId).getStatus());
        } finally {
            server.stop(0);
            db.close();
        }
    }

    @Test
    void uuidMigrationMovesActivePendingOrdersForBothRecipientAndBuyer(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            UUID oldUuid = UUID.randomUUID();
            UUID newUuid = UUID.randomUUID();
            UUID friendUuid = UUID.randomUUID();

            SPPlayer oldP = new SPPlayer();
            oldP.setUuid(oldUuid);
            oldP.setName("minh");
            db.getPlayerDao().create(oldP);

            PendingOrderRecoveryService recovery = new PendingOrderRecoveryService(db.getActivePendingOrderDao());
            UUID selfOrderId = UUID.randomUUID();
            recovery.recordPending(
                    new Payment(selfOrderId, oldUuid, BankingDetail.builder().amount(50_000).refID("SP9001").description("SP9001").build()),
                    "SEPAY", "local", 1000L, 2000L
            );
            UUID giftOrderId = UUID.randomUUID();
            recovery.recordPending(
                    new Payment(giftOrderId, friendUuid, BankingDetail.builder()
                            .amount(100_000).refID("SP9002").description("SP9002")
                            .giftSenderUUID(oldUuid).giftSenderName("minh").build()),
                    "SEPAY", "local", 1000L, 2000L
            );

            UuidMigrationService migration = new UuidMigrationService(db);
            UuidMigrationService.MigrationReport report = migration.migrate(oldUuid, newUuid, "Minh");
            assertTrue(report.success(), report.errorMessage());

            ActivePendingOrder selfAfter = db.getActivePendingOrderDao().queryForId(selfOrderId);
            assertEquals(newUuid, selfAfter.getPlayerUUID());
            assertEquals(newUuid, selfAfter.getBuyerUUID());
            assertEquals("Minh", selfAfter.getBuyerName());

            ActivePendingOrder giftAfter = db.getActivePendingOrderDao().queryForId(giftOrderId);
            assertEquals(friendUuid, giftAfter.getPlayerUUID());
            assertEquals(newUuid, giftAfter.getBuyerUUID());
            assertEquals("Minh", giftAfter.getBuyerName());
        } finally {
            db.close();
        }
    }

    @Test
    void couponGiftSelfReferralGuardAndLimitedActiveCodeCleanup(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            CouponConfig cfg = new CouponConfig();
            cfg.enabled = true;
            cfg.coupons = new LinkedHashMap<>();

            CouponConfig.CouponEntry creator = new CouponConfig.CouponEntry();
            creator.setEnabled(true);
            creator.setCreatorName("StreamerA");
            creator.setBonusPercent(5.0);
            creator.setCreatorCommissionPercent(10.0);
            creator.setMaxUsesPerPlayer(0);
            creator.setMaxUsesPerIp(0);
            cfg.coupons.put("STREAMERA", creator);

            CouponConfig.CouponEntry limited = new CouponConfig.CouponEntry();
            limited.setEnabled(true);
            limited.setBonusPercent(10.0);
            limited.setMaxUsesPerPlayer(1);
            cfg.coupons.put("ONCE10", limited);

            SecurityConfig sec = new SecurityConfig();
            sec.blockCreatorSelfReferralSameIp = true;

            CouponService couponService = new CouponService(db.getCouponUsageDao(), () -> cfg, () -> sec, name -> null);

            assertTrue(couponService.isCreatorSelfReferral("streamera", "StreamerA"));
            assertTrue(couponService.isCreatorSelfReferral("STREAMERA", "streamera"));
            assertFalse(couponService.isCreatorSelfReferral("STREAMERA", "NormalFan"));
            assertFalse(couponService.isCreatorSelfReferral("ONCE10", "StreamerA"));

            UUID buyer = UUID.randomUUID();
            assertTrue(couponService.selectCodeForPlayer(buyer, "NormalFan", null, "ONCE10", 0.0, java.time.ZonedDateTime.now()).valid());
            assertEquals("ONCE10", couponService.getActiveCode(buyer));
            couponService.clearActiveCodeIfLimited(buyer, "ONCE10");
            assertNull(couponService.getActiveCode(buyer), "Limited coupon should be cleared from buyer after gift redemption");

            assertTrue(couponService.selectCodeForPlayer(buyer, "NormalFan", null, "STREAMERA", 0.0, java.time.ZonedDateTime.now()).valid());
            couponService.clearActiveCodeIfLimited(buyer, "STREAMERA");
            assertEquals("STREAMERA", couponService.getActiveCode(buyer), "Unlimited Creator code should remain sticky");
        } finally {
            db.close();
        }
    }

    @Test
    void vietQrBankDisplayNameAndBankingDetailGiftAndBedrockFormsBuildCleanly() {
        assertEquals("MB Bank (MB)", VietQr.resolveBankDisplayName("970422"));
        assertEquals("Vietcombank (VCB)", VietQr.resolveBankDisplayName("970436"));
        assertEquals("Techcombank (TCB)", VietQr.resolveBankDisplayName("970407"));
        assertEquals("VietinBank (CTG)", VietQr.resolveBankDisplayName("970415"));
        assertEquals("999999", VietQr.resolveBankDisplayName("999999"));
        assertEquals("Ngân hàng VietQR", VietQr.resolveBankDisplayName(""));

        // BankingDetail constructors & gift flag
        BankingDetail selfDetail = new BankingDetail(50_000, "REF1", "DESC1", "QR1");
        assertFalse(selfDetail.isGift());
        UUID senderUuid = UUID.randomUUID();
        BankingDetail giftDetail = BankingDetail.builder()
                .amount(50_000).refID("REF2").description("DESC2")
                .giftSenderUUID(senderUuid).giftSenderName("Alice")
                .build();
        assertTrue(giftDetail.isGift());
        assertEquals(senderUuid, giftDetail.getGiftSenderUUID());
        assertEquals("Alice", giftDetail.getGiftSenderName());

        // Bedrock Cumulus copyable transfer info form (with and without checkout URL)
        Player bedrockPlayer = stubPlayer(senderUuid, ".BedrockFan");
        BankingData withUrl = BankingData.builder()
                .bin("970422")
                .playerUUID(senderUuid)
                .accountNumber("0987654321")
                .amount(100_000)
                .desc("SP000123")
                .url("https://vietqr.app/img/970422-0987654321.png")
                .build();
        CustomForm transferFormWithUrl = BankForm.getTransferInfoForm(bedrockPlayer, withUrl);
        assertNotNull(transferFormWithUrl);
        assertEquals("SimpPay - Thông Tin Chuyển Khoản", transferFormWithUrl.title());
        assertEquals(7, transferFormWithUrl.content().size()); // label + 5 inputs (bank, STK, amount, desc, url) + cancel toggle

        BankingData withoutUrl = BankingData.builder()
                .bin("970436")
                .playerUUID(senderUuid)
                .accountNumber("111222333")
                .amount(50_000)
                .desc("SP000124")
                .url("")
                .build();
        CustomForm transferFormNoUrl = BankForm.getTransferInfoForm(bedrockPlayer, withoutUrl);
        assertNotNull(transferFormNoUrl);
        assertEquals(6, transferFormNoUrl.content().size()); // label + 4 inputs + cancel toggle

        // Bedrock Cumulus gift confirmation ModalForm
        UUID recipientUuid = UUID.randomUUID();
        ModalForm giftModal = BankForm.getGiftConfirmForm(
                bedrockPlayer, recipientUuid, "FriendSteve", 100_000L, null, "100,000đ (+150 xu)");
        assertNotNull(giftModal);
        assertEquals("SimpPay - Xác Nhận Tặng Quà", giftModal.title());
        assertTrue(giftModal.content().contains("FriendSteve"));
        assertTrue(giftModal.content().contains(recipientUuid.toString()));
        assertTrue(giftModal.content().contains("100,000đ (+150 xu)"));
    }
}
