package alix.common.utils.file.managers;

import alix.common.connection.vpn.proxy.ProxyCheckType;
import alix.common.connection.vpn.utils.RateLimiter;
import alix.common.connection.vpn.utils.RateLimiterStore;
import alix.common.utils.file.types.RateLimitersFile;

public final class RateLimitersFileManager {

    private static final RateLimitersFile file = new RateLimitersFile();
    private static final RateLimiterStore store = new RateLimiterStore();

    static {
        file.loadExceptionless();
        store.loadFrom(file.getStates());
    }

    public static <T extends RateLimiter> T register(ProxyCheckType type, T limiter) {
        if (type == null) return limiter;
        return register(type.name(), limiter);
    }

    public static <T extends RateLimiter> T register(String id, T limiter) {
        return store.register(id, limiter);
    }

    public static void save() {
        store.saveIfChanged(file::saveStates);
    }

    public static void init() {
    }

    private RateLimitersFileManager() {
    }
}
