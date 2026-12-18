package alix.common.antibot.algorithms.adaptive;

import alix.common.utils.AlixCache;
import alix.common.utils.other.throwable.AlixError;
import com.github.benmanes.caffeine.cache.Ticker;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Pure, scheduler-free core engine for adaptive anomaly detection + decision-tree traffic classification.
 * Decoupled from {@code AlixScheduler} and {@code GeoIPTracker} static initializers so it can run
 * deterministically in unit tests and offline simulations.
 */
public final class AdaptiveDetectorEngine {

    public record SourceDiagnosis(
            State effectiveState,
            TrafficClass trafficClass,
            int leafNodeId,
            String reason,
            double[] featuresSnapshot
    ) {
    }

    private static final int MAX_TRACKED_IPS = 100_000;
    private static final int MAX_TRACKED_SUBNETS = 50_000;

    private final LongSupplier clockMillis;
    private final Predicate<InetAddress> mappedIpCheck;
    private final DecisionTree decisionTree;
    private final Consumer<String> stateLogger;

    // Global detectors: ping surges do not panic GLOBAL_STATE unless truly extreme (>120/s),
    // whereas logins, empty closes, invalid packets, and firewall triggers react rapidly.
    private final VolumeAnomalyDetector globalJoins = new VolumeAnomalyDetector(0.02, 180, 0.5, 4, 8, 120, 12, 3.0, 10);
    private final VolumeAnomalyDetector globalLogins = new VolumeAnomalyDetector(0.02, 180, 0.5, 4, 8, 45, 6, 2.5, 10);
    private final VolumeAnomalyDetector globalEmpty = new VolumeAnomalyDetector(0.03, 120, 0.5, 4, 8, 30, 5, 2.5, 8);
    private final VolumeAnomalyDetector globalInvalid = new VolumeAnomalyDetector(0.02, 180, 0.5, 4, 8, 15, 4, 2.0, 5);
    private final VolumeAnomalyDetector globalFirewalled = new VolumeAnomalyDetector(0.05, 120, 0.5, 3, 6, 10, 3, 2.0, 5);

    private final LongAdder globalConnectionsCounter = new LongAdder();
    private final LongAdder globalLoginsCounter = new LongAdder();
    private final LongAdder globalEmptyCounter = new LongAdder();
    private final LongAdder globalInvalidCounter = new LongAdder();
    private final LongAdder globalFirewalledCounter = new LongAdder();

    private volatile State globalState = State.NORMAL;

    private final Map<InetAddress, SourceProfile> perIp;
    private final Map<Integer, SourceProfile> ipv4Subnet;
    private final Map<Long, SourceProfile> ipv6Prefix;

    public AdaptiveDetectorEngine(LongSupplier clockMillis,
                                  Predicate<InetAddress> mappedIpCheck,
                                  DecisionTree decisionTree,
                                  Consumer<String> stateLogger) {
        this.clockMillis = clockMillis;
        this.mappedIpCheck = mappedIpCheck;
        this.decisionTree = decisionTree;
        this.stateLogger = stateLogger;

        Ticker ticker = () -> clockMillis.getAsLong() * 1_000_000L;
        this.perIp = AlixCache.newBuilder()
                .ticker(ticker)
                .expireAfterAccess(15, TimeUnit.MINUTES)
                .maximumSize(MAX_TRACKED_IPS)
                .<InetAddress, SourceProfile>build()
                .asMap();
        this.ipv4Subnet = AlixCache.newBuilder()
                .ticker(ticker)
                .expireAfterAccess(15, TimeUnit.MINUTES)
                .maximumSize(MAX_TRACKED_SUBNETS)
                .<Integer, SourceProfile>build()
                .asMap();
        this.ipv6Prefix = AlixCache.newBuilder()
                .ticker(ticker)
                .expireAfterAccess(15, TimeUnit.MINUTES)
                .maximumSize(MAX_TRACKED_SUBNETS)
                .<Long, SourceProfile>build()
                .asMap();
    }

    public State tick() {
        State old = this.globalState;
        DescribedState current = tickGlobal0();
        State currentState = current.state();
        this.globalState = currentState;

        if (old != currentState && stateLogger != null) {
            if (currentState.isWorseThan(old)) {
                stateLogger.accept("Global state changed: " + old + " -> " + currentState + ". Reason: " + current.description());
            } else {
                stateLogger.accept("Global state is calming down: " + old + " -> " + currentState);
            }
        }
        return currentState;
    }

    private DescribedState tickGlobal0() {
        var j = new DescribedState(globalJoins.onBucket(globalConnectionsCounter.sumThenReset()), "Connection count");
        var l = new DescribedState(globalLogins.onBucket(globalLoginsCounter.sumThenReset()), "Login surge");
        var e = new DescribedState(globalEmpty.onBucket(globalEmptyCounter.sumThenReset()), "Empty connections");
        var in = new DescribedState(globalInvalid.onBucket(globalInvalidCounter.sumThenReset()), "Invalid packets");
        var fw = new DescribedState(globalFirewalled.onBucket(globalFirewalledCounter.sumThenReset()), "Firewall activity");
        return j.worst(l).worst(e).worst(in).worst(fw);
    }

    public State globalState() {
        return globalState;
    }

    public ConnectionVerdict onConnection(InetAddress addr, int synSuspicion) {
        long now = clockMillis.getAsLong();
        globalConnectionsCounter.increment();

        boolean mapped = mappedIpCheck.test(addr);
        int slot256 = hostSlot256(addr);

        SourceProfile ipProfile = perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now));
        SourceProfile subnetProfile = subnetProfileFor(addr, now);

        ipProfile.recordConnection(now, synSuspicion, mapped, slot256);
        subnetProfile.recordConnection(now, synSuspicion, mapped, slot256);

        double[] features = TrafficFeatures.scratch();
        TrafficFeatures.populate(features, ipProfile, subnetProfile, mapped, synSuspicion, globalState, now);

        return decide(features, mapped, ipProfile, subnetProfile, now).verdict();
    }

    public void onHandshake(InetAddress addr, int nextState) {
        if (addr == null) return;
        if (nextState != 1) return;

        long now = clockMillis.getAsLong();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordHandshakeStatus(now);
        subnetProfileFor(addr, now).recordHandshakeStatus(now);
    }

    public void onStatusRequest(InetAddress addr) {
        if (addr == null) return;
        long now = clockMillis.getAsLong();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordStatusRequest(now);
        subnetProfileFor(addr, now).recordStatusRequest(now);
    }

    public void onLoginStart(InetAddress addr, boolean knownAccount) {
        if (addr == null) return;
        long now = clockMillis.getAsLong();
        globalLoginsCounter.increment();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordLoginStart(now, knownAccount);
        subnetProfileFor(addr, now).recordLoginStart(now, knownAccount);
    }

    public void onEmptyClose(InetAddress addr) {
        globalEmptyCounter.increment();
        if (addr == null) return;
        long now = clockMillis.getAsLong();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordEmptyClose(now);
        subnetProfileFor(addr, now).recordEmptyClose(now);
    }

    public void onInvalidPacket(InetAddress addr) {
        globalInvalidCounter.increment();
        if (addr == null) return;
        long now = clockMillis.getAsLong();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordInvalidPacket(now);
        subnetProfileFor(addr, now).recordInvalidPacket(now);
    }

    public void onFirewall(InetAddress addr) {
        globalFirewalledCounter.increment();
        if (addr == null) return;
        long now = clockMillis.getAsLong();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordFirewall(now);
        subnetProfileFor(addr, now).recordFirewall(now);
    }

    public void onVerified(InetAddress addr) {
        if (addr == null) return;
        long now = clockMillis.getAsLong();
        perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now)).recordVerified(now);
        subnetProfileFor(addr, now).recordVerified(now);
    }

    public State sourceState(InetAddress addr) {
        return diagnose(addr).effectiveState();
    }

    public SourceDiagnosis diagnose(InetAddress addr) {
        long now = clockMillis.getAsLong();
        boolean mapped = mappedIpCheck.test(addr);
        SourceProfile ipProfile = perIp.get(addr);
        SourceProfile subnetProfile = getSubnetProfile(addr);

        double[] snapshot = new double[TrafficFeatures.COUNT];
        if (ipProfile != null && subnetProfile != null) {
            TrafficFeatures.populate(snapshot, ipProfile, subnetProfile, mapped, -1, globalState, now);
        } else {
            if (ipProfile != null) {
                ipProfile.fillIpFeatures(snapshot, mapped, -1, now);
            } else {
                snapshot[TrafficFeatures.IS_MAPPED] = mapped ? 1.0 : 0.0;
                snapshot[TrafficFeatures.SYN_SUSPICION] = -1.0;
            }
            if (subnetProfile != null) {
                subnetProfile.fillSubnetFeatures(snapshot, now);
            }
            snapshot[TrafficFeatures.GLOBAL_PRESSURE] = globalState.ordinal();
        }

        DecisionOutcome outcome = decide(snapshot, mapped, ipProfile, subnetProfile, now);
        return new SourceDiagnosis(outcome.effectiveState(), outcome.trafficClass(), outcome.leafNodeId(), outcome.reason(), snapshot);
    }

    public void resetIp(InetAddress addr) {
        if (addr != null) {
            perIp.remove(addr);
        }
    }

    /**
     * Exposes raw feature extraction without mutating profiles, used for offline dataset generation
     * and diagnostics.
     */
    public double[] extractFeatures(InetAddress addr, int synSuspicion) {
        long now = clockMillis.getAsLong();
        boolean mapped = mappedIpCheck.test(addr);
        SourceProfile ipProfile = perIp.computeIfAbsent(addr, a -> new SourceProfile(false, now));
        SourceProfile subnetProfile = subnetProfileFor(addr, now);
        double[] out = new double[TrafficFeatures.COUNT];
        TrafficFeatures.populate(out, ipProfile, subnetProfile, mapped, synSuspicion, globalState, now);
        return out;
    }

    private record DecisionOutcome(ConnectionVerdict verdict, State effectiveState, TrafficClass trafficClass,
                                   int leafNodeId, String reason) {
    }

    private DecisionOutcome decide(double[] features,
                                   boolean mapped,
                                   SourceProfile ipProfile,
                                   SourceProfile subnetProfile,
                                   long now) {
        double ipBurst = features[TrafficFeatures.IP_BURST_4S];
        double ipRate = features[TrafficFeatures.IP_RATE_PER_SEC];
        double ipEmptyRatio = features[TrafficFeatures.IP_EMPTY_RATIO];
        double ipStatusRatio = features[TrafficFeatures.IP_STATUS_RATIO];
        double ipInvalidRatio = features[TrafficFeatures.IP_INVALID_RATIO];
        double subnetRate = features[TrafficFeatures.SUBNET_RATE_PER_SEC];
        double subnetEmptyRatio = features[TrafficFeatures.SUBNET_EMPTY_RATIO];
        double subnetStatusRatio = features[TrafficFeatures.SUBNET_STATUS_RATIO];
        double subnetInvalidOrFwRatio = features[TrafficFeatures.SUBNET_INVALID_OR_FW_RATIO];
        double subnetMappedRatio = features[TrafficFeatures.SUBNET_MAPPED_RATIO];
        double subnetActiveIps = features[TrafficFeatures.SUBNET_ACTIVE_IPS];

        // 1. Hard DoS safety ceiling (unconditional protection against extreme raw socket floods)
        if (ipInvalidRatio >= 0.45 && ipBurst >= 6.0) {
            return new DecisionOutcome(ConnectionVerdict.RATE_LIMITED, State.ATTACK,
                    TrafficClass.ATTACK_INVALID_FLOOD, -1, "Hard invalid packet flood guardrail");
        }
        if (ipBurst > 60.0 || ipRate > 35.0) {
            return new DecisionOutcome(ConnectionVerdict.RATE_LIMITED, State.ATTACK,
                    ipStatusRatio >= 0.50 ? TrafficClass.ATTACK_PING_FLOOD : TrafficClass.ATTACK_LOGIN_FLOOD,
                    -2, "Hard per-IP connection rate ceiling");
        }

        // 2. Decision Tree classification
        DecisionTree.Classification c = decisionTree.classifyDetailed(features);
        TrafficClass trafficClass = c.trafficClass();

        // 3a. Guard against false-positive subnet blocks on calm, clean CGNAT / mobile carrier pools
        if (trafficClass == TrafficClass.ATTACK_SUBNET_BOTNET
                && subnetRate < 2.5
                && subnetEmptyRatio < 0.15
                && subnetInvalidOrFwRatio < 0.05
                && globalState == State.NORMAL) {
            return new DecisionOutcome(ConnectionVerdict.ALLOWED, State.NORMAL,
                    TrafficClass.BENIGN_NAT_CGNAT, c.leafNodeId(), "Clean low-rate subnet exempted during calm global state");
        }

        // 3b. Adversarial guard against distributed /24 login botnets mixing decoy status pings
        if (trafficClass.isBenign()
                && !mapped
                && subnetActiveIps >= 20.0
                && subnetRate >= 6.0
                && subnetMappedRatio < 0.05
                && subnetStatusRatio < 0.35
                && ipStatusRatio < 0.50) {
            trafficClass = TrafficClass.ATTACK_SUBNET_BOTNET;
        }

        // 3c. Known registered IP protection: never block a clean mapped player due to subnet neighbors
        if (mapped && trafficClass == TrafficClass.ATTACK_SUBNET_BOTNET
                && ipInvalidRatio < 0.25 && ipEmptyRatio < 0.40 && ipBurst <= 20.0) {
            return new DecisionOutcome(ConnectionVerdict.ALLOWED, State.NORMAL,
                    TrafficClass.BENIGN_NAT_CGNAT, c.leafNodeId(), "Mapped IP exempted from subnet throttle");
        }

        if (trafficClass.isBenign()) {
            return new DecisionOutcome(ConnectionVerdict.ALLOWED, State.NORMAL,
                    trafficClass, c.leafNodeId(), c.reason());
        }

        if (trafficClass == TrafficClass.SUSPICIOUS_RATE_LIMIT) {
            boolean subnetTriggered = features[TrafficFeatures.SUBNET_RATE_PER_SEC] > 4.0 && ipBurst <= 6.0;
            boolean acquired;
            if (subnetTriggered && subnetProfile != null) {
                acquired = subnetProfile.tryAcquireToken(now, 12.0, 4.0);
            } else if (ipProfile != null) {
                acquired = ipProfile.tryAcquireToken(now, 5.0, 2.0);
            } else {
                acquired = true;
            }
            return new DecisionOutcome(
                    acquired ? ConnectionVerdict.ALLOWED : ConnectionVerdict.RATE_LIMITED,
                    State.ELEVATED, trafficClass, c.leafNodeId(), c.reason()
            );
        }

        // ATTACK_* classes
        if (trafficClass == TrafficClass.ATTACK_SUBNET_BOTNET && subnetProfile != null) {
            boolean acquired = subnetProfile.tryAcquireToken(now, 6.0, 1.5);
            return new DecisionOutcome(
                    acquired ? ConnectionVerdict.ALLOWED : ConnectionVerdict.RATE_LIMITED,
                    State.ATTACK, trafficClass, c.leafNodeId(), c.reason()
            );
        }

        if (trafficClass == TrafficClass.ATTACK_PING_FLOOD && ipProfile != null
                && ipEmptyRatio < 0.20 && ipInvalidRatio < 0.10) {
            boolean acquired = ipProfile.tryAcquireToken(now, 10.0, 3.0);
            return new DecisionOutcome(
                    acquired ? ConnectionVerdict.ALLOWED : ConnectionVerdict.RATE_LIMITED,
                    State.ATTACK, trafficClass, c.leafNodeId(), c.reason()
            );
        }

        return new DecisionOutcome(ConnectionVerdict.RATE_LIMITED, State.ATTACK,
                trafficClass, c.leafNodeId(), c.reason());
    }

    private static int normalizeSynSuspicion(int weight, int explicitSynSuspicion) {
        if (explicitSynSuspicion >= 0) {
            return explicitSynSuspicion;
        }
        // Preserve compatibility with legacy 2-arg onConnection(addr, weight):
        // weight==1 could be either "no SYN available" or "benign SYN", so treat as neutral (-1).
        if (weight <= 1) {
            return -1;
        }
        return Math.min(200, (weight - 1) * 75);
    }

    private SourceProfile subnetProfileFor(InetAddress addr, long now) {
        if (addr instanceof Inet4Address v4) {
            return ipv4Subnet.computeIfAbsent(ipv4SubnetKey(v4), k -> new SourceProfile(true, now));
        }
        if (addr instanceof Inet6Address v6) {
            return ipv6Prefix.computeIfAbsent(ipv6PrefixKey(v6), k -> new SourceProfile(true, now));
        }
        throw new AlixError("Unsupported address type: " + addr);
    }

    private SourceProfile getSubnetProfile(InetAddress addr) {
        if (addr instanceof Inet4Address v4) {
            return ipv4Subnet.get(ipv4SubnetKey(v4));
        }
        if (addr instanceof Inet6Address v6) {
            return ipv6Prefix.get(ipv6PrefixKey(v6));
        }
        throw new AlixError("Unsupported address type: " + addr);
    }

    private static int hostSlot256(InetAddress addr) {
        if (addr instanceof Inet4Address v4) {
            return v4.getAddress()[3] & 0xFF;
        }
        if (addr instanceof Inet6Address v6) {
            byte[] b = v6.getAddress();
            long lo = 0;
            for (int i = 8; i < 16; i++) {
                lo = (lo << 8) | (b[i] & 0xFFL);
            }
            int h = Long.hashCode(lo);
            return (h ^ (h >>> 16)) & 0xFF;
        }
        return 0;
    }

    private static int ipv4SubnetKey(Inet4Address addr) {
        byte[] b = addr.getAddress();
        return ((b[0] & 0xFF) << 16) | ((b[1] & 0xFF) << 8) | (b[2] & 0xFF);
    }

    private static long ipv6PrefixKey(Inet6Address addr) {
        byte[] b = addr.getAddress();
        long prefix = 0;
        for (int i = 0; i < 8; i++) prefix = (prefix << 8) | (b[i] & 0xFF);
        return prefix;
    }
}
