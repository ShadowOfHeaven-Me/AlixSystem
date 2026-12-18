package alix.common.antibot.algorithms.adaptive;

import alix.common.connection.filters.GeoIPTracker;
import alix.common.logger.LoggerAdapter;
import alix.common.scheduler.AlixScheduler;

import java.net.InetAddress;
import java.util.concurrent.TimeUnit;

public final class AdaptiveAnomalyDetector {

    private static final LoggerAdapter LOGGER = LoggerAdapter.from("§c[AlixAdaptiveAnomalyDetector] §7");

    private static final AdaptiveDetectorEngine ENGINE = new AdaptiveDetectorEngine(
            System::currentTimeMillis,
            GeoIPTracker::isMapped,
            TrafficDecisionTree.defaultTree(),
            LOGGER::info
    );

    public static volatile State GLOBAL_STATE = State.NORMAL;

    static {
        AlixScheduler.repeatAsync(AdaptiveAnomalyDetector::tick, 1, TimeUnit.SECONDS);
    }

    public static void tick() {
        GLOBAL_STATE = ENGINE.tick();
    }

    public static void onInvalidPacket(InetAddress addr) {
        ENGINE.onInvalidPacket(addr);
    }

    public static void onFirewall(InetAddress addr) {
        ENGINE.onFirewall(addr);
    }

    public static ConnectionVerdict onConnection(InetAddress addr, int synSuspicion) {
        return ENGINE.onConnection(addr, synSuspicion);
    }

    public static void onHandshake(InetAddress addr, int nextState) {
        ENGINE.onHandshake(addr, nextState);
    }

    public static void onStatusRequest(InetAddress addr) {
        ENGINE.onStatusRequest(addr);
    }

    public static void onLoginStart(InetAddress addr, boolean knownAccount) {
        ENGINE.onLoginStart(addr, knownAccount);
    }

    public static void onEmptyClose(InetAddress addr) {
        ENGINE.onEmptyClose(addr);
    }

    public static void onVerified(InetAddress addr) {
        ENGINE.onVerified(addr);
    }

    public static State sourceState(InetAddress addr) {
        return ENGINE.sourceState(addr);
    }

    public static AdaptiveDetectorEngine.SourceDiagnosis diagnose(InetAddress addr) {
        return ENGINE.diagnose(addr);
    }

    public static void resetIp(InetAddress addr) {
        ENGINE.resetIp(addr);
    }
}