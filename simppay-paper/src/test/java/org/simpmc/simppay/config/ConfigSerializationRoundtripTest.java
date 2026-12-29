package org.simpmc.simppay.config;

import de.exlll.configlib.ConfigLib;
import de.exlll.configlib.NameFormatters;
import de.exlll.configlib.YamlConfigurationProperties;
import de.exlll.configlib.YamlConfigurationStore;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.config.serializers.KeySerializer;
import org.simpmc.simppay.config.serializers.SoundComponentSerializer;
import org.simpmc.simppay.config.types.*;
import org.simpmc.simppay.config.types.banking.PayosConfig;
import org.simpmc.simppay.config.types.banking.SepayConfig;
import org.simpmc.simppay.config.types.card.ThesieutocConfig;
import org.simpmc.simppay.config.types.menu.BankMenuConfig;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.handler.data.BankAPI;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConfigSerializationRoundtripTest {

    @Test
    void allCoreYamlConfigsSerializeAndReloadCleanly(@TempDir Path tempDir) {
        YamlConfigurationProperties props = ConfigLib.BUKKIT_DEFAULT_PROPERTIES.toBuilder()
                .addSerializer(Key.class, new KeySerializer())
                .addSerializer(Sound.class, new SoundComponentSerializer())
                .setNameFormatter(NameFormatters.LOWER_KEBAB_CASE)
                .build();

        List<Class<?>> coreConfigs = List.of(
                PayosConfig.class,
                SepayConfig.class,
                ThesieutocConfig.class,
                BankMenuConfig.class,
                BankingConfig.class,
                BundlesConfig.class,
                CardConfig.class,
                CelebrationConfig.class,
                CoinsConfig.class,
                CouponConfig.class,
                DatabaseConfig.class,
                DiscordConfig.class,
                HappyHourConfig.class,
                MainConfig.class,
                MessageConfig.class,
                MonthlyPassConfig.class,
                NetworkSyncConfig.class,
                SecurityConfig.class,
                StreakConfig.class,
                VipTierConfig.class,
                MocNapConfig.class,
                MocNapServerConfig.class,
                NaplandauConfig.class
        );

        for (Class<?> clazz : coreConfigs) {
            Path yamlPath = tempDir.resolve(clazz.getSimpleName() + ".yml");
            Object loaded = roundtrip(clazz, yamlPath, props);
            assertNotNull(loaded, "Failed to roundtrip config " + clazz.getSimpleName());
            assertTrue(Files.exists(yamlPath), "Config file not written: " + yamlPath);
        }

        // Verify deserialized MessageConfig, CardConfig, BankingConfig, SepayConfig, DatabaseConfig, DiscordConfig, MainConfig, CoinsConfig
        MessageConfig msg = roundtrip(MessageConfig.class, tempDir.resolve("MessageConfig.yml"), props);
        assertNotNull(msg.soundEffect.get(PaymentStatus.SUCCESS));
        assertNotNull(msg.soundEffect.get(PaymentStatus.SUCCESS).toSound());
        assertNotNull(msg.cardDisabled);
        assertNotNull(msg.bankTransferInfo);
        assertNotNull(msg.bankUsageInfo);

        CardConfig card = roundtrip(CardConfig.class, tempDir.resolve("CardConfig.yml"), props);
        assertFalse(card.enabled, "Card recharge should default to disabled (Option C banking-first)");

        BankingConfig bank = roundtrip(BankingConfig.class, tempDir.resolve("BankingConfig.yml"), props);
        assertEquals(BankAPI.PAYOS, bank.bankApi);
        assertFalse(bank.suggestedAmounts.isEmpty());

        SepayConfig sepay = roundtrip(SepayConfig.class, tempDir.resolve("SepayConfig.yml"), props);
        assertEquals("https://userapi.sepay.vn/v2", sepay.apiBaseUrl);
        assertEquals("SP", sepay.descriptionPrefix);

        DatabaseConfig db = roundtrip(DatabaseConfig.class, tempDir.resolve("DatabaseConfig.yml"), props);
        assertTrue(db.getMysqlParams().contains("allowPublicKeyRetrieval=true"));

        DiscordConfig discord = roundtrip(DiscordConfig.class, tempDir.resolve("DiscordConfig.yml"), props);
        assertFalse(discord.enabled);
        assertTrue(discord.notifySuccess);
        assertTrue(discord.notifyAuditAlerts);

        MainConfig main = roundtrip(MainConfig.class, tempDir.resolve("MainConfig.yml"), props);
        assertFalse(main.debug, "MainConfig.debug should default to false in production");
        assertEquals(GuiType.AUTO, main.guiType);

        BankMenuConfig bankMenu = roundtrip(BankMenuConfig.class, tempDir.resolve("BankMenuConfig.yml"), props);
        assertNotNull(bankMenu.infoItem);
        assertNotNull(bankMenu.amountItem);
        assertNotNull(bankMenu.customAmountItem);
        assertNotNull(bankMenu.bundleItem);
        assertNotNull(bankMenu.couponItem);
        assertNotNull(bankMenu.claimItem);
        assertTrue(bankMenu.layout.stream().anyMatch(row -> row.indexOf('I') >= 0), "BankMenuConfig layout should include 'I' live info slot");
        assertTrue(bankMenu.layout.stream().anyMatch(row -> row.indexOf('G') >= 0), "BankMenuConfig layout should include 'G' claim slot");

        StreakConfig streak = roundtrip(StreakConfig.class, tempDir.resolve("StreakConfig.yml"), props);
        assertTrue(streak.enabled);
        assertFalse(streak.rewards.isEmpty());

        HappyHourConfig hh = roundtrip(HappyHourConfig.class, tempDir.resolve("HappyHourConfig.yml"), props);
        assertFalse(hh.enabled);
        assertFalse(hh.schedules.isEmpty());

        CouponConfig coupon = roundtrip(CouponConfig.class, tempDir.resolve("CouponConfig.yml"), props);
        assertTrue(coupon.enabled);
        assertNotNull(coupon.findCode("welcome10"));

        BundlesConfig bundles = roundtrip(BundlesConfig.class, tempDir.resolve("BundlesConfig.yml"), props);
        assertTrue(bundles.enabled);
        assertNotNull(bundles.findBundle("tan-thu"));

        VipTierConfig vip = roundtrip(VipTierConfig.class, tempDir.resolve("VipTierConfig.yml"), props);
        assertTrue(vip.enabled);
        assertEquals(4, vip.getSortedValidTiers().size());

        MonthlyPassConfig pass = roundtrip(MonthlyPassConfig.class, tempDir.resolve("MonthlyPassConfig.yml"), props);
        assertTrue(pass.enabled);
        assertEquals(50_000L, pass.priceVnd);
        assertEquals(30, pass.durationDays);

        CelebrationConfig celeb = roundtrip(CelebrationConfig.class, tempDir.resolve("CelebrationConfig.yml"), props);
        assertTrue(celeb.enabled);
        assertTrue(celeb.communityGoalEnabled);
        assertEquals(2_000_000L, celeb.communityGoalTargetVnd);

        NetworkSyncConfig netSync = roundtrip(NetworkSyncConfig.class, tempDir.resolve("NetworkSyncConfig.yml"), props);
        assertFalse(netSync.enabled);
        assertEquals("MYSQL", netSync.mode);

        SecurityConfig security = roundtrip(SecurityConfig.class, tempDir.resolve("SecurityConfig.yml"), props);
        assertTrue(security.requireAuthPluginLogin);
        assertTrue(security.queueCommandsWhenOfflineOrUnauthenticated);
        assertTrue(security.consoleOnlySensitiveAdmin);
        assertTrue(security.blockCreatorSelfReferralSameIp);
        assertEquals(0, security.maxFirstChargePerIp);

        CoinsConfig coins = roundtrip(CoinsConfig.class, tempDir.resolve("CoinsConfig.yml"), props);
        assertEquals(100L, coins.calculateCardCoins(CardPrice._100K));
        assertEquals(150L, coins.calculateBankCoins(100_000));
        assertNotNull(coins.bankGlobalCommands);
        assertNotNull(coins.bankAmountCommands);
    }

    private static <T> T roundtrip(Class<T> clazz, Path path, YamlConfigurationProperties props) {
        YamlConfigurationStore<T> store = new YamlConfigurationStore<>(clazz, props);
        store.update(path);
        return store.load(path);
    }
}
