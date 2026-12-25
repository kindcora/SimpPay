package org.simpmc.simppay.config.types;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.config.serializers.KeySerializer;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.card.CardPrice;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class CoinsConfigTest {

    @Test
    void bankCoinCalculationEliminatesFloatingPointTruncation() {
        CoinsConfig config = new CoinsConfig();
        config.promoRate = 0.0;
        config.promoEndTime = LocalDateTime.now().plusHours(1);

        // Classic IEEE-754 double trap: (long)(100 * 1.15) == 114 in double, must be 115!
        config.baseBankRate = 1.15;
        config.extraBankRate = 0.0;
        assertEquals(115L, config.calculateBankCoins(100_000));

        // Classic IEEE-754 double trap: (long)(100 * 0.29) == 28 in double, must be 29!
        config.baseBankRate = 0.29;
        config.extraBankRate = 0.0;
        assertEquals(29L, config.calculateBankCoins(100_000));

        // Combined fractional extra + promo: 5 * 1.0 + 5 * 0.5 + 5 * 0.5 = 10 exact
        config.baseBankRate = 1.0;
        config.extraBankRate = 0.5;
        config.promoRate = 0.5;
        assertEquals(10L, config.calculateBankCoins(5_000));
    }

    @Test
    void promoRateRespectsExpirationNullAndNonFiniteValues() {
        CoinsConfig config = new CoinsConfig();
        config.promoRate = 0.5;

        config.promoEndTime = LocalDateTime.now().minusMinutes(1);
        assertEquals(0.0, config.getPromoRate());

        config.promoEndTime = null;
        assertEquals(0.0, config.getPromoRate());

        config.promoEndTime = LocalDateTime.now().plusDays(1);
        assertEquals(0.5, config.getPromoRate());

        config.promoRate = -0.25;
        assertEquals(0.0, config.getPromoRate());

        config.promoRate = Double.NaN;
        assertEquals(0.0, config.getPromoRate());

        config.promoRate = Double.POSITIVE_INFINITY;
        assertEquals(0.0, config.getPromoRate());
    }

    @Test
    void cardAndBankCalculationsHandleEdgeAmountsAndRatesSafely() {
        CoinsConfig config = new CoinsConfig();
        config.promoRate = 0.5;
        config.promoEndTime = LocalDateTime.now().plusHours(1);

        // 100k card -> base 100 + 50% promo = 150
        assertEquals(150L, config.calculateCardCoins(CardPrice._100K));
        assertEquals(0L, config.calculateCardCoins(null));

        // Bank default: 1.0 + 0.5 extra + 0.5 promo = 2.0 per 1k -> 100k = 200
        assertEquals(200L, config.calculateBankCoins(100_000));

        // Edge / hostile inputs
        assertEquals(0L, config.calculateBankCoins(0));
        assertEquals(0L, config.calculateBankCoins(-50_000));
        assertEquals(0L, config.calculateBankCoins(Double.NaN));
        assertEquals(0L, config.calculateBankCoins(Double.POSITIVE_INFINITY));

        // Negative extraBankRate must clamp to 0 instead of reducing base coins
        config.extraBankRate = -10.0;
        config.promoRate = 0.0;
        assertEquals(100L, config.calculateBankCoins(100_000));

        // Zero or negative baseBankRate disables banking coins
        config.baseBankRate = 0.0;
        assertEquals(0L, config.calculateBankCoins(100_000));
    }

    @Test
    void keySerializerAndSoundConfigHandleMalformedInputsGracefully() {
        KeySerializer serializer = new KeySerializer();

        Key standard = serializer.deserialize("minecraft:entity.player.levelup");
        assertNotNull(standard);
        assertEquals("minecraft:entity.player.levelup", serializer.serialize(standard));

        // Missing namespace defaults to minecraft
        Key noNamespace = serializer.deserialize("block.amethyst_block.resonate");
        assertNotNull(noNamespace);
        assertEquals("minecraft:block.amethyst_block.resonate", noNamespace.asString());

        // Null / blank / malformed do not throw
        assertNull(serializer.deserialize(null));
        assertNull(serializer.deserialize("   "));
        assertNull(serializer.deserialize(":onlyvalue"));
        assertNull(serializer.deserialize("onlyns:"));
        assertNull(serializer.deserialize("INVALID UPPERCASE:KEY"));
        assertEquals("", serializer.serialize(null));

        // SoundConfig null key returns null rather than throwing NPE
        assertNull(new SoundConfig(null, 1.0f, 1.0f).toSound());
        Sound validSound = new SoundConfig(standard, 1.0f, 1.0f).toSound();
        assertNotNull(validSound);
        assertEquals(Sound.Source.MASTER, validSound.source());
    }

    @Test
    void bankingRewardCommandsResolveGlobalAndHighestMatchingTier() {
        CoinsConfig config = new CoinsConfig();
        config.baseBankRate = 1.0;
        config.extraBankRate = 0.5;
        config.promoRate = 0.25;
        config.promoEndTime = LocalDateTime.now().plusHours(1);
        assertEquals(1.75, config.getEffectiveBankRatePer1000());

        // Default config has no banking commands
        assertTrue(config.resolveBankCommands(100_000).isEmpty());

        config.bankGlobalCommands = java.util.List.of("say {player} donated {amount_formatted}đ (+{coins})", "   ");
        config.bankAmountCommands = new java.util.LinkedHashMap<>();
        config.bankAmountCommands.put(50_000L, java.util.List.of("crate give {player} silver 1"));
        config.bankAmountCommands.put(100_000L, java.util.List.of("crate give {player} gold 1", "eco give {player} 5000"));
        config.bankAmountCommands.put(500_000L, java.util.List.of("crate give {player} mythic 1"));

        // Below lowest tier: only global command
        assertEquals(
                java.util.List.of("say {player} donated {amount_formatted}đ (+{coins})"),
                config.resolveBankCommands(20_000)
        );
        // Exact 50k tier
        assertEquals(
                java.util.List.of("say {player} donated {amount_formatted}đ (+{coins})", "crate give {player} silver 1"),
                config.resolveBankCommands(50_000)
        );
        // 250k matches highest threshold <= 250k (100k tier)
        assertEquals(
                java.util.List.of(
                        "say {player} donated {amount_formatted}đ (+{coins})",
                        "crate give {player} gold 1",
                        "eco give {player} 5000"
                ),
                config.resolveBankCommands(250_000)
        );
        // Invalid amounts produce empty list
        assertTrue(config.resolveBankCommands(0).isEmpty());
        assertTrue(config.resolveBankCommands(-10_000).isEmpty());
        assertTrue(config.resolveBankCommands(Double.NaN).isEmpty());
    }
}
