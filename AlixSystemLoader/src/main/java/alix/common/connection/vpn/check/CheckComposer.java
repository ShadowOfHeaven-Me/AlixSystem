package alix.common.connection.vpn.check;

import alix.common.AlixCommonMain;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.check.resolver.IPInfoResolver;
import alix.common.connection.vpn.proxy.ProxyCheck;
import alix.common.scheduler.AlixScheduler;
import alix.common.scheduler.tasks.SchedulerTask;
import alix.common.utils.AlixCommonUtils;
import alix.common.utils.collections.list.AtomicArrayUtil;
import com.google.common.base.Preconditions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.function.Consumer;

import static alix.common.connection.vpn.proxy.ProxyCheckManager.PROVIDERS;

public final class CheckComposer {

    public static final boolean DEBUG = false;

    private static final boolean
            PERFORM_HEALTH_CHECK = true,
            OPTIMIZE_LATENCY = true;

    private static final int
            MIN_CHECKS = 2,//min amount of checks to return available
            CHECKS = 4;//total checks invoked (in case some fail & for better confidence)

    private static final long
            HEALTH_TIMEOUT_MS = 10_000L,
            LATENCY_FALLBACK_MS = 1_500L;

    static {
        //noinspection ConstantValue
        Preconditions.checkArgument(MIN_CHECKS <= CHECKS && CHECKS <= PROVIDERS.size(), "Invalid static init");
    }

    private static final ConcurrentHashMap<ProxyCheck, ProviderStats> PROVIDER_STATS = new ConcurrentHashMap<>();

    private static final AtomicIntegerFieldUpdater<CheckComposer>
            CHECK_IDX_UPDATER = AtomicIntegerFieldUpdater.newUpdater(CheckComposer.class, "checkIdx"),
            INFO_WRITTEN_CNT_UPDATER = AtomicIntegerFieldUpdater.newUpdater(CheckComposer.class, "infoWrittenCnt"),
            FAILS_UPDATER = AtomicIntegerFieldUpdater.newUpdater(CheckComposer.class, "fails"),
            RCV_UPDATER = AtomicIntegerFieldUpdater.newUpdater(CheckComposer.class, "rcv");

    private final List<Consumer<IPInfo>> callbacks;
    private final List<ProxyCheck> orderedProviders;
    private final IPInfo[] infoArray;
    private final SchedulerTask healthTask;
    private volatile SchedulerTask latencyFallbackTask;
    private volatile IPInfo composedResult;

    private final AtomicBoolean accepted;

    private volatile int checkIdx;//idx to use for the next check
    private volatile int infoWrittenCnt;//how many atomic array writes have finished
    private volatile int fails;//how many checks have failed?
    private volatile int rcv;//how many successful checks have we received?

    public CheckComposer(String addr) {
        this.callbacks = new CopyOnWriteArrayList<>();
        this.orderedProviders = selectProviders();
        this.infoArray = new IPInfo[CHECKS];
        this.accepted = new AtomicBoolean();

        this.healthTask = PERFORM_HEALTH_CHECK ? AlixScheduler.runLaterAsync(this::failHealthCheck0, HEALTH_TIMEOUT_MS, TimeUnit.MILLISECONDS) : null;

        this.checkIdx = CHECKS;
        for (int i = 0; i < CHECKS; i++) {
            var check = this.orderedProviders.get(i);

            this.proxyCheck(addr, check);
        }
    }

    private static List<ProxyCheck> selectProviders() {
        if (!OPTIMIZE_LATENCY)
            return PROVIDERS;

        record ScoredProvider(ProxyCheck check, double score) {
        }

        List<ScoredProvider> scored = new ArrayList<>(PROVIDERS.size());
        for (ProxyCheck check : PROVIDERS) {
            ProviderStats stats = PROVIDER_STATS.computeIfAbsent(check, k -> new ProviderStats());
            scored.add(new ScoredProvider(check, stats.priorityScore(check)));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));

        List<ProxyCheck> ordered = new ArrayList<>(scored.size());
        for (ScoredProvider sp : scored)
            ordered.add(sp.check());
        return ordered;
    }

    //if ran: accepted = false
    private void failHealthCheck0() {
        int written = this.infoWrittenCnt;
        if (written >= MIN_CHECKS) {
            if (DEBUG)
                AlixCommonMain.logInfo("Health check resolving partial results: written=" + written + " fails=" + fails);

            this.tryPartialCallback(written);
            return;
        }

        AlixCommonMain.logWarning("Health check failed for: fails=" + fails + " written=" + written + " rcv=" + rcv);

        this.accept(null);
    }

    private void onLatencyFallback0() {
        if (this.accepted.get())
            return;

        int written = this.infoWrittenCnt;
        if (written < MIN_CHECKS)
            return;

        if (DEBUG)
            AlixCommonMain.logInfo("Latency fallback triggered with written=" + written + " fails=" + fails);

        this.tryPartialCallback(written);
    }

    private void scheduleLatencyFallback() {
        SchedulerTask task = AlixScheduler.runLaterAsync(this::onLatencyFallback0, LATENCY_FALLBACK_MS, TimeUnit.MILLISECONDS);
        this.latencyFallbackTask = task;
        if (this.accepted.get())
            task.cancel();
    }

    private void proxyCheck(String addr, ProxyCheck check) {
        AlixScheduler.asyncBlocking(() -> {
            if (this.accepted.get())
                return;

            long startNanos = System.nanoTime();
            CheckResultHolder result = CheckResultHolder.UNAVAILABLE;
            Throwable error = null;
            try {
                result = check.isProxy(addr);
            } catch (Throwable t) {
                error = t;
            }
            long elapsedMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
            int formattedMs = (int) Math.min(Integer.MAX_VALUE, elapsedMs);

            if (error != null || result == null || result.getStatus() == CheckResult.UNAVAILABLE) {
                if (OPTIMIZE_LATENCY)
                    PROVIDER_STATS.computeIfAbsent(check, k -> new ProviderStats()).recordFailure();

                if (DEBUG) {
                    String reason = error != null
                            ? error.getClass().getSimpleName() + (error.getMessage() != null ? ": " + error.getMessage() : "")
                            : (result != null ? result.getFailureReason() : "null result");
                    AlixCommonMain.logInfo("Proxy: " + check.getClass().getSimpleName() + " failed in " + AlixCommonUtils.formatNicely(formattedMs) + "ms"
                            + (reason != null && !reason.isEmpty() ? " (" + reason + ")" : ""));
                }

                this.retryOnFail(addr);
                return;
            }

            if (OPTIMIZE_LATENCY)
                PROVIDER_STATS.computeIfAbsent(check, k -> new ProviderStats()).recordSuccess(elapsedMs);

            if (DEBUG)
                AlixCommonMain.logInfo("Proxy: " + check.getClass().getSimpleName() + " succeeded in " + AlixCommonUtils.formatNicely(formattedMs) + "ms");

            if (this.accepted.get())
                return;

            int idx = RCV_UPDATER.getAndAdd(this, 1);
            if (idx >= this.infoArray.length)
                return;

            AtomicArrayUtil.setElement(this.infoArray, idx, result.getInfo());

            int written = INFO_WRITTEN_CNT_UPDATER.addAndGet(this, 1);
            if (OPTIMIZE_LATENCY && written == MIN_CHECKS && !this.accepted.get())
                this.scheduleLatencyFallback();

            this.tryComplete(written, this.fails);
        });
    }

    private void accept(IPInfo info) {
        if (!this.accepted.compareAndSet(false, true))
            return;
        this.composedResult = info != null ? info : IPInfo.UNKNOWN;

        if (this.healthTask != null)
            this.healthTask.cancel();

        SchedulerTask fallbackTask = this.latencyFallbackTask;
        if (fallbackTask != null)
            fallbackTask.cancel();

        this.callbacks.forEach(c -> c.accept(info));
    }

    private void failCallback() {
        this.accept(null);
    }

    private IPInfo[] snapshotInfoArray() {
        var snapshot = new IPInfo[this.infoArray.length];
        for (int i = 0; i < snapshot.length; i++)
            snapshot[i] = AtomicArrayUtil.getElement(this.infoArray, i);
        return snapshot;
    }

    private void tryPartialCallback(int written) {
        if (written < MIN_CHECKS) {
            this.failCallback();
            return;
        }

        if (this.accepted.get())
            return;

        var composed = IPInfoResolver.resolve(this.snapshotInfoArray());
        this.accept(composed);
    }

    private void tryComplete(int written, int fails) {
        if (this.accepted.get())
            return;

        if (written >= CHECKS) {
            var composed = IPInfoResolver.resolve(this.snapshotInfoArray());
            this.accept(composed);
            return;
        }

        if (written + fails >= this.orderedProviders.size()) {
            this.tryPartialCallback(written);
        }
    }

    private void retryOnFail(String addr) {
        int fails = FAILS_UPDATER.addAndGet(this, 1);
        int written = this.infoWrittenCnt;
        if (written + fails >= this.orderedProviders.size()) {
            this.tryPartialCallback(written);
            return;
        }

        if (this.accepted.get())
            return;

        int idx = CHECK_IDX_UPDATER.getAndAdd(this, 1);
        if (idx >= this.orderedProviders.size())
            return;

        var check = this.orderedProviders.get(idx);
        this.proxyCheck(addr, check);
    }

    public void compose(Consumer<IPInfo> consumer) {
        if (this.accepted.get()) {
            IPInfo result;
            while ((result = this.composedResult) == null)
                Thread.yield();

            consumer.accept(result == IPInfo.UNKNOWN ? null : result);
            return;
        }
        this.callbacks.add(consumer);
        //can (very unlikely) accepted=true be set here, without this callback being called?
    }

    private static final class ProviderStats {

        private static final double EMA_ALPHA = 0.25;
        private static final double INITIAL_LATENCY_MS = 200.0;
        private static final double LATENCY_WEIGHT_DIVISOR = 25.0;
        private static final long FAILURE_PENALTY_MS = 1_500L;
        private static final int MAX_FAILURE_PENALTY_STEPS = 5;
        private static final long FAILURE_DECAY_WINDOW_MS = 60_000L;

        private double emaLatencyMs = INITIAL_LATENCY_MS;
        private boolean hasSample;
        private int consecutiveFailures;
        private long lastFailureTimeMs;

        synchronized void recordSuccess(long latencyMs) {
            double clamped = Math.max(0L, latencyMs);
            if (!hasSample) {
                emaLatencyMs = clamped;
                hasSample = true;
            } else {
                emaLatencyMs = emaLatencyMs * (1.0 - EMA_ALPHA) + clamped * EMA_ALPHA;
            }
            consecutiveFailures = 0;
        }

        synchronized void recordFailure() {
            consecutiveFailures = Math.min(MAX_FAILURE_PENALTY_STEPS, consecutiveFailures + 1);
            lastFailureTimeMs = System.currentTimeMillis();
        }

        synchronized double priorityScore(ProxyCheck check) {
            int confidence = check.type() != null ? check.type().getInternalConfidence() : 0;
            double penaltyMs = 0.0;
            if (consecutiveFailures > 0) {
                long elapsedSinceFail = Math.max(0L, System.currentTimeMillis() - lastFailureTimeMs);
                double decay = Math.pow(0.5, (double) elapsedSinceFail / FAILURE_DECAY_WINDOW_MS);
                penaltyMs = consecutiveFailures * FAILURE_PENALTY_MS * decay;
            }
            double effectiveLatency = emaLatencyMs + penaltyMs;
            return confidence - (effectiveLatency / LATENCY_WEIGHT_DIVISOR);
        }
    }
}