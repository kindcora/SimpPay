package org.simpmc.simppay.service.database;

import com.j256.ormlite.dao.Dao;
import org.simpmc.simppay.database.entities.PlayerData;
import org.simpmc.simppay.database.entities.SPPlayer;

import java.sql.SQLException;

public class PlayerDataService {

    private final Dao<PlayerData, Integer> playerDataDao;

    /**
     * @param playerDataDao the ORMLite DAO for the PlayerData entity
     */
    public PlayerDataService(Dao<PlayerData, Integer> playerDataDao) {
        this.playerDataDao = playerDataDao;
    }

    // create key value, pass in a SPPlayer object
    public void upsertKeyValue(SPPlayer player, String key, String value) throws SQLException {
        if (player == null || key == null || value == null) {
            return;
        }
        // Check if the entry already exists
        PlayerData existingEntry = playerDataDao.queryBuilder()
                .where()
                .eq("player_uuid", player.getUuid())
                .and()
                .eq("key", key)
                .queryForFirst();

        if (existingEntry != null) {
            // Update the existing entry
            existingEntry.setValue(value);
            playerDataDao.update(existingEntry);
        } else {
            // Insert a new entry
            PlayerData playerData = new PlayerData();
            playerData.setPlayer(player);
            playerData.setKey(key);
            playerData.setValue(value);
            playerDataDao.create(playerData);
        }
    }

    public String getValue(SPPlayer player, String key) throws SQLException {
        if (player == null || key == null) {
            return null;
        }
        PlayerData playerData = playerDataDao.queryBuilder()
                .where()
                .eq("player_uuid", player.getUuid())
                .and()
                .eq("key", key)
                .queryForFirst();
        if (playerData == null) {
            return null;
        } else {
            return playerData.getValue();
        }
    }

    public long countByKeyAndValue(String key, String value) throws SQLException {
        if (key == null || value == null || value.isBlank()) {
            return 0L;
        }
        return playerDataDao.queryBuilder()
                .where()
                .eq("key", key)
                .and()
                .eq("value", value)
                .countOf();
    }
}

