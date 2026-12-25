package org.simpmc.simppay.service.database;

import com.j256.ormlite.dao.Dao;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.entities.SPPlayer;

import java.sql.SQLException;
import java.util.UUID;

public class PlayerService {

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
        Player online = Bukkit.getPlayer(uuid);
        String name;
        if (online != null) {
            name = online.getName();
        } else {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
            name = offline.getName() != null ? offline.getName() : uuid.toString();
        }
        SPPlayer created = new SPPlayer();
        created.setUuid(uuid);
        created.setName(name);
        try {
            playerDao.createOrUpdate(created);
            return created;
        } catch (SQLException e) {
            e.printStackTrace();
            return findByUuid(uuid);
        }
    }

    /**
     * Finds a SPPlayer entity by name.
     *
     * @param name the name of the player to find
     * @return the matching SPPlayer entity, or null if not found
     */
    public SPPlayer findByName(String name) {
        if (name == null) {
            return null;
        }
        try {
            return playerDao.queryBuilder().where().eq("name", name).queryForFirst();
        } catch (SQLException e) {
            e.printStackTrace();
            return null;
        }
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
     * If the SPPlayer already exists, it will update the stored name.
     *
     * @param player the player interface (contains UUID, name, etc.)
     */
    public void createPlayer(Player player) {
        if (player == null) {
            return;
        }
        try {
            playerDao.createOrUpdate(new SPPlayer(player));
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

