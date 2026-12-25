package org.simpmc.simppay.config.serializers;

import de.exlll.configlib.Serializer;
import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import org.intellij.lang.annotations.Subst;

public class KeySerializer implements Serializer<Key, String> {
    @Override
    public String serialize(Key key) {
        return key == null ? "" : key.asString(); // minecraft:<resource> | Ex: minecraft:block.amethyst_block.resonate
    }

    @Override
    public Key deserialize(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        String trimmed = s.trim();
        try {
            if (!trimmed.contains(":")) {
                @Subst("block.amethyst_block.resonate") String value = trimmed;
                return Key.key(Key.MINECRAFT_NAMESPACE, value);
            }
            // split string by ':'
            @Subst("") String[] parts = trimmed.split(":", 2);
            if (parts[0].isEmpty() || parts[1].isEmpty()) {
                return null;
            }
            return Key.key(parts[0], parts[1]); // custom key
        } catch (InvalidKeyException e) {
            return null;
        }
    }
}
