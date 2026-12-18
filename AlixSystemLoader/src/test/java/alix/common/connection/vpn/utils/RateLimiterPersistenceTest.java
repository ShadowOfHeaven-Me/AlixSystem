package alix.common.connection.vpn.utils;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

final class RateLimiterPersistenceTest {

    @Test
    void dailyUtcLimiterPersistsAcrossRestartWithinSameDayAndResetsNextDay() {
        long dayStart = Instant.parse("2026-12-16T10:00:00Z").toEpochMilli();
        AtomicLong clock = new AtomicLong(dayStart);

        DailyUTCRateLimiter first = new DailyUTCRateLimiter(3, clock::get);
        assertTrue(first.tryAcquire());
        assertTrue(first.tryAcquire());
        RateLimiterState saved = first.snapshot();
        assertEquals(RateLimiterState.Type.DAILY_UTC, saved.type());
        assertEquals(2, saved.count());

        // Simulated restart 2 hours later on the same UTC day
        clock.set(Instant.parse("2026-12-16T12:00:00Z").toEpochMilli());
        DailyUTCRateLimiter restored = new DailyUTCRateLimiter(3, clock::get);
        restored.restore(saved);

        assertTrue(restored.tryAcquire());  // 3rd request allowed
        assertFalse(restored.tryAcquire()); // 4th request denied

        // Simulated restart after 00:00 UTC rollover
        clock.set(Instant.parse("2026-12-17T00:00:00Z").toEpochMilli());
        DailyUTCRateLimiter nextDay = new DailyUTCRateLimiter(3, clock::get);
        nextDay.restore(restored.snapshot());

        assertTrue(nextDay.tryAcquire());
        assertTrue(nextDay.tryAcquire());
        assertTrue(nextDay.tryAcquire());
        assertFalse(nextDay.tryAcquire());
    }

    @Test
    void dynamicMonthlyLimiterPersistsSyncAndResetsNextMonth() {
        AtomicLong clock = new AtomicLong(Instant.parse("2026-12-16T12:00:00Z").toEpochMilli());

        DynamicMonthlyRateLimiter first = new DynamicMonthlyRateLimiter(20_000, clock::get);
        assertTrue(first.tryAcquire());
        first.sync(2);

        RateLimiterState saved = first.snapshot();
        assertEquals(RateLimiterState.Type.DYNAMIC_MONTHLY, saved.type());
        assertEquals(2, saved.count());

        // Restart in same month
        clock.set(Instant.parse("2026-12-31T23:59:59Z").toEpochMilli());
        DynamicMonthlyRateLimiter restored = new DynamicMonthlyRateLimiter(20_000, clock::get);
        restored.restore(saved);

        assertTrue(restored.tryAcquire());
        assertTrue(restored.tryAcquire());
        assertFalse(restored.tryAcquire());

        // Restart in January
        clock.set(Instant.parse("2027-01-01T00:00:00Z").toEpochMilli());
        DynamicMonthlyRateLimiter nextMonth = new DynamicMonthlyRateLimiter(20_000, clock::get);
        nextMonth.restore(restored.snapshot());

        assertEquals(20_000, nextMonth.snapshot().count());
        assertTrue(nextMonth.tryAcquire());
    }

    @Test
    void slidingWindowLimiterPersistsInsideWindowAndExpiresAfterWindow() {
        AtomicLong clock = new AtomicLong(1_000_000L);

        SlidingWindowRateLimiter first = new SlidingWindowRateLimiter(3, 1, TimeUnit.MINUTES, clock::get);
        assertTrue(first.tryAcquire());
        assertTrue(first.tryAcquire());

        RateLimiterState saved = first.snapshot();
        assertEquals(RateLimiterState.Type.SLIDING_WINDOW, saved.type());
        assertEquals(2, saved.count());

        // Restart 30 seconds later (still within 1-minute window)
        clock.set(1_030_000L);
        SlidingWindowRateLimiter restored = new SlidingWindowRateLimiter(3, 1, TimeUnit.MINUTES, clock::get);
        restored.restore(saved);

        assertTrue(restored.tryAcquire());
        assertFalse(restored.tryAcquire());

        // Advance past window expiry
        clock.set(1_060_001L);
        assertTrue(restored.tryAcquire());
    }

    @Test
    void rateLimiterStateSerializeAndParseRoundTrip() {
        for (RateLimiterState.Type type : RateLimiterState.Type.values()) {
            RateLimiterState original = new RateLimiterState(type, 1765929600000L, 42);
            RateLimiterState parsed = RateLimiterState.parse(original.serialize());
            assertEquals(original, parsed);
        }

        assertNull(RateLimiterState.parse(null));
        assertNull(RateLimiterState.parse(""));
        assertNull(RateLimiterState.parse("UNKNOWN_TYPE:123:4"));
        assertNull(RateLimiterState.parse("DAILY_UTC:notANumber:4"));
        assertNull(RateLimiterState.parse("DAILY_UTC:123"));
    }

    @Test
    void storeSkipsRedundantWritesAndPreservesUnregisteredEntries() {
        AtomicLong clock = new AtomicLong(Instant.parse("2026-12-16T10:00:00Z").toEpochMilli());
        RateLimiterStore store = new RateLimiterStore();

        RateLimiterState kauriSaved = new RateLimiterState(
                RateLimiterState.Type.DYNAMIC_MONTHLY,
                Instant.parse("2027-01-01T00:00:00Z").toEpochMilli(),
                12345
        );
        RateLimiterState ip2ProxySaved = new RateLimiterState(
                RateLimiterState.Type.DAILY_UTC,
                Instant.parse("2026-12-17T00:00:00Z").toEpochMilli(),
                9
        );

        Map<String, RateLimiterState> initial = new HashMap<>();
        initial.put("KAURI", kauriSaved);
        initial.put("IP2PROXY", ip2ProxySaved);
        store.loadFrom(initial);

        DailyUTCRateLimiter ip2Proxy = store.register("IP2PROXY", new DailyUTCRateLimiter(10, clock::get));
        assertEquals(9, ip2Proxy.snapshot().count());

        AtomicInteger writes = new AtomicInteger();
        Map<String, RateLimiterState> lastWritten = new HashMap<>();

        // Nothing changed since load -> no write
        store.saveIfChanged(map -> {
            writes.incrementAndGet();
            lastWritten.clear();
            lastWritten.putAll(map);
        });
        assertEquals(0, writes.get());

        // Use the last remaining permit -> write occurs, KAURI is preserved
        assertTrue(ip2Proxy.tryAcquire());
        assertFalse(ip2Proxy.tryAcquire());

        store.saveIfChanged(map -> {
            writes.incrementAndGet();
            lastWritten.clear();
            lastWritten.putAll(map);
        });
        assertEquals(1, writes.get());
        assertEquals(10, lastWritten.get("IP2PROXY").count());
        assertEquals(kauriSaved, lastWritten.get("KAURI"));

        // Second save without changes -> no write
        store.saveIfChanged(map -> writes.incrementAndGet());
        assertEquals(1, writes.get());
    }

    @Test
    void mismatchedTypeOnRestoreIsIgnored() {
        AtomicLong clock = new AtomicLong(Instant.parse("2026-12-16T10:00:00Z").toEpochMilli());
        DailyUTCRateLimiter daily = new DailyUTCRateLimiter(5, clock::get);
        daily.restore(new RateLimiterState(RateLimiterState.Type.SLIDING_WINDOW, clock.get() + 60_000L, 5));
        assertEquals(0, daily.snapshot().count());
        assertTrue(daily.tryAcquire());
    }
}
