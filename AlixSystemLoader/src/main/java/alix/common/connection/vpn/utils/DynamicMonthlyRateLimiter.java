package alix.common.connection.vpn.utils;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;
import java.util.function.LongSupplier;

public final class DynamicMonthlyRateLimiter implements RateLimiter {

    private final int maxMonthly;
    private final LongSupplier clock;
    private int queriesLeft;
    private long nextResetTime;

    public DynamicMonthlyRateLimiter(int maxMonthly) {
        this(maxMonthly, System::currentTimeMillis);
    }

    DynamicMonthlyRateLimiter(int maxMonthly, LongSupplier clock) {
        this.maxMonthly = maxMonthly;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.queriesLeft = maxMonthly; // Optimistic start
        this.nextResetTime = computeNextResetTime(this.clock.getAsLong());
    }

    @Override
    public synchronized boolean tryAcquire() {
        resetIfExpired(this.clock.getAsLong());
        if (this.queriesLeft <= 0) {
            this.queriesLeft = 0; // Prevent deep negative counts
            return false;
        }
        this.queriesLeft--;
        return true;
    }

    /**
     * Synchronizes our local counter with the definitive limit returned by the API.
     */
    public synchronized void sync(int actualQueriesLeft) {
        this.queriesLeft = Math.max(0, actualQueriesLeft);
    }

    @Override
    public synchronized RateLimiterState snapshot() {
        resetIfExpired(this.clock.getAsLong());
        return new RateLimiterState(RateLimiterState.Type.DYNAMIC_MONTHLY, this.nextResetTime, this.queriesLeft);
    }

    @Override
    public synchronized void restore(RateLimiterState state) {
        if (state == null || state.type() != RateLimiterState.Type.DYNAMIC_MONTHLY) return;
        long now = this.clock.getAsLong();
        if (state.resetTimeMillis() > now) {
            this.nextResetTime = state.resetTimeMillis();
            this.queriesLeft = Math.max(0, state.count());
        } else {
            this.nextResetTime = computeNextResetTime(now);
            this.queriesLeft = this.maxMonthly;
        }
    }

    private void resetIfExpired(long now) {
        if (now >= this.nextResetTime) {
            this.nextResetTime = computeNextResetTime(now);
            this.queriesLeft = this.maxMonthly;
        }
    }

    private static long computeNextResetTime(long nowMillis) {
        ZonedDateTime now = Instant.ofEpochMilli(nowMillis).atZone(ZoneOffset.UTC);
        ZonedDateTime firstOfNextMonth = now.with(TemporalAdjusters.firstDayOfNextMonth())
                .withHour(0).withMinute(0).withSecond(0).withNano(0);
        return firstOfNextMonth.toInstant().toEpochMilli();
    }
}
