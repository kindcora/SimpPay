package org.simpmc.simppay.service;

import org.simpmc.simppay.SPPlugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicLong;

public class OrderIDService {

    // The filename within the plugin data folder
    private static final String FILE_NAME = "last_id.txt";

    // Thread-safe counter
    private static final AtomicLong counter = new AtomicLong(0);
    private static final Object FILE_LOCK = new Object();

    // File where the counter is persisted
    private static File dataFile;

    /**
     * Call this once from your plugin's onEnable().
     * It will create the data folder/file if needed and load the last saved ID.
     */
    public static void init(SPPlugin plugin) {
        init(plugin.getDataFolder(), plugin.getLogger());
    }

    static void init(File dataFolder, java.util.logging.Logger logger) {
        synchronized (FILE_LOCK) {
            counter.set(0);
            // Ensure data folder exists
            if (!dataFolder.exists()) {
                dataFolder.mkdirs();
            }
            dataFile = new File(dataFolder, FILE_NAME);

            // If file doesn't exist, create it with a zero
            if (!dataFile.exists()) {
                try (Writer w = new OutputStreamWriter(new FileOutputStream(dataFile), StandardCharsets.UTF_8)) {
                    w.write("0");
                } catch (IOException e) {
                    logSevere(logger, "Could not create " + FILE_NAME + ": " + e.getMessage());
                }
            }

            // Load last ID
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(dataFile), StandardCharsets.UTF_8))) {
                String line = r.readLine();
                if (line != null && !line.trim().isEmpty()) {
                    long last = Long.parseLong(line.trim());
                    counter.set(Math.max(0L, last));
                }
            } catch (Exception e) {
                long fallbackSeed = System.currentTimeMillis() / 1000L;
                counter.set(fallbackSeed);
                logSevere(logger, "Corrupted " + FILE_NAME + " (" + e.getMessage()
                        + "); falling back to epoch-seconds seed " + fallbackSeed + " to avoid PayOS orderCode 231 collision.");
                saveCurrent();
            }
        }
    }

    private static void logSevere(java.util.logging.Logger logger, String message) {
        if (logger != null) {
            logger.severe(message);
        } else {
            System.err.println(message);
        }
    }

    /**
     * Gets the next unique ID (thread-safe) and immediately persists it.
     * In multi-server mode ({@code network-sync-config.yml -> enabled: true}), coordinates globally
     * via Redis / MySQL so sub-servers sharing one PayOS/SePay account never collide on orderCode.
     *
     * @return the next ID
     */
    public static long getNextId() {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getNetworkSyncService() != null && plugin.getNetworkSyncService().isEnabled()) {
            long distributed = plugin.getNetworkSyncService().nextDistributedOrderId(counter.get());
            if (distributed > 0L) {
                counter.accumulateAndGet(distributed, Math::max);
                saveCurrent();
                return distributed;
            }
        }
        long next = counter.incrementAndGet();
        saveCurrent();
        return next;
    }

    // Atomically writes the current counter value to disk
    public static void saveCurrent() {
        synchronized (FILE_LOCK) {
            if (dataFile == null) {
                return;
            }
            File tempFile = new File(dataFile.getParentFile(), FILE_NAME + ".tmp");
            try {
                try (Writer w = new OutputStreamWriter(new FileOutputStream(tempFile, false), StandardCharsets.UTF_8)) {
                    w.write(Long.toString(counter.get()));
                }
                try {
                    Files.move(tempFile.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicEx) {
                    Files.move(tempFile.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                // Best effort: log to console
                System.err.println("Failed to save ID to " + FILE_NAME + ": " + e.getMessage());
            }
        }
    }
}
