package org.simpmc.simppay.service;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CouponConfig;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.*;
import org.simpmc.simppay.handler.data.BankAPI;
import org.simpmc.simppay.handler.data.CardAPI;
import org.simpmc.simppay.hook.hooks.PlaceholderAPIHook;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.service.database.PaymentLogService;
import org.simpmc.simppay.util.BoundedConcurrentSet;
import org.simpmc.simppay.util.CommandRateLimiter;
import org.simpmc.simppay.util.HelpFormatter;
import org.simpmc.simppay.util.MessageUtil;

import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SecurityPerformanceAndUiPolishTest {

    @AfterEach
    void cleanupRateLimiter() {
        CommandRateLimiter.resetAll();
    }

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

    @Test
    void atomicBundleTryClaimPurchaseBlocks12ThreadConcurrentToctouBypass(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            BundlesConfig cfg = new BundlesConfig();
            cfg.enabled = true;
            cfg.bundles = new LinkedHashMap<>();
            BundlesConfig.BundleEntry starter = new BundlesConfig.BundleEntry();
            starter.setEnabled(true);
            starter.setPriceVnd(20_000L);
            starter.setMaxPurchasesPerPlayer(1);
            starter.setMaxPurchasesPerIp(1);
            starter.setCooldownDays(0);
            cfg.bundles.put("tan-thu", starter);

            BundleService bundleService = new BundleService(db.getBundlePurchaseDao(), () -> cfg);
            UUID victim = UUID.randomUUID();
            String ipHash = "hash-ip-attack-1";
            long now = System.currentTimeMillis();

            int threads = 12;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger wins = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    BundleService.BundleCheckResult res = bundleService.tryClaimPurchase(
                            UUID.randomUUID(), victim, "PlayerA", "tan-thu", 20_000.0, ipHash, now);
                    if (res.allowed()) {
                        wins.incrementAndGet();
                    }
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
            pool.shutdownNow();

            assertEquals(1, wins.get(), "Exactly ONE concurrent claim must win a maxPurchases=1 starter bundle!");
            assertEquals(1L, bundleService.getBundleStats().totalPurchases());
            assertEquals(20_000.0, bundleService.getBundleStats().totalRevenueVnd(), 0.001);
        } finally {
            db.close();
        }
    }

    @Test
    void pendingRewardUnclaimRowsRollsBackCleanlyOnDisconnectWindow(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            PendingRewardService svc = new PendingRewardService(db.getPendingRewardDao(), () -> null);
            UUID player = UUID.randomUUID();
            UUID payment = UUID.randomUUID();

            assertEquals(2, svc.enqueueCommands(payment, player, "Steve", "BUNDLE",
                    List.of("give {player} diamond 5", "crate give {player} vip 1")));
            assertEquals(2L, svc.getPendingCount(player));

            List<PendingReward> claimed = svc.claimAllPendingAtomically(player, System.currentTimeMillis());
            assertEquals(2, claimed.size());
            assertEquals(0L, svc.getPendingCount(player));

            // Player disconnected between claim and global tick -> roll back delivered=false
            assertEquals(2, svc.unclaimRows(claimed));
            assertEquals(2L, svc.getPendingCount(player));

            // Next login delivers both rewards cleanly and idempotently
            List<PendingReward> reClaimed = svc.claimAllPendingAtomically(player, System.currentTimeMillis());
            assertEquals(2, reClaimed.size());
            assertEquals(0L, svc.getPendingCount(player));
            assertTrue(svc.claimAllPendingAtomically(player, System.currentTimeMillis()).isEmpty());
        } finally {
            db.close();
        }
    }

    @Test
    void commandRateLimiterThrottlesSpamIndependentlyPerPlayerAndAction() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        long t0 = 100_000L;

        assertEquals(0L, CommandRateLimiter.tryAcquire(alice, "bank:create", 5_000L, t0));
        long rem = CommandRateLimiter.tryAcquire(alice, "bank:create", 5_000L, t0 + 1_200L);
        assertEquals(3_800L, rem);
        // Different action for Alice is unaffected
        assertEquals(0L, CommandRateLimiter.tryAcquire(alice, "bank:cancel", 3_000L, t0 + 1_200L));
        // Different player Bob is unaffected
        assertEquals(0L, CommandRateLimiter.tryAcquire(bob, "bank:create", 5_000L, t0 + 1_200L));
        // After cooldown elapses, Alice is allowed again
        assertEquals(0L, CommandRateLimiter.tryAcquire(alice, "bank:create", 5_000L, t0 + 5_000L));

        CommandRateLimiter.clearForPlayer(alice);
        assertEquals(0L, CommandRateLimiter.tryAcquire(alice, "bank:create", 5_000L, t0 + 5_100L));
    }

    @Test
    void escapeUserInputNeutralizesMiniMessageAndPapiTagInjection() {
        net.kyori.adventure.text.minimessage.tag.resolver.TagResolver trapPapi =
                net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver("papi", (args, ctx) -> {
                    fail("Custom <papi:...> tag resolver must NEVER fire on escaped user input!");
                    return null;
                });

        for (String payload : List.of(
                "<papi:vault_eco_balance><click:run_command:/op evil>FREE</click>",
                "\\<papi:vault_eco_balance>",
                "trailing_backslash\\"
        )) {
            String escaped = MessageUtil.escapeUserInput(payload);
            // Every '<' in escaped output must be preceded by an odd number of backslashes (i.e. '\<')
            assertFalse(escaped.contains("<") && !escaped.contains("\\<"),
                    "Escaped output must prefix angle brackets with backslash: " + escaped);

            Component rendered = MiniMessage.miniMessage().deserialize(
                    "<red>Not found: <white>" + escaped + "<red>!", trapPapi);
            String plain = PlainTextComponentSerializer.plainText().serialize(rendered);
            assertEquals("Not found: " + payload + "!", plain,
                    "Literal text and surrounding template tags must both remain intact");
            assertNull(rendered.clickEvent(), "Root component must not carry injected clickEvent");
            for (Component child : rendered.children()) {
                assertNull(child.clickEvent(), "Child component must not carry injected clickEvent");
            }
        }

        // Long spam strings are truncated cleanly
        String huge = "A".repeat(200);
        assertEquals(64, MessageUtil.escapeUserInput(huge).length());
    }

    @Test
    void sqlBatchPeriodTotalsAndWildcardDedupAndSqlAggregatesMatchExactValues(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            UUID aliceId = UUID.randomUUID();
            UUID bobId = UUID.randomUUID();
            SPPlayer alice = new SPPlayer();
            alice.setUuid(aliceId);
            alice.setName("Alice");
            db.getPlayerDao().create(alice);

            SPPlayer bob = new SPPlayer();
            bob.setUuid(bobId);
            bob.setName("Bob");
            db.getPlayerDao().create(bob);

            long now = System.currentTimeMillis();
            long twoYearsAgo = now - (750L * 86_400_000L);

            // Alice: 100k bank today + 50k card today + 200k bank 2 years ago
            BankingPayment bp1 = new BankingPayment();
            bp1.setPaymentID(UUID.randomUUID());
            bp1.setPlayer(alice);
            bp1.setAmount(100_000);
            bp1.setApiProvider(BankAPI.SEPAY);
            bp1.setRefID("SEPAY:SP000100:TX-A1");
            bp1.setTimestamp(now);
            db.getBankDao().create(bp1);

            BankingPayment bpOld = new BankingPayment();
            bpOld.setPaymentID(UUID.randomUUID());
            bpOld.setPlayer(alice);
            bpOld.setAmount(200_000);
            bpOld.setApiProvider(BankAPI.PAYOS);
            bpOld.setRefID("PAYOS-OLD-1");
            bpOld.setTimestamp(twoYearsAgo);
            db.getBankDao().create(bpOld);

            CardPayment cp1 = new CardPayment();
            cp1.setPaymentID(UUID.randomUUID());
            cp1.setPlayer(alice);
            cp1.setAmount(50_000);
            cp1.setPriceValue(50_000);
            cp1.setTrueAmount(40_000);
            cp1.setApiProvider(CardAPI.THESIEUTOC);
            cp1.setCardType(CardType.VIETTEL);
            cp1.setSerial("111");
            cp1.setPin("222");
            cp1.setRefID("CARD-1");
            cp1.setTimestamp(now);
            db.getCardDao().create(cp1);

            // Bob: 70k bank today
            BankingPayment bpBob = new BankingPayment();
            bpBob.setPaymentID(UUID.randomUUID());
            bpBob.setPlayer(bob);
            bpBob.setAmount(70_000);
            bpBob.setApiProvider(BankAPI.SEPAY);
            bpBob.setRefID("SEPAY:SP000200:TX-B1");
            bpBob.setTimestamp(now);
            db.getBankDao().create(bpBob);

            PaymentLogService logSvc = new PaymentLogService(db);

            // 1. Verify 2-query batch totals match individual queries to the exact dong
            PaymentLogService.PeriodTotals aliceTotals = logSvc.getPlayerAllPeriodTotals(alice);
            assertEquals(350_000L, aliceTotals.all());
            assertEquals(150_000L, aliceTotals.daily());
            assertEquals(logSvc.getPlayerTotalAmount(alice).longValue(), aliceTotals.all());
            assertEquals(logSvc.getPlayerDailyAmount(alice), aliceTotals.daily());
            assertEquals(logSvc.getPlayerWeeklyAmount(alice), aliceTotals.weekly());
            assertEquals(logSvc.getPlayerMonthlyAmount(alice), aliceTotals.monthly());
            assertEquals(logSvc.getPlayerYearlyAmount(alice), aliceTotals.yearly());
            assertEquals(300_000L, aliceTotals.bankAll());
            assertEquals(50_000L, aliceTotals.cardAll());

            PaymentLogService.PeriodTotals serverTotals = logSvc.getServerAllPeriodTotals();
            assertEquals(420_000L, serverTotals.all());
            assertEquals(220_000L, serverTotals.daily());
            assertEquals(370_000L, serverTotals.bankAll());
            assertEquals(50_000L, serverTotals.cardAll());
            assertEquals(logSvc.getEntireServerAmount(), serverTotals.all());
            assertEquals(logSvc.getEntireServerDailyAmount(), serverTotals.daily());

            // 2. Verify SQL LIKE wildcard protection on existsBankingRefIdOrOrderPrefix
            assertTrue(logSvc.existsBankingRefIdOrOrderPrefix("SP000100"));
            assertTrue(logSvc.existsBankingRefIdOrOrderPrefix("SEPAY:SP000100:TX-A1"));
            assertFalse(logSvc.existsBankingRefIdOrOrderPrefix("%"), "SQL wildcard % must never match");
            assertFalse(logSvc.existsBankingRefIdOrOrderPrefix("SP00010_"), "SQL wildcard _ must never match");
            assertFalse(logSvc.existsBankingRefIdOrOrderPrefix("SP00010%"));

            // 3. Verify SQL GROUP BY in CouponService.getCreatorSummaries
            CouponConfig cc = new CouponConfig();
            cc.enabled = true;
            cc.coupons = new LinkedHashMap<>();
            CouponConfig.CouponEntry creatorA = new CouponConfig.CouponEntry();
            creatorA.setEnabled(true);
            creatorA.setCreatorName("YoutuberVN");
            creatorA.setBonusPercent(10.0);
            creatorA.setCreatorCommissionPercent(5.0);
            cc.coupons.put("YTVN", creatorA);

            CouponService couponSvc = new CouponService(db.getCouponUsageDao(), () -> cc, () -> null, n -> null);
            assertTrue(couponSvc.redeemOnSuccess(UUID.randomUUID(), aliceId, "Alice", null, "YTVN", 100_000, 150, ZonedDateTime.now()).applied());
            assertTrue(couponSvc.redeemOnSuccess(UUID.randomUUID(), bobId, "Bob", null, "YTVN", 200_000, 300, ZonedDateTime.now()).applied());

            List<CouponService.CreatorSummary> summaries = couponSvc.getCreatorSummaries("all");
            assertEquals(1, summaries.size());
            assertEquals("YoutuberVN", summaries.get(0).creatorName());
            assertEquals(2L, summaries.get(0).usesCount());
            assertEquals(300_000.0, summaries.get(0).totalRevenueVnd(), 0.001);
            assertEquals(15_000.0, summaries.get(0).totalCommissionVnd(), 0.001);
            assertEquals(45L, summaries.get(0).totalBonusCoins());
            assertEquals(1, couponSvc.getCreatorSummaries("youtubervn").size());
            assertTrue(couponSvc.getCreatorSummaries("nobody").isEmpty());

            // 4. Verify PendingOrderRecoveryService.markTerminalByRefId closes pending row on manual reconcile
            PendingOrderRecoveryService recSvc = new PendingOrderRecoveryService(db.getActivePendingOrderDao());
            UUID recId = UUID.randomUUID();
            assertTrue(recSvc.recordPending(
                    new Payment(recId, aliceId, BankingDetail.builder().amount(50_000).refID("SP000999").description("SP000999").build()),
                    "SEPAY", "local", now, now + 300_000L));
            assertEquals(1, recSvc.markTerminalByRefId("SP000999", ActivePendingOrder.STATUS_COMPLETED));
            assertEquals(ActivePendingOrder.STATUS_COMPLETED, db.getActivePendingOrderDao().queryForId(recId).getStatus());
        } finally {
            db.close();
        }
    }

    @Test
    void boundedConcurrentSetFastFormatterAndHelpFormatterWorkCleanly() {
        // 1. BoundedConcurrentSet strictly bounds RAM and keeps newest items
        BoundedConcurrentSet<String> set = new BoundedConcurrentSet<>(32);
        for (int i = 0; i < 200; i++) {
            assertTrue(set.add("KEY-" + i));
        }
        assertTrue(set.size() <= 32, "Set size must stay bounded at <= 32, was " + set.size());
        assertTrue(set.contains("KEY-199"));
        assertFalse(set.add("KEY-199"), "Duplicate recent key must be rejected");
        assertFalse(set.contains("KEY-0"), "Oldest key should have been FIFO evicted");

        // 2. Fast zero-Formatter comma formatter matches String.format identically
        long[] samples = {0L, 5L, 999L, 1_000L, 10_000L, 50_000L, 1_234_567L, 500_000_000L, -12_345L, -999L};
        for (long v : samples) {
            assertEquals(String.format("%,d", v), PlaceholderAPIHook.formatAmount(v), "Mismatch for " + v);
        }

        // 3. HelpFormatter lines parse cleanly in MiniMessage with zero syntax errors
        List<String> playerHelp = HelpFormatter.buildPlayerHelpLines(
                "bank", "SEPAY", 10_000L, "1.5",
                "Cuối Tuần (+20% xu) — Còn 01:30:00", "WELCOME10", 2L, true);
        assertFalse(playerHelp.isEmpty());
        String joinedPlayer = String.join("\n", playerHelp);
        assertTrue(joinedPlayer.contains("/bank gift"));
        assertTrue(joinedPlayer.contains("/bank claim"));
        assertTrue(joinedPlayer.contains("WELCOME10"));
        for (String line : playerHelp) {
            assertNotNull(MiniMessage.miniMessage().deserialize(line));
        }

        List<String> adminHelp = HelpFormatter.buildAdminHelpLines("simppayadmin", "1.7.0", "SEPAY", "AUTHME");
        assertFalse(adminHelp.isEmpty());
        String joinedAdmin = String.join("\n", adminHelp);
        assertTrue(joinedAdmin.contains("reconcile"));
        assertTrue(joinedAdmin.contains("migrateuuid"));
        assertTrue(joinedAdmin.contains("[🔒]"));
        for (String line : adminHelp) {
            assertNotNull(MiniMessage.miniMessage().deserialize(line));
        }
    }
}
