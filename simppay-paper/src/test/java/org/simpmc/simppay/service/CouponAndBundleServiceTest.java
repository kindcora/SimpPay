package org.simpmc.simppay.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CouponConfig;
import org.simpmc.simppay.config.types.DatabaseConfig;
import org.simpmc.simppay.database.Database;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CouponAndBundleServiceTest {

    @Test
    void couponAndCreatorAffiliateEnforcesLimitsIdempotencyAndTracksCommission(@TempDir Path tempDir) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig();
        dbCfg.setType("h2");
        Database db = new Database(dbCfg, tempDir.toFile());
        try {
            CouponConfig cfg = new CouponConfig();
            cfg.enabled = true;
            cfg.coupons = new LinkedHashMap<>();
            cfg.coupons.put("TET2026", new CouponConfig.CouponEntry(
                    true, 20.0, 5L, 20_000L, 2, 1, "31/12/2026 23:59", "", 0.0, List.of("say {player} used TET2026")));
            cfg.coupons.put("EXPIRED", new CouponConfig.CouponEntry(
                    true, 50.0, 0L, 10_000L, 0, 0, "01/01/2020 00:00", "", 0.0, List.of()));
            cfg.coupons.put("YOUTUBER_A", new CouponConfig.CouponEntry(
                    true, 5.0, 0L, 10_000L, 0, 0, "", "SteveYT", 10.0, List.of()));

            CouponService service = new CouponService(db.getCouponUsageDao(), () -> cfg);
            ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
            ZonedDateTime now = ZonedDateTime.of(2026, 6, 1, 12, 0, 0, 0, vn);

            UUID p1 = UUID.randomUUID();
            UUID p2 = UUID.randomUUID();
            UUID p3 = UUID.randomUUID();

            // Expired & minAmount checks
            assertFalse(service.validate(p1, "EXPIRED", 50_000, now).valid());
            assertFalse(service.validate(p1, "tet2026", 10_000, now).valid());

            // Player 1 selects and redeems TET2026
            CouponService.ValidationResult sel = service.selectCodeForPlayer(p1, "tet2026", 0, now);
            assertTrue(sel.valid());
            assertEquals("TET2026", service.getActiveCode(p1));

            UUID pay1 = UUID.randomUUID();
            CouponService.RedemptionResult r1 = service.redeemOnSuccess(pay1, p1, "Alice", "tet2026", 100_000, 150, now);
            assertTrue(r1.applied());
            // 20% of 150 = 30 + flat 5 = 35 bonus coins
            assertEquals(35L, r1.bonusCoins());
            // Exhausted single-use coupon cleared from player active selection
            assertNull(service.getActiveCode(p1));

            // Idempotent: re-calling redeemOnSuccess with SAME paymentId returns none
            assertFalse(service.redeemOnSuccess(pay1, p1, "Alice", "TET2026", 100_000, 150, now).applied());
            // Per-player limit (1) blocks p1 from redeeming again
            assertFalse(service.validate(p1, "TET2026", 100_000, now).valid());

            // Player 2 redeems (hits maxTotalUses = 2)
            assertTrue(service.redeemOnSuccess(UUID.randomUUID(), p2, "Bob", "TET2026", 50_000, 75, now).applied());
            // Player 3 blocked by maxTotalUses = 2
            assertFalse(service.validate(p3, "TET2026", 50_000, now).valid());

            // Creator code allows repeated uses & tracks commission accurately
            assertTrue(service.selectCodeForPlayer(p1, "youtuber_a", 0, now).valid());
            CouponService.RedemptionResult c1 = service.redeemOnSuccess(UUID.randomUUID(), p1, "Alice", "YOUTUBER_A", 200_000, 300, now);
            assertTrue(c1.applied());
            assertEquals("SteveYT", c1.creatorName());
            assertEquals(15L, c1.bonusCoins()); // 5% of 300
            assertEquals(20_000.0, c1.commissionVnd(), 0.01); // 10% of 200,000
            // Unlimited per-player creator code stays sticky
            assertEquals("YOUTUBER_A", service.getActiveCode(p1));

            assertTrue(service.redeemOnSuccess(UUID.randomUUID(), p2, "Bob", "YOUTUBER_A", 100_000, 150, now).applied());

            List<CouponService.CreatorSummary> summaries = service.getCreatorSummaries(null);
            assertEquals(1, summaries.size());
            assertEquals("SteveYT", summaries.get(0).creatorName());
            assertEquals(2L, summaries.get(0).usesCount());
            assertEquals(300_000.0, summaries.get(0).totalRevenueVnd(), 0.01);
            assertEquals(30_000.0, summaries.get(0).totalCommissionVnd(), 0.01);
            assertEquals(4L, service.getTotalUsageCount());
        } finally {
            db.close();
        }
    }

    @Test
    void bundleServiceEnforcesLifetimeAndRollingCooldownLimitsIdempotently(@TempDir Path tempDir) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig();
        dbCfg.setType("h2");
        Database db = new Database(dbCfg, tempDir.toFile());
        try {
            BundlesConfig cfg = new BundlesConfig();
            BundleService service = new BundleService(db.getBundlePurchaseDao(), () -> cfg);
            UUID player = UUID.randomUUID();
            long day0 = 1_750_000_000_000L;
            long dayMillis = 86_400_000L;

            // Default "tan-thu" has maxPurchasesPerPlayer = 1, cooldownDays = 0 (lifetime)
            BundleService.BundleCheckResult check1 = service.checkPurchaseAllowed(player, "tan-thu", day0);
            assertTrue(check1.allowed());
            assertEquals(20_000L, check1.bundle().getPriceVnd());
            assertEquals(1L, check1.remainingCount());

            UUID pay1 = UUID.randomUUID();
            assertTrue(service.recordPurchase(pay1, player, "Alice", "tan-thu", 20_000, day0));
            // Idempotent duplicate paymentId ignored
            assertFalse(service.recordPurchase(pay1, player, "Alice", "tan-thu", 20_000, day0));

            // 2nd lifetime purchase blocked even 100 days later
            assertFalse(service.checkPurchaseAllowed(player, "tan-thu", day0 + 100 * dayMillis).allowed());

            // Default "combo-key" has maxPurchasesPerPlayer = 3, cooldownDays = 7
            for (int i = 0; i < 3; i++) {
                assertTrue(service.checkPurchaseAllowed(player, "combo-key", day0 + i * dayMillis).allowed());
                assertTrue(service.recordPurchase(UUID.randomUUID(), player, "Alice", "combo-key", 50_000, day0 + i * dayMillis));
            }
            // 4th purchase on day 5 blocked
            assertFalse(service.checkPurchaseAllowed(player, "combo-key", day0 + 5 * dayMillis).allowed());
            // On day 8 (day 0 purchase aged past 7-day rolling window) -> allowed again!
            BundleService.BundleCheckResult afterCooldown = service.checkPurchaseAllowed(player, "combo-key", day0 + 8 * dayMillis);
            assertTrue(afterCooldown.allowed());
            assertEquals(1L, afterCooldown.remainingCount());

            BundleService.BundleStats stats = service.getBundleStats();
            assertEquals(4L, stats.totalPurchases());
            assertEquals(170_000.0, stats.totalRevenueVnd(), 0.01);

            // Verify non-blocking preloaded cache matches DB and invalidates on new purchase
            service.preloadPlayerHistory(player);
            assertEquals(1L, service.getCachedPlayerPurchaseCount(player, "tan-thu", 0, System.currentTimeMillis()));
            assertEquals(3L, service.getCachedPlayerPurchaseCount(player, "combo-key", 0, System.currentTimeMillis()));
            service.recordPurchase(UUID.randomUUID(), player, "Alice", "vip-thang", 100_000, System.currentTimeMillis());
            // Cache invalidated until next preload
            assertEquals(0L, service.getCachedPlayerPurchaseCount(player, "vip-thang", 0, System.currentTimeMillis()));
            service.preloadPlayerHistory(player);
            assertEquals(1L, service.getCachedPlayerPurchaseCount(player, "vip-thang", 0, System.currentTimeMillis()));
        } finally {
            db.close();
        }
    }
}
