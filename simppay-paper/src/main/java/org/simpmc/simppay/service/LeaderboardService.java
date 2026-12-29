package org.simpmc.simppay.service;

import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.dao.GenericRawResults;
import com.j256.ormlite.stmt.QueryBuilder;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.BankingPayment;
import org.simpmc.simppay.database.entities.CardPayment;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.util.CalendarUtil;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight SQL-aggregated recharge leaderboard service with 30-second TTL caching.
 * <p>
 * Uses pure SQL {@code GROUP BY player_uuid} queries on {@code banking_payments} & {@code card_payments}
 * (zero {@code queryForAll()} full-table scans) and serves PlaceholderAPI completely non-blocking from cache.
 */
public class LeaderboardService {
    private static final long CACHE_TTL_MILLIS = 30_000L;
    private static final int MAX_CACHED_RANKS = 100;

    public enum Period {
        ALL("Tất cả", "all"),
        MONTHLY("Tháng này", "month"),
        WEEKLY("Tuần này", "week"),
        DAILY("Hôm nay", "day");

        private final String displayName;
        private final String key;

        Period(String displayName, String key) {
            this.displayName = displayName;
            this.key = key;
        }

        public String getDisplayName() {
            return displayName;
        }

        public String getKey() {
            return key;
        }

        public Period next() {
            Period[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        public static Period parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return MONTHLY;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "all", "tong", "total", "alltime" -> ALL;
                case "month", "monthly", "thang" -> MONTHLY;
                case "week", "weekly", "tuan" -> WEEKLY;
                case "day", "daily", "today", "ngay", "homnay" -> DAILY;
                default -> MONTHLY;
            };
        }
    }

    public record LeaderboardEntry(
            int rank,
            UUID playerUuid,
            String playerName,
            long totalVnd
    ) {
    }

    public record PlayerRankInfo(
            int rank,
            long totalVnd,
            LeaderboardEntry targetAbove,
            long gapToAboveVnd
    ) {
        public boolean isRanked() {
            return rank > 0;
        }
    }

    public record LeaderboardSnapshot(
            Period period,
            long fetchedAtMillis,
            List<LeaderboardEntry> entries
    ) {
        public static LeaderboardSnapshot empty(Period period) {
            return new LeaderboardSnapshot(period, 0L, List.of());
        }

        public LeaderboardEntry getAtRank(int rank) {
            if (rank < 1 || rank > entries.size()) {
                return null;
            }
            return entries.get(rank - 1);
        }

        public PlayerRankInfo findPlayerRank(UUID playerUuid, long fallbackSpentVnd) {
            if (playerUuid == null) {
                return new PlayerRankInfo(0, Math.max(0L, fallbackSpentVnd), entries.isEmpty() ? null : entries.get(entries.size() - 1), 0L);
            }
            for (int i = 0; i < entries.size(); i++) {
                LeaderboardEntry e = entries.get(i);
                if (playerUuid.equals(e.playerUuid())) {
                    LeaderboardEntry above = i > 0 ? entries.get(i - 1) : null;
                    long gap = above != null ? Math.max(1_000L, (above.totalVnd() - e.totalVnd()) + 1_000L) : 0L;
                    // Exact difference (rounded cleanly to 1,000 VND minimum if tied so the player actually overtakes)
                    if (above != null && above.totalVnd() > e.totalVnd()) {
                        gap = above.totalVnd() - e.totalVnd();
                    }
                    return new PlayerRankInfo(e.rank(), e.totalVnd(), above, gap);
                }
            }
            // Player is outside cached top list: compare against the last displayed top-10 slot
            long safeSpent = Math.max(0L, fallbackSpentVnd);
            if (!entries.isEmpty()) {
                int targetIdx = Math.min(9, entries.size() - 1);
                LeaderboardEntry target = entries.get(targetIdx);
                long gap = Math.max(1_000L, target.totalVnd() - safeSpent);
                return new PlayerRankInfo(0, safeSpent, target, gap);
            }
            return new PlayerRankInfo(0, safeSpent, null, 0L);
        }
    }

    private final Dao<BankingPayment, UUID> bankDao;
    private final Dao<CardPayment, UUID> cardDao;
    private final Dao<SPPlayer, UUID> playerDao;
    private final ConcurrentHashMap<Period, LeaderboardSnapshot> cache = new ConcurrentHashMap<>();
    private final Set<Period> refreshing = ConcurrentHashMap.newKeySet();

    public LeaderboardService(Database database) {
        this(database.getBankDao(), database.getCardDao(), database.getPlayerDao());
    }

    public LeaderboardService(
            Dao<BankingPayment, UUID> bankDao,
            Dao<CardPayment, UUID> cardDao,
            Dao<SPPlayer, UUID> playerDao
    ) {
        this.bankDao = bankDao;
        this.cardDao = cardDao;
        this.playerDao = playerDao;
    }

    public void invalidateAll() {
        cache.clear();
    }

    /**
     * Non-blocking lookup for PlaceholderAPI and fast UI previews. Triggers an async background refresh
     * when the period cache is absent or expired without ever blocking the main thread.
     */
    public LeaderboardSnapshot getCachedSnapshot(Period period) {
        Period p = period != null ? period : Period.MONTHLY;
        long now = System.currentTimeMillis();
        LeaderboardSnapshot snap = cache.get(p);
        if (snap == null || (now - snap.fetchedAtMillis()) > CACHE_TTL_MILLIS) {
            triggerAsyncRefresh(p);
        }
        return snap != null ? snap : LeaderboardSnapshot.empty(p);
    }

    /**
     * Blocking DB query (call from async thread only) that returns a fresh or cached snapshot.
     */
    public LeaderboardSnapshot getSnapshot(Period period) {
        return getSnapshot(period, System.currentTimeMillis());
    }

    public LeaderboardSnapshot getSnapshot(Period period, long nowMillis) {
        Period p = period != null ? period : Period.MONTHLY;
        LeaderboardSnapshot existing = cache.get(p);
        if (existing != null && (nowMillis - existing.fetchedAtMillis()) <= CACHE_TTL_MILLIS) {
            return existing;
        }
        LeaderboardSnapshot fresh = computeSnapshotFromDb(p, nowMillis);
        cache.put(p, fresh);
        return fresh;
    }

    private void triggerAsyncRefresh(Period period) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getFoliaLib() == null) {
            return;
        }
        if (!refreshing.add(period)) {
            return;
        }
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            try {
                LeaderboardSnapshot fresh = computeSnapshotFromDb(period, System.currentTimeMillis());
                cache.put(period, fresh);
            } finally {
                refreshing.remove(period);
            }
        });
    }

    private LeaderboardSnapshot computeSnapshotFromDb(Period period, long nowMillis) {
        long start = Long.MIN_VALUE;
        long end = Long.MAX_VALUE;
        boolean filterRange = true;
        switch (period) {
            case ALL -> filterRange = false;
            case DAILY -> {
                start = CalendarUtil.getFirstHourOfDay(nowMillis);
                end = CalendarUtil.getLastHourOfDay(nowMillis);
            }
            case WEEKLY -> {
                start = CalendarUtil.getFirstDayOfWeek(nowMillis);
                end = CalendarUtil.getLastDayOfWeek(nowMillis);
            }
            case MONTHLY -> {
                start = CalendarUtil.getFirstDayOfMonth(nowMillis);
                end = CalendarUtil.getLastDayOfMonth(nowMillis);
            }
        }

        Map<UUID, Double> totals = new HashMap<>();
        accumulateGroupedSums(bankDao, totals, filterRange, start, end);
        accumulateGroupedSums(cardDao, totals, filterRange, start, end);

        if (totals.isEmpty()) {
            return new LeaderboardSnapshot(period, nowMillis, List.of());
        }

        List<Map.Entry<UUID, Double>> sorted = totals.entrySet().stream()
                .filter(e -> e.getKey() != null && e.getValue() != null && e.getValue() > 0.0)
                .sorted(Comparator.<Map.Entry<UUID, Double>>comparingDouble(Map.Entry::getValue).reversed()
                        .thenComparing(e -> e.getKey().toString()))
                .limit(MAX_CACHED_RANKS)
                .toList();

        List<UUID> topUuids = sorted.stream().map(Map.Entry::getKey).toList();
        Map<UUID, String> names = resolvePlayerNames(topUuids);

        List<LeaderboardEntry> entries = new ArrayList<>(sorted.size());
        int rank = 1;
        for (Map.Entry<UUID, Double> e : sorted) {
            UUID uid = e.getKey();
            String name = names.getOrDefault(uid, uid.toString().substring(0, 8));
            entries.add(new LeaderboardEntry(rank++, uid, name, Math.round(e.getValue())));
        }
        return new LeaderboardSnapshot(period, nowMillis, Collections.unmodifiableList(entries));
    }

    private void accumulateGroupedSums(
            Dao<?, UUID> dao,
            Map<UUID, Double> target,
            boolean filterRange,
            long start,
            long end
    ) {
        if (dao == null) {
            return;
        }
        try {
            QueryBuilder<?, UUID> qb = dao.queryBuilder();
            qb.selectRaw("player_uuid", "COALESCE(SUM(amount), 0)");
            if (filterRange) {
                qb.where().between("timestamp", start, end);
            }
            qb.groupBy("player_uuid");
            try (GenericRawResults<String[]> results = qb.queryRaw()) {
                for (String[] row : results) {
                    if (row == null || row.length < 2 || row[0] == null || row[1] == null) {
                        continue;
                    }
                    try {
                        UUID uid = UUID.fromString(row[0].trim());
                        double sum = Double.parseDouble(row[1].trim());
                        if (Double.isFinite(sum) && sum > 0.0) {
                            target.merge(uid, sum, Double::sum);
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Map<UUID, String> resolvePlayerNames(List<UUID> uuids) {
        Map<UUID, String> names = new HashMap<>();
        if (playerDao == null || uuids == null || uuids.isEmpty()) {
            return names;
        }
        try {
            List<SPPlayer> found = playerDao.queryBuilder()
                    .where()
                    .in("uuid", uuids)
                    .query();
            for (SPPlayer p : found) {
                if (p != null && p.getUuid() != null && p.getName() != null && !p.getName().isBlank()) {
                    names.put(p.getUuid(), p.getName());
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return names;
    }
}
