package org.simpmc.simppay.util;

import org.bukkit.entity.Player;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.SecurityConfig;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/**
 * Privacy-preserving IP normalization and salted SHA-256 hashing helper for cracked-server Anti-Alt protection.
 * Never persists raw client IP addresses in the database.
 */
public final class IpSecurityUtil {
    private static final String DEFAULT_SALT = "simppay-change-this-secret-salt";

    private IpSecurityUtil() {
    }

    public static String extractRawIp(Player player) {
        if (player == null) {
            return null;
        }
        try {
            InetSocketAddress socketAddress = player.getAddress();
            if (socketAddress == null) {
                return null;
            }
            InetAddress address = socketAddress.getAddress();
            if (address != null) {
                return normalizeIp(address.getHostAddress());
            }
            return normalizeIp(socketAddress.getHostString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String normalizeIp(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) {
            return null;
        }
        String s = rawIp.trim();
        if (s.startsWith("/")) {
            s = s.substring(1);
        }
        int zoneIdx = s.indexOf('%');
        if (zoneIdx > 0) {
            s = s.substring(0, zoneIdx);
        }
        // Handle IPv4-mapped IPv6 addresses like ::ffff:1.2.3.4
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("::ffff:")) {
            lower = lower.substring("::ffff:".length());
        }
        return lower.isBlank() ? null : lower;
    }

    public static boolean isExempt(String rawIp, SecurityConfig config) {
        String normalized = normalizeIp(rawIp);
        if (normalized == null || config == null || config.exemptIps == null || config.exemptIps.isEmpty()) {
            return false;
        }
        return isExempt(normalized, config.exemptIps);
    }

    public static boolean isExempt(String rawIp, List<String> exemptList) {
        String normalized = normalizeIp(rawIp);
        if (normalized == null || exemptList == null || exemptList.isEmpty()) {
            return false;
        }
        for (String entry : exemptList) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String clean = entry.trim().toLowerCase(Locale.ROOT);
            if (clean.endsWith(".") || clean.endsWith(":")) {
                if (normalized.startsWith(clean)) {
                    return true;
                }
            } else if (normalized.equals(clean)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the salted SHA-256 hex digest (64 chars) of the player's IP,
     * or {@code null} if IP is unavailable or exempt from IP-based limits.
     */
    public static String resolveTrackedIpHash(Player player) {
        SecurityConfig cfg = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(SecurityConfig.class)
                : null;
        return resolveTrackedIpHash(extractRawIp(player), cfg);
    }

    public static String resolveTrackedIpHash(String rawIp, SecurityConfig cfg) {
        String normalized = normalizeIp(rawIp);
        if (normalized == null) {
            return null;
        }
        if (isExempt(normalized, cfg)) {
            return null;
        }
        String salt = (cfg != null && cfg.ipHashSalt != null && !cfg.ipHashSalt.isBlank())
                ? cfg.ipHashSalt.trim()
                : DEFAULT_SALT;
        return hashIp(normalized, salt);
    }

    public static String hashIp(String rawIp, String salt) {
        String normalized = normalizeIp(rawIp);
        if (normalized == null) {
            return null;
        }
        String effectiveSalt = (salt != null && !salt.isBlank()) ? salt.trim() : DEFAULT_SALT;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((effectiveSalt + ":" + normalized).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >>> 4) & 0x0F, 16));
                sb.append(Character.forDigit(b & 0x0F, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
