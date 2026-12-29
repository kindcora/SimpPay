package org.simpmc.simppay.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.config.types.CelebrationConfig;
import org.simpmc.simppay.config.types.MonthlyPassConfig;
import org.simpmc.simppay.config.types.VipTierConfig;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.ActivePendingOrder;
import org.simpmc.simppay.database.entities.BankingPayment;
import org.simpmc.simppay.database.entities.CardPayment;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.handler.data.BankAPI;
import org.simpmc.simppay.handler.data.CardAPI;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.service.database.PlayerDataService;
import org.simpmc.simppay.service.database.PlayerService;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GrowthEngineTest {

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
    void vipTierProgressionBonusCoinsAndIdempotentRankUp(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            VipTierConfig cfg = new VipTierConfig();
            PlayerService ps = new PlayerService(db.getPlayerDao());
            PlayerDataService pds = new PlayerDataService(db.getPlayerDataDao());
            PendingRewardService prs = new PendingRewardService(db.getPendingRewardDao(), () -> null);
            VipTierService vipSvc = new VipTierService(ps, pds, prs, () -> cfg);

            // Progress computation across tiers
            VipTierService.VipStatus s0 = vipSvc.resolveStatus(50_000L);
            assertFalse(s0.hasCurrentTier());
            assertEquals("vip1", s0.nextTier().getId());
            assertEquals(50_000L, s0.remainingToNextVnd());
            assertEquals(50.0, s0.progressPercent(), 0.01);
            assertEquals(0.0, s0.bonusPercent(), 0.001);

            VipTierService.VipStatus s1 = vipSvc.resolveStatus(150_000L);
            assertEquals("vip1", s1.currentTierId());
            assertEquals("vip2", s1.nextTier().getId());
            assertEquals(150_000L, s1.remainingToNextVnd());
            assertEquals(5.0, s1.bonusPercent(), 0.001);
            assertEquals(7L, VipTierService.computeVipBonusCoins(150L, 5.0));
            assertEquals(10L, VipTierService.computeVipBonusCoins(200L, 5.0));

            VipTierService.VipStatus sMax = vipSvc.resolveStatus(5_000_000L);
            assertTrue(sMax.isMaxTier());
            assertEquals("svip", sMax.currentTierId());
            assertEquals(20.0, sMax.bonusPercent(), 0.001);

            // Idempotent rank-up reward evaluation
            UUID aliceId = UUID.randomUUID();
            SPPlayer alice = new SPPlayer();
            alice.setUuid(aliceId);
            alice.setName("AliceVIP");
            db.getPlayerDao().create(alice);

            List<VipTierConfig.VipTierEntry> unlocked1 = vipSvc.evaluateAndGrantNewTiers(UUID.randomUUID(), aliceId, "AliceVIP", 350_000L);
            assertEquals(2, unlocked1.size(), "350k must unlock both vip1 (100k) and vip2 (300k)");
            assertEquals(2L, prs.getPendingCount(aliceId), "Both rank-up commands queued for offline player");

            // Re-evaluating at 400k must NOT duplicate vip1 or vip2!
            List<VipTierConfig.VipTierEntry> unlocked2 = vipSvc.evaluateAndGrantNewTiers(UUID.randomUUID(), aliceId, "AliceVIP", 400_000L);
            assertTrue(unlocked2.isEmpty(), "Already-claimed VIP tiers must never fire twice");
            assertEquals(2L, prs.getPendingCount(aliceId));

            // Crossing 1,000,000 unlocks ONLY vip3
            List<VipTierConfig.VipTierEntry> unlocked3 = vipSvc.evaluateAndGrantNewTiers(UUID.randomUUID(), aliceId, "AliceVIP", 1_050_000L);
            assertEquals(1, unlocked3.size());
            assertEquals("vip3", unlocked3.get(0).getId());
            assertEquals(3L, prs.getPendingCount(aliceId));
        } finally {
            db.close();
        }
    }

    @Test
    void leaderboardSqlGroupByRanksPlayersAndComputesExactGapToOvertake(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            UUID u1 = UUID.randomUUID(), u2 = UUID.randomUUID(), u3 = UUID.randomUUID(), u4 = UUID.randomUUID();
            for (Object[] pair : new Object[][]{{u1, "TopOne"}, {u2, "SecondGuy"}, {u3, "ThirdGuy"}, {u4, "Noob"}}) {
                SPPlayer p = new SPPlayer();
                p.setUuid((UUID) pair[0]);
                p.setName((String) pair[1]);
                db.getPlayerDao().create(p);
            }

            long now = System.currentTimeMillis();
            long twoMonthsAgo = now - (65L * 86_400_000L);

            // TopOne: 200k bank today + 100k card today = 300k monthly, + 500k bank 2 months ago = 800k ALL
            db.getBankDao().create(bankRow(u1, 200_000, now, "REF-1"));
            db.getCardDao().create(cardRow(u1, 100_000, now, "CREF-1"));
            db.getBankDao().create(bankRow(u1, 500_000, twoMonthsAgo, "REF-OLD"));

            // SecondGuy: 250k today
            db.getBankDao().create(bankRow(u2, 250_000, now, "REF-2"));

            // ThirdGuy: 100k today
            db.getBankDao().create(bankRow(u3, 100_000, now, "REF-3"));

            LeaderboardService lb = new LeaderboardService(db);

            LeaderboardService.LeaderboardSnapshot monthly = lb.getSnapshot(LeaderboardService.Period.MONTHLY, now);
            assertEquals(3, monthly.entries().size());
            assertEquals("TopOne", monthly.getAtRank(1).playerName());
            assertEquals(300_000L, monthly.getAtRank(1).totalVnd());
            assertEquals("SecondGuy", monthly.getAtRank(2).playerName());
            assertEquals(250_000L, monthly.getAtRank(2).totalVnd());
            assertEquals("ThirdGuy", monthly.getAtRank(3).playerName());

            // Gap to overtake check: SecondGuy needs 50,000đ to match/overtake TopOne
            LeaderboardService.PlayerRankInfo secondInfo = monthly.findPlayerRank(u2, 250_000L);
            assertEquals(2, secondInfo.rank());
            assertEquals("TopOne", secondInfo.targetAbove().playerName());
            assertEquals(50_000L, secondInfo.gapToAboveVnd());

            // Unranked player compares against bottom of top list (ThirdGuy = 100k)
            LeaderboardService.PlayerRankInfo noobInfo = monthly.findPlayerRank(u4, 0L);
            assertFalse(noobInfo.isRanked());
            assertEquals("ThirdGuy", noobInfo.targetAbove().playerName());
            assertEquals(100_000L, noobInfo.gapToAboveVnd());

            // ALL period includes the 2-month-old 500k deposit for TopOne = 800k
            LeaderboardService.LeaderboardSnapshot all = lb.getSnapshot(LeaderboardService.Period.ALL, now);
            assertEquals(800_000L, all.getAtRank(1).totalVnd());
        } finally {
            db.close();
        }
    }

    @Test
    void monthlyPassActivationStackingAntiAltAnd12ThreadAtomicDailyClaim(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            MonthlyPassConfig cfg = new MonthlyPassConfig();
            cfg.enabled = true;
            cfg.priceVnd = 50_000L;
            cfg.durationDays = 30;
            cfg.maxStackDays = 60;
            cfg.instantCoins = 30L;
            cfg.dailyCoins = 5L;
            cfg.maxActivePerIp = 1;

            MonthlyPassService passSvc = new MonthlyPassService(db.getMonthlyPassDao(), () -> cfg);
            UUID alice = UUID.randomUUID();
            UUID altAccount = UUID.randomUUID();
            long day1 = 1_767_225_600_000L; // 2026-01-01 00:00:00 UTC (07:00 GMT+7)
            UUID pay1 = UUID.randomUUID();

            // 1. Activate pass + idempotent replay check
            MonthlyPassService.ActivationResult act1 = passSvc.activateOrExtendPass(pay1, alice, "Alice", 50_000, "ip-hash-1", day1);
            assertTrue(act1.activated());
            assertEquals(30, act1.totalDaysRemaining());
            assertEquals(30L, act1.instantCoins());

            MonthlyPassService.ActivationResult dup = passSvc.activateOrExtendPass(pay1, alice, "Alice", 50_000, "ip-hash-1", day1);
            assertFalse(dup.activated());
            assertTrue(dup.duplicateSkipped());

            // 2. Anti-Alt IP check blocks alt account on same IP
            assertFalse(passSvc.checkPurchaseAllowed(altAccount, "ip-hash-1", day1).allowed());
            assertTrue(passSvc.checkPurchaseAllowed(altAccount, "ip-hash-2", day1).allowed());

            // 3. Early renewal stacks to 60 days, then 3rd purchase blocked by maxStackDays=60
            assertTrue(passSvc.checkPurchaseAllowed(alice, "ip-hash-1", day1).allowed());
            MonthlyPassService.ActivationResult act2 = passSvc.activateOrExtendPass(UUID.randomUUID(), alice, "Alice", 50_000, "ip-hash-1", day1);
            assertTrue(act2.activated());
            assertEquals(60, act2.totalDaysRemaining());
            assertFalse(passSvc.checkPurchaseAllowed(alice, "ip-hash-1", day1).allowed(), "Stacking beyond maxStackDays=60 must be blocked");

            // 4. 12-thread concurrent daily claim spam -> strictly ONE thread wins!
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
                    MonthlyPassService.DailyClaimResult r = passSvc.claimDaily(alice, "Alice", day1);
                    if (r.claimed()) {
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
            assertEquals(1, wins.get(), "Exactly ONE concurrent thread must win daily Monthly Pass claim!");

            // 5. Next day (GMT+7) unlocks daily claim cleanly
            long day2 = day1 + 86_400_000L;
            MonthlyPassService.DailyClaimResult rDay2 = passSvc.claimDaily(alice, "Alice", day2);
            assertTrue(rDay2.claimed());
            assertEquals(5L, rDay2.coinsGranted());
            assertEquals(2, rDay2.totalDaysClaimed());

            // 6. UUID Migration preserves pass expiry & claims!
            UUID aliceNew = UUID.randomUUID();
            SPPlayer oldProfile = new SPPlayer();
            oldProfile.setUuid(alice);
            oldProfile.setName("Alice");
            db.getPlayerDao().create(oldProfile);

            UuidMigrationService mig = new UuidMigrationService(db);
            assertTrue(mig.migrate(alice, aliceNew, "AlicePremium").success());
            MonthlyPassService.PassStatus migratedStatus = passSvc.getStatus(aliceNew, day2);
            assertTrue(migratedStatus.active());
            assertEquals(2, migratedStatus.totalDaysClaimed());
            assertFalse(passSvc.getStatus(alice, day2).active());

            // 7. PendingOrderRecoveryService preserves passId across crash/restart
            PendingOrderRecoveryService recSvc = new PendingOrderRecoveryService(db.getActivePendingOrderDao());
            BankingDetail passDetail = BankingDetail.builder()
                    .amount(50_000)
                    .refID("SP000999")
                    .description("SP000999")
                    .passId(MonthlyPassService.DEFAULT_PASS_ID)
                    .build();
            UUID passPayId = UUID.randomUUID();
            assertTrue(recSvc.recordPending(new Payment(passPayId, aliceNew, passDetail), "SEPAY", "srv-1", day2, day2 + 300_000L));
            List<ActivePendingOrder> rows = recSvc.findPendingForServer("srv-1");
            assertEquals(1, rows.size());
            assertEquals(MonthlyPassService.DEFAULT_PASS_ID, rows.get(0).getPassId());
        } finally {
            db.close();
        }
    }

    @Test
    void celebrationThankButtonAntiAltCapAndPersistentCommunityGoalRollover(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            CelebrationConfig cfg = new CelebrationConfig();
            cfg.enabled = true;
            cfg.minCelebrateAmountVnd = 100_000L;
            cfg.thankButtonEnabled = true;
            cfg.thankWindowSeconds = 60;
            cfg.maxThankRewardsPerDeposit = 2;
            cfg.thankerBonusCoins = 3L;
            cfg.donorBonusCoinsPerThank = 1L;
            cfg.communityGoalEnabled = true;
            cfg.communityGoalTargetVnd = 500_000L;

            CelebrationService celebSvc = new CelebrationService(db.getNetworkCounterDao(), () -> cfg);
            long t0 = 1_767_225_600_000L;
            UUID donor = UUID.randomUUID();
            UUID friend1 = UUID.randomUUID();
            UUID friend1Alt = UUID.randomUUID();
            UUID friend2 = UUID.randomUUID();
            UUID friend3 = UUID.randomUUID();

            // Below threshold -> no celebration token
            assertNull(celebSvc.triggerBigDepositCelebration(donor, "RichGuy", 50_000L, t0));

            // At threshold -> creates valid thank token
            String token = celebSvc.triggerBigDepositCelebration(donor, "RichGuy", 200_000L, t0);
            assertNotNull(token);

            // Donor cannot self-thank
            assertFalse(celebSvc.processThank(token, donor, "RichGuy", "ip-donor", t0 + 1_000L).accepted());

            // Friend 1 thanks -> rewarded
            CelebrationService.ThankResult r1 = celebSvc.processThank(token, friend1, "Friend1", "ip-1", t0 + 2_000L);
            assertTrue(r1.accepted());
            assertEquals(3L, r1.thankerCoins());
            assertEquals(1L, r1.donorCoins());

            // Duplicate click by Friend 1 blocked
            assertFalse(celebSvc.processThank(token, friend1, "Friend1", "ip-1", t0 + 3_000L).accepted());

            // Alt account on Friend 1's IP blocked
            assertFalse(celebSvc.processThank(token, friend1Alt, "Friend1Alt", "ip-1", t0 + 4_000L).accepted());

            // Friend 2 thanks -> rewarded (hits max cap = 2)
            CelebrationService.ThankResult r2 = celebSvc.processThank(token, friend2, "Friend2", "ip-2", t0 + 5_000L);
            assertTrue(r2.accepted());
            assertEquals(3L, r2.thankerCoins());

            // Friend 3 can still thank socially, but reward coins capped to 0
            CelebrationService.ThankResult r3 = celebSvc.processThank(token, friend3, "Friend3", "ip-3", t0 + 6_000L);
            assertTrue(r3.accepted());
            assertEquals(0L, r3.thankerCoins());
            assertEquals(0L, r3.donorCoins());

            // Expired token rejected
            assertFalse(celebSvc.processThank(token, UUID.randomUUID(), "LateGuy", "ip-4", t0 + 65_000L).accepted());

            // Community Donation Goal persistent rollover + overflow + paymentId idempotency
            UUID p1 = UUID.randomUUID();
            CelebrationService.GoalProgress g1 = celebSvc.recordDepositForCommunityGoal(p1, 350_000L);
            assertEquals(350_000L, g1.currentVnd());
            assertEquals(0, g1.triggersCompletedNow());

            // Duplicate paymentId does NOT double-count!
            CelebrationService.GoalProgress g1Dup = celebSvc.recordDepositForCommunityGoal(p1, 350_000L);
            assertEquals(350_000L, g1Dup.currentVnd());

            // Next deposit of 800k -> 350k + 800k = 1,150k -> crosses 500k TWICE, leaves 150k overflow persisted in DB!
            CelebrationService.GoalProgress g2 = celebSvc.recordDepositForCommunityGoal(UUID.randomUUID(), 800_000L);
            assertEquals(2, g2.triggersCompletedNow());
            assertEquals(150_000L, g2.currentVnd());

            // Fresh service instance after restart reloads exact 150k overflow from DB!
            CelebrationService reloaded = new CelebrationService(db.getNetworkCounterDao(), () -> cfg);
            reloaded.loadGoalProgressFromDb();
            assertEquals(150_000L, reloaded.getCachedGoalProgress().currentVnd());
        } finally {
            db.close();
        }
    }

    private static BankingPayment bankRow(UUID playerUuid, double amount, long ts, String ref) {
        SPPlayer p = new SPPlayer();
        p.setUuid(playerUuid);
        BankingPayment bp = new BankingPayment();
        bp.setPaymentID(UUID.randomUUID());
        bp.setPlayer(p);
        bp.setAmount(amount);
        bp.setTimestamp(ts);
        bp.setRefID(ref);
        bp.setApiProvider(BankAPI.SEPAY);
        return bp;
    }

    private static CardPayment cardRow(UUID playerUuid, double amount, long ts, String ref) {
        SPPlayer p = new SPPlayer();
        p.setUuid(playerUuid);
        CardPayment cp = new CardPayment();
        cp.setPaymentID(UUID.randomUUID());
        cp.setPlayer(p);
        cp.setAmount(amount);
        cp.setPriceValue(amount);
        cp.setTrueAmount(amount * 0.8);
        cp.setTimestamp(ts);
        cp.setRefID(ref);
        cp.setCardType(CardType.VIETTEL);
        cp.setSerial("111");
        cp.setPin("222");
        cp.setApiProvider(CardAPI.THESIEUTOC);
        return cp;
    }
}
