package org.simpmc.simppay.database;

import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.dao.DaoManager;
import com.j256.ormlite.jdbc.DataSourceConnectionSource;
import com.j256.ormlite.table.TableUtils;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.Getter;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.database.entities.*;

import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

public class Database {

    private final HikariDataSource dataSource;
    private final DataSourceConnectionSource connectionSource;
    @Getter
    private final Dao<BankingPayment, UUID> bankDao;
    @Getter
    private final Dao<CardPayment, UUID> cardDao;
    @Getter
    private final Dao<PlayerStreakPayment, UUID> streakDao;
    @Getter
    private final Dao<SPPlayer, UUID> playerDao;
    @Getter
    private final Dao<PlayerData, Integer> playerDataDao;
    @Getter
    private final Dao<CouponUsage, UUID> couponUsageDao;
    @Getter
    private final Dao<BundlePurchase, UUID> bundlePurchaseDao;
    @Getter
    private final Dao<DistributedSessionLock, UUID> sessionLockDao;
    @Getter
    private final Dao<NetworkCounter, String> networkCounterDao;
    @Getter
    private final Dao<PendingReward, UUID> pendingRewardDao;
    @Getter
    private final Dao<ActivePendingOrder, UUID> activePendingOrderDao;
    @Getter
    private final Dao<MonthlyPass, UUID> monthlyPassDao;

    public Database(DatabaseSettings db) throws SQLException {
        this(db, SPPlugin.getInstance() != null ? SPPlugin.getInstance().getDataFolder() : new File("."));
    }

    public Database(DatabaseSettings db, File h2DataFolder) throws SQLException {
        // Retrieve config values from your ConfigManager
        // 'database' is used here to determine the type ("mysql" or "h2")
        String dbType = db.getType();
        String host = db.getHost();
        int port = db.getPort();
        String username = db.getUsername();
        String password = db.getPassword();

        // HikariCP configuration
        HikariConfig config = new HikariConfig();
        String jdbcUrl;
        String driverClassName;

        if (dbType.equalsIgnoreCase("mysql")) {
            // For MySQL, you need a database name.
            // Ensure you have added a field in your config for the MySQL database name.
            String dbName = db.getDatabase(); // e.g., "mydatabase"
            String params = db.getMysqlParams();
            if (params == null || params.isBlank()) {
                params = "useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
            } else {
                params = params.trim();
                if (params.startsWith("?")) {
                    params = params.substring(1);
                }
            }
            jdbcUrl = "jdbc:mysql://" + host + ":" + port + "/" + dbName + "?" + params;
            driverClassName = "com.mysql.cj.jdbc.Driver";

            // Additional MySQL-specific HikariCP settings for minimal latency & CPU overhead
            config.addDataSourceProperty("cachePrepStmts", "true");
            config.addDataSourceProperty("prepStmtCacheSize", "250");
            config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
            config.addDataSourceProperty("useServerPrepStmts", "true");
            config.addDataSourceProperty("rewriteBatchedStatements", "true");
            config.addDataSourceProperty("cacheResultSetMetadata", "true");
            config.addDataSourceProperty("cacheServerConfiguration", "true");
            config.addDataSourceProperty("elideSetAutoCommits", "true");
            config.addDataSourceProperty("maintainTimeStats", "false");
        } else if (dbType.equalsIgnoreCase("h2")) {
            if (h2DataFolder != null && !h2DataFolder.exists()) {
                h2DataFolder.mkdirs();
            }
            String folderPath = h2DataFolder != null ? h2DataFolder.getAbsolutePath() : ".";
            jdbcUrl = "jdbc:h2:file:" + folderPath + "/simppay.db;AUTO_SERVER=TRUE;DB_CLOSE_ON_EXIT=TRUE";
            driverClassName = "org.h2.Driver";
        } else {
            throw new RuntimeException("Unsupported database type: " + dbType);
        }

        config.setPoolName("SimpPay-HikariPool");
        config.setJdbcUrl(jdbcUrl);
        config.setDriverClassName(driverClassName);
        config.setUsername(username);
        config.setPassword(password);
        // General HikariCP settings
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(2);
        config.setConnectionTimeout(30000); // 30 seconds
        config.setIdleTimeout(600000);        // 10 minutes
        config.setMaxLifetime(1800000);       // 30 minutes

        dataSource = new HikariDataSource(config);
        try {
            connectionSource = new DataSourceConnectionSource(dataSource, jdbcUrl);

            // Create tables if they do not exist
            TableUtils.createTableIfNotExists(connectionSource, SPPlayer.class);
            TableUtils.createTableIfNotExists(connectionSource, BankingPayment.class);
            TableUtils.createTableIfNotExists(connectionSource, CardPayment.class);
            TableUtils.createTableIfNotExists(connectionSource, PlayerStreakPayment.class);
            TableUtils.createTableIfNotExists(connectionSource, PlayerData.class);
            TableUtils.createTableIfNotExists(connectionSource, CouponUsage.class);
            TableUtils.createTableIfNotExists(connectionSource, BundlePurchase.class);
            TableUtils.createTableIfNotExists(connectionSource, DistributedSessionLock.class);
            TableUtils.createTableIfNotExists(connectionSource, NetworkCounter.class);
            TableUtils.createTableIfNotExists(connectionSource, PendingReward.class);
            TableUtils.createTableIfNotExists(connectionSource, ActivePendingOrder.class);
            TableUtils.createTableIfNotExists(connectionSource, MonthlyPass.class);

            // Idempotent schema upgrades for existing v1.0-v1.7 databases (H2 and MySQL 8+)
            ensureColumn("players", "last_ip_hash", "VARCHAR(64)");
            ensureColumn("bundle_purchases", "ip_hash", "VARCHAR(64)");
            ensureColumn("coupon_usages", "ip_hash", "VARCHAR(64)");
            ensureColumn("active_pending_orders", "pass_id", "VARCHAR(64)");

            // Idempotently create performance & composite indexes (safe across H2 and MySQL restarts)
            ensureIndex("banking_payments", "idx_banking_payments_player_uuid", "player_uuid");
            ensureIndex("banking_payments", "idx_banking_payments_timestamp", "timestamp");
            ensureIndex("banking_payments", "idx_banking_payments_player_ts", "player_uuid, timestamp");
            ensureIndex("banking_payments", "idx_banking_payments_ref_id", "ref_id");
            ensureIndex("card_payments", "idx_card_payments_player_uuid", "player_uuid");
            ensureIndex("card_payments", "idx_card_payments_timestamp", "timestamp");
            ensureIndex("card_payments", "idx_card_payments_player_ts", "player_uuid, timestamp");
            ensureIndex("coupon_usages", "idx_coupon_usages_code", "code");
            ensureIndex("coupon_usages", "idx_coupon_usages_creator", "creator_name");
            ensureIndex("coupon_usages", "idx_coupon_usages_player_uuid", "player_uuid");
            ensureIndex("coupon_usages", "idx_coupon_usages_ip_hash", "ip_hash");
            ensureIndex("bundle_purchases", "idx_bundle_purchases_player_uuid", "player_uuid");
            ensureIndex("bundle_purchases", "idx_bundle_purchases_bundle_id", "bundle_id");
            ensureIndex("bundle_purchases", "idx_bundle_purchases_ip_hash", "ip_hash");
            ensureIndex("pending_rewards", "idx_pending_rewards_player_uuid", "player_uuid");
            ensureIndex("pending_rewards", "idx_pending_rewards_delivered", "delivered");
            ensureIndex("pending_rewards", "idx_pending_rewards_player_deliv", "player_uuid, delivered");
            ensureIndex("active_pending_orders", "idx_active_pending_orders_status", "status");
            ensureIndex("active_pending_orders", "idx_active_pending_orders_server", "server_id");
            ensureIndex("active_pending_orders", "idx_active_pending_orders_srv_st", "server_id, status");
            ensureIndex("monthly_passes", "idx_monthly_passes_expires_at", "expires_at");
            ensureIndex("monthly_passes", "idx_monthly_passes_ip_hash", "ip_hash");

            // Create the DAOs
            playerDao = DaoManager.createDao(connectionSource, SPPlayer.class);
            bankDao = DaoManager.createDao(connectionSource, BankingPayment.class);
            cardDao = DaoManager.createDao(connectionSource, CardPayment.class);
            streakDao = DaoManager.createDao(connectionSource, PlayerStreakPayment.class);
            playerDataDao = DaoManager.createDao(connectionSource, PlayerData.class);
            couponUsageDao = DaoManager.createDao(connectionSource, CouponUsage.class);
            bundlePurchaseDao = DaoManager.createDao(connectionSource, BundlePurchase.class);
            sessionLockDao = DaoManager.createDao(connectionSource, DistributedSessionLock.class);
            networkCounterDao = DaoManager.createDao(connectionSource, NetworkCounter.class);
            pendingRewardDao = DaoManager.createDao(connectionSource, PendingReward.class);
            activePendingOrderDao = DaoManager.createDao(connectionSource, ActivePendingOrder.class);
            monthlyPassDao = DaoManager.createDao(connectionSource, MonthlyPass.class);
        } catch (SQLException | RuntimeException e) {
            dataSource.close();
            throw e;
        }
    }

    private void ensureColumn(String tableName, String columnName, String sqlType) {
        try (Connection conn = dataSource.getConnection()) {
            if (columnExists(conn, tableName, columnName)) {
                return;
            }
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + sqlType);
            }
        } catch (SQLException e) {
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin != null) {
                plugin.getLogger().fine("Skipped adding column " + columnName + " on " + tableName + ": " + e.getMessage());
            }
        }
    }

    private boolean columnExists(Connection conn, String tableName, String columnName) throws SQLException {
        DatabaseMetaData meta = conn.getMetaData();
        String[] tableCandidates = new String[]{tableName, tableName.toUpperCase()};
        for (String candidate : tableCandidates) {
            try (ResultSet rs = meta.getColumns(conn.getCatalog(), null, candidate, null)) {
                while (rs.next()) {
                    String existing = rs.getString("COLUMN_NAME");
                    if (existing != null && existing.equalsIgnoreCase(columnName)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void ensureIndex(String tableName, String indexName, String columnName) {
        try (Connection conn = dataSource.getConnection()) {
            if (indexExists(conn, tableName, indexName)) {
                return;
            }
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE INDEX " + indexName + " ON " + tableName + " (" + columnName + ")");
            }
        } catch (SQLException e) {
            // Non-fatal: table still works without index or index already exists under another case/name
            SPPlugin plugin = SPPlugin.getInstance();
            if (plugin != null) {
                plugin.getLogger().fine("Skipped creating index " + indexName + " on " + tableName + ": " + e.getMessage());
            }
        }
    }

    private boolean indexExists(Connection conn, String tableName, String indexName) throws SQLException {
        DatabaseMetaData meta = conn.getMetaData();
        String[] tableCandidates = new String[]{tableName, tableName.toUpperCase()};
        for (String candidate : tableCandidates) {
            try (ResultSet rs = meta.getIndexInfo(conn.getCatalog(), null, candidate, false, false)) {
                while (rs.next()) {
                    String existing = rs.getString("INDEX_NAME");
                    if (existing != null && existing.equalsIgnoreCase(indexName)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Closes both the ORMLite connection source and the HikariCP data source.
     */
    public void close() {
        if (connectionSource != null) {
            connectionSource.closeQuietly();
        }
        if (dataSource != null) {
            dataSource.close();
        }
    }
}
