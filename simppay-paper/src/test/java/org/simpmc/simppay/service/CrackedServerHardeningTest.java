package org.simpmc.simppay.service;

import org.bukkit.Material;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CouponConfig;
import org.simpmc.simppay.config.types.SecurityConfig;
import org.simpmc.simppay.data.card.CardType;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.*;
import org.simpmc.simppay.hook.AuthGuardHook;
import org.simpmc.simppay.service.database.PaymentLogService;
import org.simpmc.simppay.service.database.PlayerDataService;
import org.simpmc.simppay.service.database.PlayerService;
import org.simpmc.simppay.util.AdminSecurityGuard;
import org.simpmc.simppay.util.IpSecurityUtil;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CrackedServerHardeningTest {

    @AfterEach
    void cleanupAuthOverride() {
        AuthGuardHook.reset();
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

    private static ConsoleCommandSender stubConsole() {
        return (ConsoleCommandSender) Proxy.newProxyInstance(
                ConsoleCommandSender.class.getClassLoader(),
                new Class<?>[]{ConsoleCommandSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "CONSOLE";
                    case "hasPermission" -> true;
                    default -> null;
                }
        );
    }

    @Test
    void authGuardAndAdminSecurityGuardEnforceLoginConsoleLockAndExactCaseWhitelist() {
        UUID adminUuid = UUID.randomUUID();
        Player realAdmin = stubPlayer(adminUuid, "OwnerVN");
        Player wrongCaseImpersonator = stubPlayer(UUID.randomUUID(), "ownervn");
        Player randomOp = stubPlayer(UUID.randomUUID(), "HackerOP");
        ConsoleCommandSender console = stubConsole();

        SecurityConfig cfg = new SecurityConfig();
        cfg.consoleOnlySensitiveAdmin = true;
        cfg.consoleOnlyReconcile = false;
        cfg.sensitiveAdminWhitelist = new ArrayList<>(List.of("OwnerVN"));

        // 1. Unauthenticated admin is BLOCKED even if whitelisted!
        AuthGuardHook.setTestAuthOverride(p -> false);
        assertFalse(AuthGuardHook.isAuthenticated(realAdmin));
        assertFalse(AdminSecurityGuard.checkSensitiveAdmin(realAdmin, "fakebank", "100000", false, cfg));
        assertFalse(AdminSecurityGuard.checkSensitiveAdmin(realAdmin, "reconcile", "SP1 OwnerVN", true, cfg));

        // 2. Console is ALWAYS allowed
        assertTrue(AdminSecurityGuard.checkSensitiveAdmin(console, "fakebank", "100000 OwnerVN", false, cfg));
        assertTrue(AdminSecurityGuard.checkSensitiveAdmin(console, "migrateuuid", "a b", false, cfg));

        // 3. Authenticated players
        AuthGuardHook.setTestAuthOverride(p -> true);
        assertTrue(AdminSecurityGuard.checkSensitiveAdmin(realAdmin, "fakebank", "50000", false, cfg),
                "Exact-case whitelisted authenticated admin should be allowed");
        assertFalse(AdminSecurityGuard.checkSensitiveAdmin(wrongCaseImpersonator, "fakebank", "50000", false, cfg),
                "Wrong-case cracked impersonator 'ownervn' MUST be blocked when whitelist has 'OwnerVN'");
        assertFalse(AdminSecurityGuard.checkSensitiveAdmin(randomOp, "deleteplayer", "OwnerVN", false, cfg),
                "Non-whitelisted OP must be blocked from console-only sensitive admin commands");
        assertTrue(AdminSecurityGuard.checkSensitiveAdmin(randomOp, "reconcile", "SP123 Alice", true, cfg),
                "Reconcile allowed in-game when consoleOnlyReconcile=false");

        // 4. Locking reconcile to console-only as well
        cfg.consoleOnlyReconcile = true;
        assertFalse(AdminSecurityGuard.checkSensitiveAdmin(randomOp, "reconcile", "SP123 Alice", true, cfg));
        assertTrue(AdminSecurityGuard.checkSensitiveAdmin(realAdmin, "reconcile", "SP123 Alice", true, cfg));
    }

    @Test
    void ipSecurityUtilNormalizesHashesSaltsAndRespectsExemptions() {
        SecurityConfig cfg = new SecurityConfig();
        cfg.ipHashSalt = "my-network-secret-salt-2026";
        cfg.exemptIps = new ArrayList<>(List.of("127.0.0.1", "192.168."));

        assertEquals("203.0.113.42", IpSecurityUtil.normalizeIp("/::ffff:203.0.113.42%eth0"));
        assertNull(IpSecurityUtil.resolveTrackedIpHash("127.0.0.1", cfg), "Exact exempt IP must return null");
        assertNull(IpSecurityUtil.resolveTrackedIpHash("192.168.1.99", cfg), "Prefix exempt IP must return null");

        String h1 = IpSecurityUtil.resolveTrackedIpHash("/203.0.113.42", cfg);
        String h2 = IpSecurityUtil.resolveTrackedIpHash("::ffff:203.0.113.42", cfg);
        String hDifferent = IpSecurityUtil.resolveTrackedIpHash("198.51.100.7", cfg);

        assertNotNull(h1);
        assertEquals(64, h1.length(), "SHA-256 hex digest must be 64 chars");
        assertEquals(h1, h2, "Equivalent IPv4 & IPv4-mapped IPv6 addresses must hash identically");
        assertNotEquals(h1, hDifferent);
        assertFalse(h1.contains("203.0.113.42"), "Hash must never expose plaintext IP");
    }

    @Test
    void pendingRewardQueueIsIdempotentAndDeliversExactlyOnceUnder16ThreadConcurrency(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            PendingRewardService service = new PendingRewardService(db.getPendingRewardDao(), SecurityConfig::new);
            UUID playerUuid = UUID.randomUUID();
            UUID paymentId = UUID.randomUUID();

            List<String> cmds = List.of(
                    "give {player} diamond 64",
                    "crate key give {player} myth 5",
                    "lp user {player} parent addtemp vip 30d"
            );

            // Enqueue twice with same paymentId & sourceType -> idempotent (only 3 rows inserted)
            assertEquals(3, service.enqueueCommands(paymentId, playerUuid, "CrackPlayer", "BUNDLE", cmds));
            assertEquals(0, service.enqueueCommands(paymentId, playerUuid, "CrackPlayer", "BUNDLE", cmds));
            assertEquals(3L, service.getPendingCount(playerUuid));

            // 16 threads race simultaneously (simulating Join + AuthMe LoginEvent + /bank claim + multi-server MySQL)
            int threads = 16;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger totalClaimedRows = new AtomicInteger(0);
            List<Future<List<PendingReward>>> futures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    List<PendingReward> claimed = service.claimAllPendingAtomically(playerUuid, System.currentTimeMillis());
                    totalClaimedRows.addAndGet(claimed.size());
                    return claimed;
                }));
            }
            ready.await();
            go.countDown();

            for (Future<List<PendingReward>> f : futures) {
                f.get();
            }
            pool.shutdownNow();

            assertEquals(3, totalClaimedRows.get(),
                    "Across 16 concurrent claim attempts, each pending reward row MUST be delivered EXACTLY ONCE");
            assertEquals(0L, service.getPendingCount(playerUuid));
            assertTrue(service.claimAllPendingAtomically(playerUuid, System.currentTimeMillis()).isEmpty());
        } finally {
            db.close();
        }
    }

    @Test
    void antiAltIpGuardBlocksBundleCouponAndCreatorSelfReferralAlts(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            SecurityConfig secCfg = new SecurityConfig();
            secCfg.ipHashSalt = "salt-anti-alt-test";
            secCfg.blockCreatorSelfReferralSameIp = true;

            String sharedIpHash = IpSecurityUtil.resolveTrackedIpHash("203.0.113.10", secCfg);
            String otherIpHash = IpSecurityUtil.resolveTrackedIpHash("198.51.100.20", secCfg);

            // 1. Starter Bundle with maxPurchasesPerIp = 1
            BundlesConfig bundleCfg = new BundlesConfig();
            bundleCfg.bundles = new LinkedHashMap<>();
            bundleCfg.bundles.put("tan-thu", new BundlesConfig.BundleEntry(
                    true, "<gold>Gói Tân Thủ", Material.CHEST, 20_000L, false, 25L,
                    1, 1, 0, List.of("Starter"), List.of("give {player} diamond 10")
            ));
            BundleService bundleService = new BundleService(db.getBundlePurchaseDao(), () -> bundleCfg);

            UUID acc1 = UUID.randomUUID();
            UUID acc2SameIp = UUID.randomUUID();
            UUID acc3DiffIp = UUID.randomUUID();
            long now = 1_750_000_000_000L;

            assertTrue(bundleService.checkPurchaseAllowed(acc1, sharedIpHash, "tan-thu", now).allowed());
            assertTrue(bundleService.recordPurchase(UUID.randomUUID(), acc1, "Alt1", "tan-thu", 20_000, sharedIpHash, now));

            // Cracked alt on SAME IP is blocked from farming Starter Bundle
            BundleService.BundleCheckResult altCheck = bundleService.checkPurchaseAllowed(acc2SameIp, sharedIpHash, "tan-thu", now + 5_000);
            assertFalse(altCheck.allowed(), "Cracked alt on same IP must be blocked when maxPurchasesPerIp=1");
            assertTrue(altCheck.errorMessage().contains("IP"));

            // Legitimate player on DIFFERENT IP is allowed
            assertTrue(bundleService.checkPurchaseAllowed(acc3DiffIp, otherIpHash, "tan-thu", now + 5_000).allowed());

            // 2. Promo Coupon with maxUsesPerIp = 1 + Creator self-referral same-IP block
            CouponConfig couponCfg = new CouponConfig();
            couponCfg.coupons = new LinkedHashMap<>();
            couponCfg.coupons.put("WELCOME50", new CouponConfig.CouponEntry(
                    true, 50.0, 0L, 10_000L, 0, 1, 1, "", "", 0.0, List.of()
            ));
            couponCfg.coupons.put("MINHYT", new CouponConfig.CouponEntry(
                    true, 10.0, 0L, 10_000L, 0, 0, 0, "", "MinhYT", 5.0, List.of()
            ));

            SPPlayer creatorProfile = new SPPlayer();
            creatorProfile.setUuid(UUID.randomUUID());
            creatorProfile.setName("MinhYT");
            creatorProfile.setLastIpHash(sharedIpHash);
            db.getPlayerDao().create(creatorProfile);

            PlayerService playerService = new PlayerService(db.getPlayerDao());
            CouponService couponService = new CouponService(
                    db.getCouponUsageDao(),
                    () -> couponCfg,
                    () -> secCfg,
                    name -> {
                        SPPlayer p = playerService.findByName(name);
                        return p != null ? p.getLastIpHash() : null;
                    }
            );
            ZonedDateTime ts = ZonedDateTime.of(2026, 12, 25, 12, 0, 0, 0, ZoneId.of("Asia/Ho_Chi_Minh"));

            // WELCOME50: acc1 redeems -> acc2 on SAME IP blocked -> acc3 on DIFFERENT IP allowed
            assertTrue(couponService.redeemOnSuccess(UUID.randomUUID(), acc1, "Alt1", sharedIpHash, "WELCOME50", 50_000, 50, ts).applied());
            CouponService.ValidationResult altCoupon = couponService.validate(acc2SameIp, "Alt2", sharedIpHash, "WELCOME50", 50_000, ts);
            assertFalse(altCoupon.valid(), "Cracked alt on same IP must be blocked when maxUsesPerIp=1");
            assertTrue(couponService.validate(acc3DiffIp, "LegitUser", otherIpHash, "WELCOME50", 50_000, ts).valid());

            // Creator code MINHYT: Creator himself (by name) AND Creator's alt (by same IP) are BOTH blocked; legit fan allowed!
            assertFalse(couponService.validate(creatorProfile.getUuid(), "minhyt", otherIpHash, "MINHYT", 50_000, ts).valid(),
                    "Creator cannot use their own code by name");
            assertFalse(couponService.validate(acc2SameIp, "SecretAlt", sharedIpHash, "MINHYT", 50_000, ts).valid(),
                    "Creator's cracked alt on same IP cannot farm self-referral commission");
            assertTrue(couponService.validate(acc3DiffIp, "RealFan", otherIpHash, "MINHYT", 50_000, ts).valid(),
                    "Real fan on different IP must be allowed to support Creator");

            // 3. PlayerDataService IP count for First-Charge Anti-Alt
            PlayerDataService pds = new PlayerDataService(db.getPlayerDataDao());
            SPPlayer p1 = new SPPlayer();
            p1.setUuid(acc1);
            p1.setName("Alt1");
            db.getPlayerDao().create(p1);
            pds.upsertKeyValue(p1, "first_charge_ip", sharedIpHash);
            assertEquals(1L, pds.countByKeyAndValue("first_charge_ip", sharedIpHash));
            assertEquals(0L, pds.countByKeyAndValue("first_charge_ip", otherIpHash));
        } finally {
            db.close();
        }
    }

    @Test
    void caseSafePlayerLookupAndFullUuidMigrationAcrossAllTables(@TempDir Path tempDir) throws Exception {
        Database db = openH2Database(tempDir);
        try {
            PlayerService playerService = new PlayerService(db.getPlayerDao());
            PaymentLogService logService = new PaymentLogService(db);
            PlayerDataService dataService = new PlayerDataService(db.getPlayerDataDao());
            PendingRewardService pendingService = new PendingRewardService(db.getPendingRewardDao(), SecurityConfig::new);
            UuidMigrationService migrationService = new UuidMigrationService(db);

            UUID oldOfflineUuid = UUID.randomUUID();
            UUID newPremiumUuid = UUID.randomUUID();

            SPPlayer pLower = new SPPlayer();
            pLower.setUuid(oldOfflineUuid);
            pLower.setName("steve");
            pLower.setLastIpHash("hash-old");
            db.getPlayerDao().create(pLower);

            SPPlayer pUpper = new SPPlayer();
            pUpper.setUuid(newPremiumUuid);
            pUpper.setName("Steve");
            pUpper.setLastIpHash(null);
            db.getPlayerDao().create(pUpper);

            // Case-safe lookup verification
            PlayerService.PlayerLookupResult exactLower = playerService.findByNameOrUuid("steve");
            assertFalse(exactLower.ambiguous());
            assertEquals(oldOfflineUuid, exactLower.player().getUuid());

            PlayerService.PlayerLookupResult exactUpper = playerService.findByNameOrUuid("Steve");
            assertFalse(exactUpper.ambiguous());
            assertEquals(newPremiumUuid, exactUpper.player().getUuid());

            PlayerService.PlayerLookupResult ambiguousUpper = playerService.findByNameOrUuid("STEVE");
            assertTrue(ambiguousUpper.ambiguous(), "Ambiguous casing when both 'steve' and 'Steve' exist must NOT guess");
            assertEquals(2, ambiguousUpper.candidates().size());

            PlayerService.PlayerLookupResult directUuid = playerService.findByNameOrUuid(oldOfflineUuid.toString());
            assertFalse(directUuid.ambiguous());
            assertEquals(oldOfflineUuid, directUuid.player().getUuid());

            // Populate ALL player-linked tables on oldOfflineUuid + partial overlap on newPremiumUuid
            long now = System.currentTimeMillis();
            BankingPayment bp1 = new BankingPayment();
            bp1.setPaymentID(UUID.randomUUID());
            bp1.setPlayer(pLower);
            bp1.setAmount(100_000);
            bp1.setTimestamp(now - 10_000);
            bp1.setRefID("PAYOS-1");
            bp1.setApiProvider(org.simpmc.simppay.handler.data.BankAPI.PAYOS);
            db.getBankDao().create(bp1);

            BankingPayment bp2 = new BankingPayment();
            bp2.setPaymentID(UUID.randomUUID());
            bp2.setPlayer(pUpper);
            bp2.setAmount(50_000);
            bp2.setTimestamp(now - 5_000);
            bp2.setRefID("PAYOS-2");
            bp2.setApiProvider(org.simpmc.simppay.handler.data.BankAPI.PAYOS);
            db.getBankDao().create(bp2);

            CardPayment cp1 = new CardPayment();
            cp1.setPaymentID(UUID.randomUUID());
            cp1.setPlayer(pLower);
            cp1.setSerial("111");
            cp1.setPin("222");
            cp1.setPriceValue(20_000);
            cp1.setTrueAmount(20_000);
            cp1.setAmount(20_000);
            cp1.setCardType(CardType.VIETTEL);
            cp1.setTimestamp(now - 8_000);
            cp1.setRefID("CARD-1");
            cp1.setApiProvider(org.simpmc.simppay.handler.data.CardAPI.THESIEUTOC);
            db.getCardDao().create(cp1);

            PlayerStreakPayment oldStreak = new PlayerStreakPayment();
            oldStreak.setPlayerUUID(oldOfflineUuid);
            oldStreak.setCurrentStreak(5);
            oldStreak.setClaimedToday(true);
            oldStreak.setLastRechargeDate(new Date(now - 2_000));
            db.getStreakDao().create(oldStreak);

            PlayerStreakPayment newStreak = new PlayerStreakPayment();
            newStreak.setPlayerUUID(newPremiumUuid);
            newStreak.setCurrentStreak(2);
            newStreak.setClaimedToday(false);
            newStreak.setLastRechargeDate(new Date(now - 90_000));
            db.getStreakDao().create(newStreak);

            dataService.upsertKeyValue(pLower, "first_charge", "true");
            dataService.upsertKeyValue(pLower, "legacy_key", "legacy_val");
            dataService.upsertKeyValue(pUpper, "first_charge", "false");

            db.getCouponUsageDao().create(new CouponUsage(UUID.randomUUID(), "WELCOME10", "MinhYT", oldOfflineUuid, "steve", 100_000, 10, 5_000, now, "hash-old"));
            db.getBundlePurchaseDao().create(new BundlePurchase(UUID.randomUUID(), "tan-thu", oldOfflineUuid, "steve", 20_000, now, "hash-old"));
            pendingService.enqueueCommands(UUID.randomUUID(), oldOfflineUuid, "steve", "BUNDLE", List.of("give {player} diamond 5"));
            db.getSessionLockDao().create(new DistributedSessionLock(oldOfflineUuid, UUID.randomUUID(), "survival", now + 60_000));

            // Execute full UUID migration oldOfflineUuid -> newPremiumUuid ("Steve")
            UuidMigrationService.MigrationReport report = migrationService.migrate(oldOfflineUuid, newPremiumUuid, "Steve");
            assertTrue(report.success(), "Migration should succeed: " + report.errorMessage());
            assertEquals(1, report.bankingPaymentsMoved());
            assertEquals(1, report.cardPaymentsMoved());
            assertTrue(report.streakMerged());
            assertEquals(1, report.playerDataMoved());
            assertEquals(1, report.couponUsagesMoved());
            assertEquals(1, report.bundlePurchasesMoved());
            assertEquals(1, report.pendingRewardsMoved());
            assertTrue(report.oldProfileRemoved());

            // Verify merged totals & clean state
            assertNull(playerService.findByUuid(oldOfflineUuid), "Emptied old SPPlayer profile should be removed");
            SPPlayer migratedProfile = playerService.findByUuid(newPremiumUuid);
            assertNotNull(migratedProfile);
            assertEquals("Steve", migratedProfile.getName());
            assertEquals("hash-old", migratedProfile.getLastIpHash(), "Missing lastIpHash on target should inherit old hash");

            assertEquals(170_000L, logService.getPlayerTotalAmount(migratedProfile),
                    "100k bank + 50k existing bank + 20k card = 170k total");

            PlayerStreakPayment mergedStreak = db.getStreakDao().queryForId(newPremiumUuid);
            assertNotNull(mergedStreak);
            assertEquals(5, mergedStreak.getCurrentStreak(), "Should keep max currentStreak (5 vs 2)");
            assertTrue(mergedStreak.isClaimedToday(), "claimedToday true must be preserved on merge");
            assertEquals(oldStreak.getLastRechargeDate(), mergedStreak.getLastRechargeDate(), "Should keep latest recharge date");
            assertNull(db.getStreakDao().queryForId(oldOfflineUuid));

            assertEquals("true", dataService.getValue(migratedProfile, "first_charge"), "first_charge true must win merge");
            assertEquals("legacy_val", dataService.getValue(migratedProfile, "legacy_key"));
            assertEquals(1L, pendingService.getPendingCount(newPremiumUuid));
            assertEquals(0L, pendingService.getPendingCount(oldOfflineUuid));
            assertNull(db.getSessionLockDao().queryForId(oldOfflineUuid));

            // Now lookup for "STEVE" is NO LONGER ambiguous!
            PlayerService.PlayerLookupResult postLookup = playerService.findByNameOrUuid("STEVE");
            assertFalse(postLookup.ambiguous());
            assertEquals(newPremiumUuid, postLookup.player().getUuid());
        } finally {
            db.close();
        }
    }

    @Test
    void legacyV150SchemaUpgradesSeamlesslyViaEnsureColumnWithoutDataLoss(@TempDir Path tempDir) throws Exception {
        // Simulate an existing v1.5.0 H2 database WITHOUT players.last_ip_hash, bundle_purchases.ip_hash, coupon_usages.ip_hash
        String jdbcUrl = "jdbc:h2:file:" + tempDir.toAbsolutePath() + "/simppay.db;DB_CLOSE_ON_EXIT=TRUE";
        UUID legacyPlayerId = UUID.randomUUID();
        UUID legacyPaymentId = UUID.randomUUID();
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE players (uuid VARCHAR(48) PRIMARY KEY, name VARCHAR(255) NOT NULL)");
            st.execute("CREATE TABLE bundle_purchases (payment_id VARCHAR(48) PRIMARY KEY, bundle_id VARCHAR(64) NOT NULL, player_uuid VARCHAR(48) NOT NULL, player_name VARCHAR(64), price_vnd DOUBLE NOT NULL, timestamp BIGINT NOT NULL)");
            st.execute("CREATE TABLE coupon_usages (payment_id VARCHAR(48) PRIMARY KEY, code VARCHAR(64) NOT NULL, creator_name VARCHAR(64), player_uuid VARCHAR(48) NOT NULL, player_name VARCHAR(64), amount_vnd DOUBLE NOT NULL, bonus_coins BIGINT NOT NULL, commission_vnd DOUBLE NOT NULL, timestamp BIGINT NOT NULL)");
            st.execute("INSERT INTO players (uuid, name) VALUES ('" + legacyPlayerId + "', 'LegacyHero')");
            st.execute("INSERT INTO bundle_purchases (payment_id, bundle_id, player_uuid, player_name, price_vnd, timestamp) VALUES ('"
                    + legacyPaymentId + "', 'tan-thu', '"
                    + legacyPlayerId + "', 'LegacyHero', 20000, 1700000000000)");
        }

        // Boot v1.6.0 Database over the v1.5.0 DB file -> ensureColumn must auto-add missing columns with zero error!
        Database db = openH2Database(tempDir);
        try {
            SPPlayer loaded = db.getPlayerDao().queryForId(legacyPlayerId);
            assertNotNull(loaded, "Legacy player row must survive v1.6.0 schema upgrade");
            assertEquals("LegacyHero", loaded.getName());
            assertNull(loaded.getLastIpHash());

            loaded.setLastIpHash("upgraded-hash-123");
            db.getPlayerDao().update(loaded);
            assertEquals("upgraded-hash-123", db.getPlayerDao().queryForId(legacyPlayerId).getLastIpHash());

            BundlePurchase legacyBundle = db.getBundlePurchaseDao().queryForId(legacyPaymentId);
            assertNotNull(legacyBundle, "Legacy bundle purchase must survive v1.6.0 schema upgrade");
            assertEquals("tan-thu", legacyBundle.getBundleId());
            assertNull(legacyBundle.getIpHash());

            // Verify new columns accept writes cleanly
            UUID newCouponPayId = UUID.randomUUID();
            db.getCouponUsageDao().create(new CouponUsage(newCouponPayId, "WELCOME10", null, legacyPlayerId, "LegacyHero", 50_000, 5, 0.0, System.currentTimeMillis(), "upgraded-hash-123"));
            assertEquals("upgraded-hash-123", db.getCouponUsageDao().queryForId(newCouponPayId).getIpHash());
        } finally {
            db.close();
        }
    }
}
