package alix.common.connection.vpn.utils;

import java.util.Objects;
import java.util.function.LongSupplier;

public final class DailyUTCRateLimiter implements RateLimiter {

    private final int maxRequests;
    private final LongSupplier clock;
    private int requestCount;
    private long nextResetTime;

    public DailyUTCRateLimiter(int maxRequests) {
        this(maxRequests, System::currentTimeMillis);
    }

    DailyUTCRateLimiter(int maxRequests, LongSupplier clock) {
        this.maxRequests = maxRequests;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.nextResetTime = getNewResetTime(this.clock.getAsLong());
    }

    @Override
    public synchronized boolean tryAcquire() {
        resetIfExpired(this.clock.getAsLong());
        if (this.requestCount >= this.maxRequests) {
            return false;
        }
        this.requestCount++;
        return true;
    }

    @Override
    public synchronized RateLimiterState snapshot() {
        resetIfExpired(this.clock.getAsLong());
        return new RateLimiterState(RateLimiterState.Type.DAILY_UTC, this.nextResetTime, this.requestCount);
    }

    @Override
    public synchronized void restore(RateLimiterState state) {
        if (state == null || state.type() != RateLimiterState.Type.DAILY_UTC) return;
        long now = this.clock.getAsLong();
        if (state.resetTimeMillis() > now) {
            this.nextResetTime = state.resetTimeMillis();
            this.requestCount = Math.max(0, state.count());
        } else {
            this.nextResetTime = getNewResetTime(now);
            this.requestCount = 0;
        }
    }

    private void resetIfExpired(long now) {
        if (now >= this.nextResetTime) {
            this.nextResetTime = getNewResetTime(now);
            this.requestCount = 0;
        }
    }

    private static long getNewResetTime(long now) {
        // Calculates the next 0:00 UTC.
        // 86,400,000 is milliseconds in a day. Since Unix epoch starts at 0:00 UTC, this is exact.
        return ((now / 86400000L) + 1L) * 86400000L;
    }
}
