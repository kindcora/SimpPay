package org.simpmc.simppay.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.simpmc.simppay.config.types.DatabaseConfig;
import org.simpmc.simppay.config.types.NetworkSyncConfig;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.entities.BankingPayment;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.handler.data.BankAPI;
import org.simpmc.simppay.network.RespRedisClient;
import org.simpmc.simppay.service.database.PaymentLogService;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AdminStatsAndNetworkSyncTest {

    private static SPPlayer makePlayer(UUID id, String name) {
        SPPlayer p = new SPPlayer();
        p.setUuid(id);
        p.setName(name);
        return p;
    }

    private static BankingPayment makeBankPayment(SPPlayer player, double amount, long timestamp, BankAPI provider, String refId) {
        BankingPayment bp = new BankingPayment();
        bp.setPaymentID(UUID.randomUUID());
        bp.setPlayer(player);
        bp.setAmount(amount);
        bp.setTimestamp(timestamp);
        bp.setApiProvider(provider);
        bp.setRefID(refId);
        return bp;
    }

    @Test
    void adminStatsComputesTotalsPrefixDedupAndSanitizedCsvExport(@TempDir Path tempDir) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig();
        dbCfg.setType("h2");
        Database db = new Database(dbCfg, tempDir.toFile());
        try {
            UUID aliceId = UUID.randomUUID();
            UUID evilId = UUID.randomUUID();
            SPPlayer alice = makePlayer(aliceId, "Alice");
            SPPlayer evil = makePlayer(evilId, "=CMD|'calc'!A0");
            db.getPlayerDao().create(alice);
            db.getPlayerDao().create(evil);

            long now = System.currentTimeMillis();
            db.getBankDao().create(makeBankPayment(alice, 100_000, now, BankAPI.SEPAY, "SEPAY:SP000042:tx999"));
            db.getBankDao().create(makeBankPayment(alice, 50_000, now, BankAPI.PAYOS, "payos-link-01"));
            db.getBankDao().create(makeBankPayment(evil, 20_000, now, BankAPI.PAYOS, "payos-link-02"));

            PaymentLogService logService = new PaymentLogService(db);
            // Prefix dedup catches both full audit key and bare orderCode SP000042!
            assertTrue(logService.existsBankingRefIdOrOrderPrefix("SEPAY:SP000042:tx999"));
            assertTrue(logService.existsBankingRefIdOrOrderPrefix("SP000042"));
            assertTrue(logService.existsBankingRefIdOrOrderPrefix("payos-link-01"));
            assertFalse(logService.existsBankingRefIdOrOrderPrefix("SP00004"));

            AdminStatsService statsService = new AdminStatsService(logService, null, null);
            AdminStatsService.RevenueStats stats = statsService.computeStats(5, ZoneId.of("Asia/Ho_Chi_Minh"));
            assertEquals(170_000L, stats.allTimeVnd());
            assertEquals(170_000L, stats.bankVnd());
            assertEquals(3L, stats.bankTxCount());
            assertEquals("Alice", stats.topDonors().get(0).playerName());
            assertEquals(150_000.0, stats.topDonors().get(0).totalVnd(), 0.01);

            AdminStatsService.ExportResult csv = statsService.exportCsv(tempDir.resolve("exports").toFile(), null, null, ZoneId.of("Asia/Ho_Chi_Minh"));
            assertEquals(3, csv.rowCount());
            assertEquals(170_000.0, csv.totalVnd(), 0.01);
            String content = Files.readString(csv.file().toPath(), StandardCharsets.UTF_8);
            assertTrue(content.startsWith("\uFEFFtimestamp_vn,"));
            // Formula injection neutralized with leading apostrophe
            assertTrue(content.contains("'=CMD|'calc'!A0"), "Expected sanitized CSV formula cell in:\n" + content);
            assertFalse(content.contains(",=CMD"));
        } finally {
            db.close();
        }
    }

    @Test
    void mysqlModeDistributedLockEnforcesCrossServerMutualExclusionAndStaleTakeover(@TempDir Path tempDir) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig();
        dbCfg.setType("h2");
        Database db = new Database(dbCfg, tempDir.toFile());
        try {
            NetworkSyncConfig cfgA = new NetworkSyncConfig();
            cfgA.enabled = true;
            cfgA.serverId = "skyblock-1";
            cfgA.mode = "MYSQL";
            cfgA.sessionLockTtlSeconds = 300;

            NetworkSyncConfig cfgB = new NetworkSyncConfig();
            cfgB.enabled = true;
            cfgB.serverId = "survival-1";
            cfgB.mode = "MYSQL";
            cfgB.sessionLockTtlSeconds = 300;

            NetworkSyncService nodeA = new NetworkSyncService(db.getSessionLockDao(), () -> cfgA);
            NetworkSyncService nodeB = new NetworkSyncService(db.getSessionLockDao(), () -> cfgB);

            UUID player = UUID.randomUUID();
            UUID payA = UUID.randomUUID();
            UUID payB = UUID.randomUUID();
            long t0 = 1_750_000_000_000L;

            // Node A acquires lock
            NetworkSyncService.LockResult rA = nodeA.tryAcquireBankingLock(player, payA, t0);
            assertTrue(rA.acquired());

            // Node B is blocked and told lock is owned by skyblock-1
            NetworkSyncService.LockResult rB = nodeB.tryAcquireBankingLock(player, payB, t0 + 1000L);
            assertFalse(rB.acquired());
            assertEquals("skyblock-1", rB.ownerServerId());

            // Node B cannot release Node A's lock with wrong paymentID
            nodeB.releaseBankingLock(player, payB);
            assertFalse(nodeB.tryAcquireBankingLock(player, payB, t0 + 2000L).acquired());

            // Stale lock past TTL is automatically reclaimed by Node B
            NetworkSyncService.LockResult rBTakeover = nodeB.tryAcquireBankingLock(player, payB, t0 + 301_000L);
            assertTrue(rBTakeover.acquired());

            // Node B releases cleanly
            nodeB.releaseBankingLock(player, payB);
            assertTrue(nodeA.tryAcquireBankingLock(player, UUID.randomUUID(), t0 + 302_000L).acquired());
        } finally {
            db.close();
        }
    }

    @Test
    void distributedOrderIdIsGloballyUniqueAcrossConcurrentNodesOnDb(@TempDir Path tempDir) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig();
        dbCfg.setType("h2");
        Database db = new Database(dbCfg, tempDir.toFile());
        try {
            NetworkSyncConfig cfgA = new NetworkSyncConfig();
            cfgA.enabled = true;
            cfgA.serverId = "lobby-1";
            cfgA.mode = "MYSQL";

            NetworkSyncConfig cfgB = new NetworkSyncConfig();
            cfgB.enabled = true;
            cfgB.serverId = "skyblock-1";
            cfgB.mode = "MYSQL";

            NetworkSyncService nodeA = new NetworkSyncService(db.getSessionLockDao(), db.getNetworkCounterDao(), () -> cfgA);
            NetworkSyncService nodeB = new NetworkSyncService(db.getSessionLockDao(), db.getNetworkCounterDao(), () -> cfgB);

            java.util.Set<Long> allocated = ConcurrentHashMap.newKeySet();
            int threads = 8;
            int perThread = 10;
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();

            for (int t = 0; t < threads; t++) {
                NetworkSyncService node = (t % 2 == 0) ? nodeA : nodeB;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    for (int i = 0; i < perThread; i++) {
                        long id = node.nextDistributedOrderId(500L);
                        assertTrue(id > 500L, "Distributed order ID must advance past local floor 500");
                        assertTrue(allocated.add(id), "Duplicate distributed order ID detected: " + id);
                    }
                }));
            }
            ready.await();
            go.countDown();
            for (var f : futures) {
                f.get();
            }
            pool.shutdownNow();

            assertEquals(threads * perThread, allocated.size(), "All 80 cross-node order IDs must be strictly unique");
        } finally {
            db.close();
        }
    }

    @Test
    void respRedisClientHandlesAuthLocksIncrementAtLeastAndVietnameseUtf8PubSub() throws Exception {
        Map<String, String> kv = new ConcurrentHashMap<>();
        List<Socket> subSockets = new CopyOnWriteArrayList<>();

        try (ServerSocket server = new ServerSocket(0)) {
            AtomicBoolean serverRunning = new AtomicBoolean(true);
            Thread mockRedis = new Thread(() -> {
                while (serverRunning.get()) {
                    try {
                        Socket client = server.accept();
                        Thread worker = new Thread(() -> handleMockRedisClient(client, kv, subSockets, serverRunning));
                        worker.setDaemon(true);
                        worker.start();
                    } catch (IOException ignored) {
                        break;
                    }
                }
            }, "Mock-RESP2-Server");
            mockRedis.setDaemon(true);
            mockRedis.start();

            RespRedisClient redis = new RespRedisClient("127.0.0.1", server.getLocalPort(), "", "secret123", 0, 2000);
            assertTrue(redis.ping());
            assertTrue(redis.setIfAbsent("simppay:lock:1", "nodeA:pay1", 60));
            assertFalse(redis.setIfAbsent("simppay:lock:1", "nodeB:pay2", 60));
            assertEquals("nodeA:pay1", redis.get("simppay:lock:1"));
            // Wrong token cannot delete
            assertFalse(redis.deleteIfEquals("simppay:lock:1", "nodeB:pay2"));
            assertEquals("nodeA:pay1", redis.get("simppay:lock:1"));
            // Matching token deletes atomically
            assertTrue(redis.deleteIfEquals("simppay:lock:1", "nodeA:pay1"));
            assertNull(redis.get("simppay:lock:1"));

            // Distributed monotonic order ID via Redis Lua
            assertEquals(101L, redis.incrementAtLeast("simppay:order_id", 100L));
            assertEquals(102L, redis.incrementAtLeast("simppay:order_id", 50L));
            assertEquals(501L, redis.incrementAtLeast("simppay:order_id", 500L));

            // Live Pub/Sub delivery with multi-byte Vietnamese UTF-8 characters
            CountDownLatch receivedLatch = new CountDownLatch(1);
            StringBuilder receivedPayload = new StringBuilder();
            AtomicBoolean subRunning = new AtomicBoolean(true);
            redis.startSubscriber("simppay:events", msg -> {
                receivedPayload.append(msg);
                receivedLatch.countDown();
            }, null, subRunning);

            // Wait briefly for subscription to register
            long deadline = System.currentTimeMillis() + 3000L;
            while (subSockets.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L);
            }
            assertFalse(subSockets.isEmpty(), "Subscriber should have connected to mock Redis");

            String utf8Payload = "{\"event\":\"PAYMENT_SUCCESS\",\"playerName\":\"NguyễnVănA\",\"amountVnd\":50000}";
            long delivered = redis.publish("simppay:events", utf8Payload);
            assertEquals(1L, delivered);
            assertTrue(receivedLatch.await(3, TimeUnit.SECONDS));
            assertEquals(utf8Payload, receivedPayload.toString());

            subRunning.set(false);
            redis.closeSubscriber();
            serverRunning.set(false);
        }
    }

    @SuppressWarnings("unchecked")
    private static void handleMockRedisClient(Socket client, Map<String, String> kv, List<Socket> subSockets, AtomicBoolean running) {
        try (Socket s = client) {
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            BufferedOutputStream out = new BufferedOutputStream(s.getOutputStream());
            boolean authed = false;
            while (running.get() && !s.isClosed()) {
                Object reqObj = RespRedisClient.readRespValue(in);
                if (!(reqObj instanceof List<?> rawList) || rawList.isEmpty()) {
                    break;
                }
                List<String> args = ((List<Object>) rawList).stream().map(String::valueOf).toList();
                String cmd = args.get(0).toUpperCase();
                if ("AUTH".equals(cmd)) {
                    if ("secret123".equals(args.get(args.size() - 1))) {
                        authed = true;
                        writeRaw(out, "+OK\r\n");
                    } else {
                        writeRaw(out, "-ERR invalid password\r\n");
                    }
                    continue;
                }
                if (!authed) {
                    writeRaw(out, "-NOAUTH Authentication required\r\n");
                    continue;
                }
                switch (cmd) {
                    case "PING" -> writeRaw(out, "+PONG\r\n");
                    case "SET" -> {
                        String key = args.get(1);
                        String val = args.get(2);
                        boolean nx = args.contains("NX");
                        if (nx) {
                            if (kv.putIfAbsent(key, val) == null) {
                                writeRaw(out, "+OK\r\n");
                            } else {
                                writeRaw(out, "$-1\r\n");
                            }
                        } else {
                            kv.put(key, val);
                            writeRaw(out, "+OK\r\n");
                        }
                    }
                    case "GET" -> {
                        String val = kv.get(args.get(1));
                        if (val == null) {
                            writeRaw(out, "$-1\r\n");
                        } else {
                            byte[] b = val.getBytes(StandardCharsets.UTF_8);
                            writeRaw(out, "$" + b.length + "\r\n" + val + "\r\n");
                        }
                    }
                    case "DEL" -> {
                        boolean removed = kv.remove(args.get(1)) != null;
                        writeRaw(out, ":" + (removed ? 1 : 0) + "\r\n");
                    }
                    case "EVAL" -> {
                        String script = args.get(1);
                        String key = args.get(3);
                        String arg1 = args.get(4);
                        if (script.contains("del")) {
                            boolean removed = kv.remove(key, arg1);
                            writeRaw(out, ":" + (removed ? 1 : 0) + "\r\n");
                        } else {
                            long floor = Long.parseLong(arg1);
                            long nextVal;
                            synchronized (kv) {
                                long cur = Long.parseLong(kv.getOrDefault(key, "0"));
                                nextVal = Math.max(cur, floor) + 1L;
                                kv.put(key, String.valueOf(nextVal));
                            }
                            writeRaw(out, ":" + nextVal + "\r\n");
                        }
                    }
                    case "SUBSCRIBE" -> {
                        String ch = args.get(1);
                        RespRedisClient.writeArrayCommand(out, "subscribe", ch, "1");
                        out.flush();
                        subSockets.add(s);
                        // Keep socket open until closed by subscriber
                        while (running.get() && !s.isClosed()) {
                            Thread.sleep(50L);
                        }
                        return;
                    }
                    case "PUBLISH" -> {
                        String ch = args.get(1);
                        String msg = args.get(2);
                        int sent = 0;
                        for (Socket sub : subSockets) {
                            if (!sub.isClosed()) {
                                synchronized (sub) {
                                    OutputStream subOut = sub.getOutputStream();
                                    RespRedisClient.writeArrayCommand(subOut, "message", ch, msg);
                                    subOut.flush();
                                    sent++;
                                }
                            }
                        }
                        writeRaw(out, ":" + sent + "\r\n");
                    }
                    default -> writeRaw(out, "-ERR unknown command\r\n");
                }
            }
        } catch (Exception ignored) {
        } finally {
            subSockets.remove(client);
        }
    }

    private static void writeRaw(BufferedOutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
