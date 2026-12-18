package alix.common.connection.vpn.utils;

/**
 * Serializable snapshot of a {@link RateLimiter}'s mutable quota state.
 */
public record RateLimiterState(Type type, long resetTimeMillis, int count) {

    public enum Type {
        DAILY_UTC,
        DYNAMIC_MONTHLY,
        SLIDING_WINDOW
    }

    public String serialize() {
        return this.type.name() + ":" + this.resetTimeMillis + ":" + this.count;
    }

    public static RateLimiterState parse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] parts = raw.split(":", 3);
        if (parts.length != 3) return null;
        try {
            Type type = Type.valueOf(parts[0].trim());
            long resetTimeMillis = Long.parseLong(parts[1].trim());
            int count = Integer.parseInt(parts[2].trim());
            return new RateLimiterState(type, resetTimeMillis, count);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
