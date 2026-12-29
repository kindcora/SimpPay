package org.simpmc.simppay.database;

import com.j256.ormlite.db.DatabaseType;
import com.j256.ormlite.jdbc.db.H2DatabaseType;
import com.j256.ormlite.jdbc.db.MysqlDatabaseType;
import com.j256.ormlite.support.BaseConnectionSource;
import com.j256.ormlite.support.ConnectionSource;
import com.j256.ormlite.support.DatabaseConnection;
import com.j256.ormlite.table.TableUtils;
import org.junit.jupiter.api.Test;
import org.simpmc.simppay.database.entities.*;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MySqlDdlCompatibilityTest {

    private static ConnectionSource stubConnectionSource(DatabaseType dbType) {
        return new BaseConnectionSource() {
            @Override public DatabaseConnection getReadOnlyConnection(String tableName) { return null; }
            @Override public DatabaseConnection getReadWriteConnection(String tableName) { return null; }
            @Override public void releaseConnection(DatabaseConnection connection) {}
            @Override public boolean saveSpecialConnection(DatabaseConnection connection) { return false; }
            @Override public void clearSpecialConnection(DatabaseConnection connection) {}
            @Override public void close() {}
            @Override public void closeQuietly() {}
            @Override public DatabaseType getDatabaseType() { return dbType; }
            @Override public boolean isOpen(String tableName) { return true; }
            @Override public boolean isSingleConnection(String tableName) { return false; }
        };
    }

    @Test
    void noOrmLiteEntityEmitsUnsafeNonIdempotentCreateIndexOnMySqlOrH2() throws Exception {
        ConnectionSource mysql = stubConnectionSource(new MysqlDatabaseType());
        ConnectionSource h2 = stubConnectionSource(new H2DatabaseType());

        List<Class<?>> entities = List.of(
                SPPlayer.class,
                BankingPayment.class,
                CardPayment.class,
                PlayerStreakPayment.class,
                PlayerData.class,
                CouponUsage.class,
                BundlePurchase.class,
                DistributedSessionLock.class,
                NetworkCounter.class,
                PendingReward.class,
                ActivePendingOrder.class,
                MonthlyPass.class
        );

        for (Class<?> entity : entities) {
            List<String> mysqlStmts = TableUtils.getCreateTableStatements(mysql, entity);
            List<String> h2Stmts = TableUtils.getCreateTableStatements(h2, entity);

            assertFalse(mysqlStmts.isEmpty(), "Expected MySQL DDL for " + entity.getSimpleName());
            assertFalse(h2Stmts.isEmpty(), "Expected H2 DDL for " + entity.getSimpleName());

            for (String stmt : mysqlStmts) {
                String upper = stmt.trim().toUpperCase();
                assertFalse(upper.startsWith("CREATE INDEX"),
                        "ORMLite MysqlDatabaseType lacks CREATE INDEX IF NOT EXISTS; entity "
                                + entity.getSimpleName() + " would crash MySQL on restart: " + stmt);
            }
        }

        // Verify PlayerData keeps inline UNIQUE(player_uuid, key) inside CREATE TABLE
        List<String> playerDataMysql = TableUtils.getCreateTableStatements(mysql, PlayerData.class);
        assertTrue(playerDataMysql.stream().anyMatch(s -> s.toUpperCase().contains("UNIQUE")),
                "PlayerData must retain inline UNIQUE composite constraint");
    }
}
