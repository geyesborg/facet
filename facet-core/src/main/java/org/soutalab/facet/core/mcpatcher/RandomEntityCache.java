package org.soutalab.facet.core.mcpatcher;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure insertion-ordered cache for Random Entities texture resolution
 * (MCPatcher primary profile).
 *
 * <p>Keys have the form {@code texture + ":" + entityId}. When the cache
 * exceeds {@link #DEFAULT_HIGH_WATER} (250) entries, oldest-inserted entries
 * are evicted in FIFO order down to {@link #DEFAULT_LOW_WATER} (200).
 * Callers synchronize externally if shared across threads.</p>
 */
public final class RandomEntityCache<V> {

    public static final int DEFAULT_HIGH_WATER = 250;
    public static final int DEFAULT_LOW_WATER = 200;

    private final int highWater;
    private final int lowWater;
    private final LinkedHashMap<String, V> entries;

    public RandomEntityCache() {
        this(DEFAULT_HIGH_WATER, DEFAULT_LOW_WATER);
    }

    public RandomEntityCache(int highWater, int lowWater) {
        if (highWater < 1 || lowWater < 0 || lowWater > highWater) {
            throw new IllegalArgumentException(
                    "Invalid cache bounds: highWater=" + highWater + ", lowWater=" + lowWater);
        }
        this.highWater = highWater;
        this.lowWater = lowWater;
        this.entries = new LinkedHashMap<>(highWater + 16, 0.75f, false);
    }

    public static String key(String textureKey, int entityId) {
        return textureKey + ":" + entityId;
    }

    public V get(String key) {
        return entries.get(key);
    }

    public void put(String key, V value) {
        entries.put(key, value);
        if (entries.size() > highWater) {
            Iterator<Map.Entry<String, V>> it = entries.entrySet().iterator();
            while (entries.size() > lowWater && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    /** Evicts all cached entries belonging to {@code entityId} (e.g. when an entity ID is recycled). */
    public void evictEntity(int entityId) {
        String suffix = ":" + entityId;
        entries.keySet().removeIf(k -> k.endsWith(suffix));
    }

    public void clear() {
        entries.clear();
    }

    public int size() {
        return entries.size();
    }
}
