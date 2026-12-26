package org.simpmc.simppay.util;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Thread-safe, strictly memory-bounded set with FIFO eviction for long-uptime servers.
 * Keeps the most recent {@code maxSize} keys in RAM with O(1) lookups and atomic {@link #add(Object)}
 * while preventing unbounded heap growth over months of continuous uptime.
 */
public final class BoundedConcurrentSet<T> {
    private final int maxSize;
    private final Set<T> set = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<T> order = new ConcurrentLinkedQueue<>();

    public BoundedConcurrentSet(int maxSize) {
        this.maxSize = Math.max(16, maxSize);
    }

    /**
     * Atomically inserts {@code element}. Returns {@code true} if newly added, {@code false} if already present.
     */
    public boolean add(T element) {
        if (element == null) {
            return false;
        }
        if (!set.add(element)) {
            return false;
        }
        order.add(element);
        while (set.size() > maxSize) {
            T oldest = order.poll();
            if (oldest == null) {
                break;
            }
            set.remove(oldest);
        }
        return true;
    }

    public boolean contains(T element) {
        return element != null && set.contains(element);
    }

    public boolean remove(T element) {
        return element != null && set.remove(element);
    }

    public int size() {
        return set.size();
    }

    public void clear() {
        set.clear();
        order.clear();
    }
}
