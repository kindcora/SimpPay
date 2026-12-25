package org.simpmc.simppay.service.database;

import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.stmt.SelectArg;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.util.IpSecurityUtil;

import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class PlayerService {

    public record PlayerLookupResult(SPPlayer player, boolean ambiguous, List<SPPlayer> candidates) {
        public static PlayerLookupResult notFound() {
            return new PlayerLookupResult(null, false, Collections.emptyList());
        }

        public static PlayerLookupResult found(SPPlayer player, List<SPPlayer> allCandidates) {
            return new PlayerLookupResult(player, false, allCandidates != null ? allCandidates : List.of(player));
        }

        public static PlayerLookupResult ambiguous(List<SPPlayer> candidates) {
            return new PlayerLookupResult(null, true, candidates);
        }
    }

    private final Dao<SPPlayer, UUID> playerDao;

    /**
     * @param playerDao the ORMLite DAO for the SPPlayer entity
     */
    public PlayerService(Dao<SPPlayer, UUID> playerDao) {
        this.playerDao = playerDao;
    }

    /**
     * Finds a SPPlayer entity by UUID (stored as String in the database).
     *
     * @param uuid the player's UUID
     * @return the matching SPPlayer entity, or null if not found
     */
    public SPPlayer findByUuid(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        try {
            return playerDao.queryForId(uuid);
        } catch (SQLException e) {
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Finds a SPPlayer entity by UUID, creating one if it does not yet exist in the database.
     */
    public SPPlayer findOrCreateByUuid(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        SPPlayer existing = findByUuid(uuid);
        if (existing != null) {
            return existing;
        }
        Player online = null;
        try {
            if (Bukkit.getServer() != null) {
                online = Bukkit.getPlayer(uuid);
            }
        } catch (Throwable ignored) {
        }
        String name;
        String ipHash = null;
        if (online != null) {
            name = online.getName();
            ipHash = IpSecurityUtil.resolveTrackedIpHash(online);
        } else {
            String offlineName = null;
            try {
                if (Bukkit.getServer() != null) {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
                    offlineName = offline.getName();
                }
            } catch (Throwable ignored) {
            }
            name = offlineName != null ? offlineName : uuid.toString();
        }
        SPPlayer created = new SPPlayer();
        created.setUuid(uuid);
        created.setName(name);
        created.setLastIpHash(ipHash);
        try {
            playerDao.createOrUpdate(created);
            return created;
        } catch (SQLException e) {
            e.printStackTrace();
            return findByUuid(uuid);
        }
    }

    /**
     * Finds all SPPlayer rows matching {@code name} case-insensitively (works identically on H2 and MySQL).
     */
    public List<SPPlayer> findAllByNameIgnoreCase(String name) {
        if (name == null || name.isBlank()) {
            return Collections.emptyList();
        }
        String trimmed = name.trim();
        try {
            return playerDao.queryBuilder()
                    .where()
                    .raw("LOWER(name) = ?", new SelectArg(com.j256.ormlite.field.SqlType.STRING, trimmed.toLowerCase(Locale.ROOT)))
                    .query();
        } catch (SQLException e) {
            e.printStackTrace();
            return Collections.emptyList();
        }
    }

    /**
     * Cracked-server safe lookup accepting either a UUID string or a player name.
     * Prefers an exact-case match when multiple case-variant offline accounts exist (e.g. {@code Minh} vs {@code minh}),
     * and reports {@code ambiguous = true} with all candidate UUIDs if the input cannot uniquely select one account.
     */
    public PlayerLookupResult findByNameOrUuid(String input) {
        if (input == null || input.isBlank()) {
            return PlayerLookupResult.notFound();
        }
        String trimmed = input.trim();
        // 1. Direct UUID lookup
        try {
            UUID parsedUuid = UUID.fromString(trimmed);
            SPPlayer byUuid = findByUuid(parsedUuid);
            return byUuid != null ? PlayerLookupResult.found(byUuid, List.of(byUuid)) : PlayerLookupResult.notFound();
        } catch (IllegalArgumentException ignored) {
        }

        // 2. Case-insensitive query across H2 & MySQL, prioritizing exact-case match
        List<SPPlayer> matches = findAllByNameIgnoreCase(trimmed);
        if (matches.isEmpty()) {
            return PlayerLookupResult.notFound();
        }
        if (matches.size() == 1) {
            return PlayerLookupResult.found(matches.get(0), matches);
        }

        List<SPPlayer> exactMatches = matches.stream()
                .filter(p -> trimmed.equals(p.getName()))
                .toList();
        if (exactMatches.size() == 1) {
            return PlayerLookupResult.found(exactMatches.get(0), matches);
        }
        return PlayerLookupResult.ambiguous(matches);
    }

    /**
     * Finds a SPPlayer entity by name (exact-case preferred, case-insensitive fallback across H2 & MySQL).
     *
     * @param name the name of the player to find
     * @return the matching SPPlayer entity, or null if not found
     */
    public SPPlayer findByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        PlayerLookupResult res = findByNameOrUuid(name);
        if (res.player() != null) {
            return res.player();
        }
        if (res.ambiguous() && !res.candidates().isEmpty()) {
            return res.candidates().get(0);
        }
        return null;
    }

    /**
     * Checks if a SPPlayer entity exists for the given player.
     *
     * @param player the player interface from your platform package
     * @return true if the SPPlayer entity exists, false otherwise
     */
    public boolean exists(Player player) {
        return player != null && findByUuid(player.getUniqueId()) != null;
    }

    /**
     * Creates a new SPPlayer entity in the database if it doesn't already exist.
     * If the SPPlayer already exists, it updates the stored name and refreshes {@code lastIpHash}
     * (preserving the previous {@code lastIpHash} if the current connection IP is exempt or unavailable).
     *
     * @param player the player interface (contains UUID, name, etc.)
     */
    public void createPlayer(Player player) {
        if (player == null) {
            return;
        }
        try {
            SPPlayer existing = findByUuid(player.getUniqueId());
            String ipHash = IpSecurityUtil.resolveTrackedIpHash(player);
            if (existing != null) {
                existing.setName(player.getName());
                if (ipHash != null && !ipHash.isBlank()) {
                    existing.setLastIpHash(ipHash);
                }
                playerDao.update(existing);
            } else {
                SPPlayer created = new SPPlayer(player);
                created.setLastIpHash(ipHash);
                playerDao.create(created);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    /**
     * Updates the stored name of an existing SPPlayer if they already exist.
     *
     * @param player the player whose name should be updated
     */
    public void updatePlayerName(Player player) {
        if (player == null) {
            return;
        }
        try {
            SPPlayer existing = findByUuid(player.getUniqueId());
            if (existing != null) {
                existing.setName(player.getName());
                String ipHash = IpSecurityUtil.resolveTrackedIpHash(player);
                if (ipHash != null && !ipHash.isBlank()) {
                    existing.setLastIpHash(ipHash);
                }
                playerDao.update(existing);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    /**
     * Deletes a SPPlayer entity from the database.
     *
     * @param player the player to remove
     */
    public void deletePlayer(Player player) {
        if (player == null) {
            return;
        }
        try {
            SPPlayer existing = findByUuid(player.getUniqueId());
            if (existing != null) {
                playerDao.delete(existing);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    public void setFirstCharge(SPPlayer spPlayer) {
        if (spPlayer == null) {
            return;
        }
        try {
            SPPlugin.getInstance().getDatabaseService().getPlayerDataService().upsertKeyValue(spPlayer, "first_charge", "true");
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    public boolean hasFirstCharge(SPPlayer spPlayer) {
        if (spPlayer == null) {
            return false;
        }
        try {
            String value = SPPlugin.getInstance().getDatabaseService().getPlayerDataService().getValue(spPlayer, "first_charge");
            return "true".equalsIgnoreCase(value);
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }
}
