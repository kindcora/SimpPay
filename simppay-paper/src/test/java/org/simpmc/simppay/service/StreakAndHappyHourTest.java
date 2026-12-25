package org.simpmc.simppay.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.DatabaseConfig;
import org.simpmc.simppay.config.types.HappyHourConfig;
import org.simpmc.simppay.config.types.StreakConfig;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.service.database.StreakService;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StreakAndHappyHourTest {

    @Test
    void streakIncrementsAcrossConsecutiveVietnamDaysAndNeverDoubleRewardsSameDay(@TempDir Path tempDir) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig();
        dbCfg.setType("h2");
        Database db = new Database(dbCfg, tempDir.toFile());
        try {
            StreakConfig cfg = new StreakConfig();
            cfg.enabled = true;
            cfg.minDailyAmount = 10_000L;
            cfg.timezone = "Asia/Ho_Chi_Minh";

            StreakService service = new StreakService(db.getStreakDao(), () -> cfg);
            UUID player = UUID.randomUUID();
            ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");

            // Below minimum daily amount -> does not start streak
            Instant day1Noon = ZonedDateTime.of(2026, 5, 1, 12, 0, 0, 0, vn).toInstant();
            StreakService.StreakUpdateResult tooSmall = service.recordPayment(player, 5_000, day1Noon);
            assertFalse(tooSmall.updated());
            assertEquals(0, service.getEffectiveStreak(player, day1Noon));

            // Day 1 at 23:55 VN -> streak 1
            Instant day1Late = ZonedDateTime.of(2026, 5, 1, 23, 55, 0, 0, vn).toInstant();
            StreakService.StreakUpdateResult d1 = service.recordPayment(player, 20_000, day1Late);
            assertTrue(d1.updated());
            assertEquals(1, d1.currentStreak());
            assertFalse(d1.rewardUnlocked());

            // Same calendar day -> no double increment
            StreakService.StreakUpdateResult d1Again = service.recordPayment(player, 50_000, day1Late.plusSeconds(60));
            assertFalse(d1Again.updated());
            assertEquals(1, d1Again.currentStreak());

            // Day 2 at 00:05 VN (10 mins later, across midnight!) -> streak 2
            Instant day2Early = ZonedDateTime.of(2026, 5, 2, 0, 5, 0, 0, vn).toInstant();
            StreakService.StreakUpdateResult d2 = service.recordPayment(player, 10_000, day2Early);
            assertTrue(d2.updated());
            assertEquals(2, d2.currentStreak());
            assertEquals(3, cfg.findNextMilestone(2));

            // Day 3 -> streak 3 unlocks day-3 reward (5 bonusCoins + command)
            Instant day3 = ZonedDateTime.of(2026, 5, 3, 10, 0, 0, 0, vn).toInstant();
            StreakService.StreakUpdateResult d3 = service.recordPayment(player, 10_000, day3);
            assertTrue(d3.updated());
            assertEquals(3, d3.currentStreak());
            assertTrue(d3.rewardUnlocked());
            assertEquals(5L, d3.bonusCoins());
            assertFalse(d3.rewardCommands().isEmpty());

            // Day 4 (yesterday was Day 3) -> effective streak is still 3
            Instant day4 = ZonedDateTime.of(2026, 5, 4, 15, 0, 0, 0, vn).toInstant();
            assertEquals(3, service.getEffectiveStreak(player, day4));

            // Day 5 (missed Day 4!) -> effective streak lapsed to 0, next deposit restarts at 1
            Instant day5 = ZonedDateTime.of(2026, 5, 5, 9, 0, 0, 0, vn).toInstant();
            assertEquals(0, service.getEffectiveStreak(player, day5));
            StreakService.StreakUpdateResult restart = service.recordPayment(player, 20_000, day5);
            assertTrue(restart.updated());
            assertEquals(1, restart.currentStreak());
        } finally {
            db.close();
        }
    }

    @Test
    void happyHourEvaluatesSameDayOvernightAndOverlappingWindowsAccurately() {
        HappyHourConfig cfg = new HappyHourConfig();
        cfg.enabled = true;
        cfg.timezone = "Asia/Ho_Chi_Minh";
        cfg.schedules = List.of(
                new HappyHourConfig.HappyHourWindow("Tối", List.of("FRIDAY"), "20:00", "22:00", 0.25),
                new HappyHourConfig.HappyHourWindow("Xuyên Đêm", List.of("FRIDAY"), "21:30", "01:30", 0.50)
        );
        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");

        // Friday 19:59 -> inactive
        assertTrue(HappyHourService.evaluateNow(cfg, ZonedDateTime.of(2026, 5, 1, 19, 59, 0, 0, vn)).isEmpty());

        // Friday 20:30 -> "Tối" (+25%)
        Optional<HappyHourService.ActiveHappyHour> at2030 = HappyHourService.evaluateNow(
                cfg, ZonedDateTime.of(2026, 5, 1, 20, 30, 0, 0, vn));
        assertTrue(at2030.isPresent());
        assertEquals("Tối", at2030.get().name());
        assertEquals(0.25, at2030.get().bonusRate(), 0.0001);
        assertEquals(5400L, at2030.get().remainingSeconds());

        // Friday 21:45 -> overlapping, selects higher bonusRate "Xuyên Đêm" (+50%)
        Optional<HappyHourService.ActiveHappyHour> at2145 = HappyHourService.evaluateNow(
                cfg, ZonedDateTime.of(2026, 5, 1, 21, 45, 0, 0, vn));
        assertTrue(at2145.isPresent());
        assertEquals("Xuyên Đêm", at2145.get().name());
        assertEquals(0.50, at2145.get().bonusRate(), 0.0001);

        // Saturday 01:00 -> still inside Friday's overnight window!
        Optional<HappyHourService.ActiveHappyHour> sat0100 = HappyHourService.evaluateNow(
                cfg, ZonedDateTime.of(2026, 5, 2, 1, 0, 0, 0, vn));
        assertTrue(sat0100.isPresent());
        assertEquals("Xuyên Đêm", sat0100.get().name());
        assertEquals(1800L, sat0100.get().remainingSeconds());

        // Saturday 01:30 -> exact end boundary is exclusive -> inactive
        assertTrue(HappyHourService.evaluateNow(cfg, ZonedDateTime.of(2026, 5, 2, 1, 30, 0, 0, vn)).isEmpty());

        // CoinsConfig stacking vs max behavior
        CoinsConfig coins = new CoinsConfig();
        coins.baseBankRate = 1.0;
        coins.extraBankRate = 0.5;
        coins.promoRate = 0.2;
        coins.promoEndTime = LocalDateTime.now().plusDays(1);

        assertEquals(0.5, coins.getEffectivePromoRate(0.5, false), 0.0001);
        assertEquals(0.7, coins.getEffectivePromoRate(0.5, true), 0.0001);
        // 100k with effective promo 0.5: (1.0 + 0.5 + 0.5) * 100 = 200 coins
        assertEquals(200L, coins.calculateBankCoins(100_000, 0.5));
    }
}
