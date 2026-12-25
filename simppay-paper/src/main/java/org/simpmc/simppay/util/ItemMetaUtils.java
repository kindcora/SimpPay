package org.simpmc.simppay.util;

import java.util.List;
import java.util.stream.Collectors;

public class ItemMetaUtils {
    private static final String COLOR_CODES = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx";

    public static List<String> colorizeLore(List<String> lore) {
        if (lore == null) {
            return List.of();
        }
        return lore.stream().map(ItemMetaUtils::translateAmpersandColors).collect(Collectors.toList());
    }

    public static String translateAmpersandColors(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length - 1; i++) {
            if (chars[i] == '&' && COLOR_CODES.indexOf(chars[i + 1]) > -1) {
                chars[i] = '§';
                chars[i + 1] = Character.toLowerCase(chars[i + 1]);
            }
        }
        return new String(chars);
    }
}
