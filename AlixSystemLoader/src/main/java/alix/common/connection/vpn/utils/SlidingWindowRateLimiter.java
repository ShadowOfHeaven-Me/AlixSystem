package alix.common.connection.vpn.utils;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class SlidingWindowRateLimiter implements RateLimiter {

    private final int maxRequests;
    private final long windowMillis;
    private final LongSupplier clock;
    private int requestCount;
    private long windowStart;

    public SlidingWindowRateLimiter(int maxRequests, long windowDuration, TimeUnit unit) {
        this(maxRequests, windowDuration, unit, System::currentTimeMillis);
    }

    SlidingWindowRateLimiter(int maxRequests, long windowDuration, TimeUnit unit, LongSupplier clock) {
        this.maxRequests = maxRequests;
        this.windowMillis = unit.toMillis(windowDuration);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public synchronized boolean tryAcquire() {
        long now = this.clock.getAsLong();
        if (this.windowStart == 0L || now - this.windowStart >= this.windowMillis) {
            this.windowStart = now;
            this.requestCount = 0;
        }
        if (this.requestCount >= this.maxRequests) {
            return false;
        }
        this.requestCount++;
        return true;
    }

    @Override
    public synchronized RateLimiterState snapshot() {
        long now = this.clock.getAsLong();
        if (this.windowStart == 0L || now - this.windowStart >= this.windowMillis) {
            this.windowStart = 0L;
            this.requestCount = 0;
            return new RateLimiterState(RateLimiterState.Type.SLIDING_WINDOW, 0L, 0);
        }
        return new RateLimiterState(RateLimiterState.Type.SLIDING_WINDOW, this.windowStart + this.windowMillis, this.requestCount);
    }

    @Override
    public synchronized void restore(RateLimiterState state) {
        if (state == null || state.type() != RateLimiterState.Type.SLIDING_WINDOW) return;
        long now = this.clock.getAsLong();
        long resetTime = state.resetTimeMillis();
        if (resetTime > now && (resetTime - now) <= this.windowMillis) {
            this.windowStart = resetTime - this.windowMillis;
            this.requestCount = Math.max(0, state.count());
        } else {
            this.windowStart = 0L;
            this.requestCount = 0;
        }
    }
}
