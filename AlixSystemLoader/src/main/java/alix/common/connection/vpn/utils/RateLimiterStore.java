package alix.common.connection.vpn.utils;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Thread-safe registry that restores persisted {@link RateLimiterState} entries on registration
 * and snapshots active rate limiters when persisting to disk.
 */
public final class RateLimiterStore {

    private final Map<String, RateLimiterState> states = new ConcurrentHashMap<>();
    private final Map<String, RateLimiter> limiters = new ConcurrentHashMap<>();
    private Map<String, RateLimiterState> lastPersisted = Map.of();

    public synchronized void loadFrom(Map<String, RateLimiterState> loaded) {
        this.states.clear();
        if (loaded != null) {
            this.states.putAll(loaded);
            this.lastPersisted = Map.copyOf(loaded);
        } else {
            this.lastPersisted = Map.of();
        }
        for (Map.Entry<String, RateLimiter> entry : this.limiters.entrySet()) {
            RateLimiterState state = this.states.get(entry.getKey());
            if (state != null) {
                entry.getValue().restore(state);
            }
        }
    }

    public synchronized <T extends RateLimiter> T register(String id, T limiter) {
        if (id == null || id.isEmpty() || limiter == null) {
            return limiter;
        }
        if (id.indexOf('|') >= 0 || id.indexOf('\n') >= 0 || id.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Invalid rate limiter id: " + id);
        }
        RateLimiterState existing = this.states.get(id);
        if (existing != null) {
            limiter.restore(existing);
        }
        this.limiters.put(id, limiter);
        return limiter;
    }

    public synchronized void saveIfChanged(Consumer<Map<String, RateLimiterState>> writer) {
        Map<String, RateLimiterState> merged = new TreeMap<>(this.states);
        for (Map.Entry<String, RateLimiter> entry : this.limiters.entrySet()) {
            RateLimiterState snap = entry.getValue().snapshot();
            if (snap != null) {
                merged.put(entry.getKey(), snap);
                this.states.put(entry.getKey(), snap);
            }
        }
        if (merged.equals(this.lastPersisted)) {
            return;
        }
        writer.accept(merged);
        this.lastPersisted = Map.copyOf(merged);
    }
}
