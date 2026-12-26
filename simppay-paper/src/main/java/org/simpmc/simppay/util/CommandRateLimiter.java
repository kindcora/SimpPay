package org.simpmc.simppay.util;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight, bounded per-player command rate limiter protecting payment gateway API quotas
 * (PayOS / SePay HTTP 429) and database lookups from macro/spam abuse on public & cracked servers.
 */
public final class CommandRateLimiter {
    private static final int MAX_ENTRIES = 10_000;
    private static final long STALE_EVICT_MILLIS = 120_000L;
    private static final ConcurrentHashMap<String, Long> LAST_ALLOWED = new ConcurrentHashMap<>();

    private CommandRateLimiter() {
    }

    /**
     * Attempts to consume a rate-limit slot for {@code (playerUuid, action)}.
     *
     * @return {@code 0L} if allowed now, or the remaining cooldown in milliseconds (&gt; 0) if throttled.
     */
    public static long tryAcquire(UUID playerUuid, String action, long cooldownMillis) {
        return tryAcquire(playerUuid, action, cooldownMillis, System.currentTimeMillis());
    }

    public static long tryAcquire(UUID playerUuid, String action, long cooldownMillis, long nowMillis) {
        if (playerUuid == null || action == null || action.isBlank() || cooldownMillis <= 0L) {
            return 0L;
        }
        if (LAST_ALLOWED.size() > MAX_ENTRIES) {
            long cutoff = nowMillis - STALE_EVICT_MILLIS;
            LAST_ALLOWED.entrySet().removeIf(e -> e.getValue() < cutoff);
        }
        String key = action + ":" + playerUuid;
        long[] remainingOut = new long[]{0L};
        LAST_ALLOWED.compute(key, (k, lastTime) -> {
            if (lastTime != null) {
                long elapsed = nowMillis - lastTime;
                if (elapsed >= 0L && elapsed < cooldownMillis) {
                    remainingOut[0] = cooldownMillis - elapsed;
                    return lastTime;
                }
            }
            return nowMillis;
        });
        return remainingOut[0];
    }

    public static void clearForPlayer(UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        String suffix = ":" + playerUuid;
        LAST_ALLOWED.keySet().removeIf(k -> k.endsWith(suffix));
    }

    public static void resetAll() {
        LAST_ALLOWED.clear();
    }
}
