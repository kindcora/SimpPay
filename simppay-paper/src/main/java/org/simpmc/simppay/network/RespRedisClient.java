package org.simpmc.simppay.network;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Lightweight, zero-dependency pure-Java RESP2 Redis client (Java 21/25 universal).
 * Supports AUTH (ACL & legacy password), SELECT, PING, SET NX EX, GET, DEL, atomic Lua compare-delete,
 * PUBLISH, and a resilient auto-reconnecting SUBSCRIBE loop.
 */
public class RespRedisClient {
    private static final String COMPARE_AND_DELETE_LUA =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";
    private static final String INCREMENT_AT_LEAST_LUA =
            "local cur = tonumber(redis.call('get', KEYS[1]) or '0'); local floor = tonumber(ARGV[1]); "
                    + "if cur < floor then cur = floor end; cur = cur + 1; redis.call('set', KEYS[1], tostring(cur)); return cur";

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final int database;
    private final int timeoutMs;

    private volatile Socket activeSubSocket;

    public RespRedisClient(String host, int port, String username, String password, int database, int timeoutMs) {
        this.host = (host == null || host.isBlank()) ? "127.0.0.1" : host.trim();
        this.port = port > 0 ? port : 6379;
        this.username = username != null ? username.trim() : "";
        this.password = password != null ? password : "";
        this.database = Math.max(0, database);
        this.timeoutMs = Math.max(500, timeoutMs);
    }

    public boolean ping() throws IOException {
        Object res = executeCommand("PING");
        return "PONG".equalsIgnoreCase(String.valueOf(res));
    }

    public boolean setIfAbsent(String key, String value, long ttlSeconds) throws IOException {
        long ttl = Math.max(1L, ttlSeconds);
        Object res = executeCommand("SET", key, value, "NX", "EX", String.valueOf(ttl));
        return "OK".equalsIgnoreCase(String.valueOf(res));
    }

    public String get(String key) throws IOException {
        Object res = executeCommand("GET", key);
        return res != null ? String.valueOf(res) : null;
    }

    public long incrementAtLeast(String key, long floor) throws IOException {
        long safeFloor = Math.max(0L, floor);
        try {
            Object res = executeCommand("EVAL", INCREMENT_AT_LEAST_LUA, "1", key, String.valueOf(safeFloor));
            if (res instanceof Number n) {
                return n.longValue();
            }
        } catch (IOException evalError) {
            // Fallback for managed Redis hosts with EVAL disabled
            Object incrRes = executeCommand("INCR", key);
            if (incrRes instanceof Number n) {
                long val = n.longValue();
                if (val <= safeFloor) {
                    long bumped = safeFloor + 1L;
                    executeCommand("SET", key, String.valueOf(bumped));
                    return bumped;
                }
                return val;
            }
            throw evalError;
        }
        throw new IOException("Unexpected Redis response from incrementAtLeast");
    }

    public boolean deleteIfEquals(String key, String expectedValue) throws IOException {
        try {
            Object res = executeCommand("EVAL", COMPARE_AND_DELETE_LUA, "1", key, expectedValue);
            return res instanceof Number n && n.longValue() > 0L;
        } catch (IOException evalError) {
            // Fallback for managed Redis hosts with EVAL disabled
            String current = get(key);
            if (expectedValue.equals(current)) {
                Object del = executeCommand("DEL", key);
                return del instanceof Number n && n.longValue() > 0L;
            }
            return false;
        }
    }

    public long publish(String channel, String payload) throws IOException {
        Object res = executeCommand("PUBLISH", channel, payload);
        return res instanceof Number n ? n.longValue() : 0L;
    }

    public Object executeCommand(String... args) throws IOException {
        try (Socket socket = openConnectedSocket(timeoutMs)) {
            BufferedOutputStream out = new BufferedOutputStream(socket.getOutputStream());
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            authenticateAndSelect(out, in);
            writeArrayCommand(out, args);
            out.flush();
            return readRespValue(in);
        }
    }

    /**
     * Starts a daemon thread subscribed to {@code channel} with automatic exponential-backoff reconnect.
     */
    public Thread startSubscriber(String channel, Consumer<String> onMessage, Consumer<String> onError, AtomicBoolean running) {
        Thread thread = new Thread(() -> {
            long backoffMs = 1000L;
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                try (Socket socket = openConnectedSocket(0)) {
                    activeSubSocket = socket;
                    BufferedOutputStream out = new BufferedOutputStream(socket.getOutputStream());
                    BufferedInputStream in = new BufferedInputStream(socket.getInputStream());

                    // Temporarily apply read timeout for handshake, then infinite for pub/sub push frames
                    socket.setSoTimeout(timeoutMs);
                    authenticateAndSelect(out, in);
                    writeArrayCommand(out, "SUBSCRIBE", channel);
                    out.flush();
                    // Read subscribe confirmation frame
                    readRespValue(in);
                    socket.setSoTimeout(0);
                    backoffMs = 1000L;

                    while (running.get() && !socket.isClosed()) {
                        Object frame = readRespValue(in);
                        if (frame instanceof List<?> list && list.size() >= 3
                                && "message".equalsIgnoreCase(String.valueOf(list.get(0)))
                                && list.get(2) != null) {
                            try {
                                onMessage.accept(String.valueOf(list.get(2)));
                            } catch (Exception handlerErr) {
                                if (onError != null) {
                                    onError.accept("Message handler error: " + handlerErr.getMessage());
                                }
                            }
                        }
                    }
                } catch (IOException e) {
                    if (running.get() && onError != null) {
                        onError.accept("Redis subscriber disconnected (" + e.getMessage() + "), reconnecting in " + backoffMs + "ms");
                    }
                } finally {
                    activeSubSocket = null;
                }

                if (!running.get()) {
                    break;
                }
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
                backoffMs = Math.min(15_000L, backoffMs * 2L);
            }
        }, "SimpPay-Redis-Sub");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    public void closeSubscriber() {
        Socket s = activeSubSocket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private Socket openConnectedSocket(int readTimeoutMs) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), timeoutMs);
        socket.setSoTimeout(readTimeoutMs);
        socket.setTcpNoDelay(true);
        return socket;
    }

    private void authenticateAndSelect(OutputStream out, InputStream in) throws IOException {
        if (!password.isEmpty()) {
            if (!username.isEmpty()) {
                writeArrayCommand(out, "AUTH", username, password);
            } else {
                writeArrayCommand(out, "AUTH", password);
            }
            out.flush();
            readRespValue(in);
        }
        if (database > 0) {
            writeArrayCommand(out, "SELECT", String.valueOf(database));
            out.flush();
            readRespValue(in);
        }
    }

    public static void writeArrayCommand(OutputStream out, String... args) throws IOException {
        out.write(('*' + String.valueOf(args.length) + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (String arg : args) {
            byte[] bytes = (arg != null ? arg : "").getBytes(StandardCharsets.UTF_8);
            out.write(('$' + String.valueOf(bytes.length) + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    public static Object readRespValue(InputStream in) throws IOException {
        int prefix = in.read();
        if (prefix == -1) {
            throw new EOFException("Redis connection closed");
        }
        return switch (prefix) {
            case '+' -> readLine(in);
            case '-' -> throw new IOException("Redis error: " + readLine(in));
            case ':' -> Long.parseLong(readLine(in));
            case '$' -> {
                int len = Integer.parseInt(readLine(in));
                if (len < 0) {
                    yield null;
                }
                byte[] buf = in.readNBytes(len);
                if (buf.length != len) {
                    throw new EOFException("Truncated RESP bulk string");
                }
                // consume trailing \r\n
                int cr = in.read();
                int lf = in.read();
                if (cr != '\r' || lf != '\n') {
                    throw new IOException("Invalid RESP bulk string terminator");
                }
                yield new String(buf, StandardCharsets.UTF_8);
            }
            case '*' -> {
                int count = Integer.parseInt(readLine(in));
                if (count < 0) {
                    yield null;
                }
                List<Object> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    list.add(readRespValue(in));
                }
                yield list;
            }
            default -> throw new IOException("Unsupported RESP type byte: " + (char) prefix);
        };
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        int prev = -1;
        int b;
        while ((b = in.read()) != -1) {
            if (prev == '\r' && b == '\n') {
                byte[] all = baos.toByteArray();
                return new String(all, 0, all.length - 1, StandardCharsets.UTF_8);
            }
            baos.write(b);
            prev = b;
        }
        throw new EOFException("Unexpected EOF while reading RESP line");
    }
}
