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
import org.simpmc.simppay.config.types.card.ThesieutocConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.card.CardPrice;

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
                ThesieutocConfig.class,
                BankingConfig.class,
                CardConfig.class,
                CoinsConfig.class,
                DatabaseConfig.class,
                MainConfig.class,
                MessageConfig.class,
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

        // Verify deserialized MessageConfig soundEffect & CoinsConfig values explicitly
        MessageConfig msg = roundtrip(MessageConfig.class, tempDir.resolve("MessageConfig.yml"), props);
        assertNotNull(msg.soundEffect.get(PaymentStatus.SUCCESS));
        assertNotNull(msg.soundEffect.get(PaymentStatus.SUCCESS).toSound());

        CoinsConfig coins = roundtrip(CoinsConfig.class, tempDir.resolve("CoinsConfig.yml"), props);
        assertEquals(100L, coins.calculateCardCoins(CardPrice._100K));
        assertEquals(150L, coins.calculateBankCoins(100_000));
    }

    private static <T> T roundtrip(Class<T> clazz, Path path, YamlConfigurationProperties props) {
        YamlConfigurationStore<T> store = new YamlConfigurationStore<>(clazz, props);
        store.update(path);
        return store.load(path);
    }
}
