package alix.common.antibot.algorithms.adaptive;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static alix.common.antibot.algorithms.adaptive.SourceMetrics.newPerIpMetrics;
import static alix.common.antibot.algorithms.adaptive.SourceMetrics.newSubnetMetrics;

/**
 * Standalone main()-driven driver sanity-checking both the updated {@link AdaptiveDetectorEngine}
 * + {@link TrafficDecisionTree} behavioral classifier and the {@link SourceMetrics} buckets.
 */
public final class TesterAdaptiveAnomalyDetector {

    public static void main(String[] args) throws UnknownHostException {
        System.out.println("=== AdaptiveDetectorEngine: Multi-entry server list pings (10 entries x 3 refreshes) ===");
        testServerListPings();

        System.out.println("\n=== AdaptiveDetectorEngine: NAT / CGNAT subnet with mapped & unmapped players ===");
        testCgnatSubnet();

        System.out.println("\n=== AdaptiveDetectorEngine: Single-IP empty TCP flood ===");
        testEmptyFlood();

        System.out.println("\n=== Legacy SourceMetrics bucket checks ===");
        benignPerIpTraffic();
        benignSubnetBurst();
        maliciousPerIpFlood(1);
        maliciousPerIpFlood(3);
    }

    private static void testServerListPings() throws UnknownHostException {
        AtomicLong clock = new AtomicLong(1_000_000L);
        AdaptiveDetectorEngine engine = new AdaptiveDetectorEngine(
                clock::get, addr -> false, TrafficDecisionTree.defaultTree(), null);
        InetAddress pinger = InetAddress.getByName("203.0.113.10");

        int blocked = 0;
        for (int refresh = 0; refresh < 3; refresh++) {
            for (int e = 0; e < 10; e++) {
                if (engine.onConnection(pinger, 0) != ConnectionVerdict.ALLOWED) blocked++;
                clock.addAndGet(15L);
            }
            clock.addAndGet(40L);
            for (int e = 0; e < 10; e++) {
                engine.onHandshake(pinger, 1);
                engine.onStatusRequest(pinger);
            }
            clock.addAndGet(1_500L);
        }
        var diag = engine.diagnose(pinger);
        System.out.println("  blocked=" + blocked + "/30, diagnosis=" + diag.trafficClass() + " (" + diag.reason() + ")");
    }

    private static void testCgnatSubnet() throws UnknownHostException {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = new AdaptiveDetectorEngine(
                clock::get, mapped::contains, TrafficDecisionTree.defaultTree(), null);

        int blocked = 0;
        for (int i = 1; i <= 25; i++) {
            InetAddress ip = InetAddress.getByAddress(new byte[]{(byte) 100, 64, 1, (byte) i});
            if (i <= 10) mapped.add(ip);
            if (engine.onConnection(ip, 0) != ConnectionVerdict.ALLOWED) blocked++;
            engine.onHandshake(ip, 2);
            engine.onLoginStart(ip, i <= 10);
            clock.addAndGet(300L);
        }
        var diag = engine.diagnose(InetAddress.getByAddress(new byte[]{(byte) 100, 64, 1, 20}));
        System.out.println("  blocked=" + blocked + "/25, diagnosis=" + diag.trafficClass() + " (" + diag.reason() + ")");
    }

    private static void testEmptyFlood() throws UnknownHostException {
        AtomicLong clock = new AtomicLong(1_000_000L);
        AdaptiveDetectorEngine engine = new AdaptiveDetectorEngine(
                clock::get, addr -> false, TrafficDecisionTree.defaultTree(), null);
        InetAddress bot = InetAddress.getByName("198.51.100.77");

        int blocked = 0;
        for (int i = 0; i < 30; i++) {
            if (engine.onConnection(bot, 110) != ConnectionVerdict.ALLOWED) blocked++;
            engine.onEmptyClose(bot);
            clock.addAndGet(100L);
        }
        var diag = engine.diagnose(bot);
        System.out.println("  blocked=" + blocked + "/30, diagnosis=" + diag.trafficClass() + " (" + diag.reason() + ")");
    }

    private static void benignPerIpTraffic() {
        Random random = new Random(1);
        for (int ip = 0; ip < 5; ip++) {
            SourceMetrics<InetAddress> metrics = newPerIpMetrics();
            State worst = State.NORMAL;
            for (int bucket = 0; bucket < 40; bucket++) {
                long count = random.nextInt(12) == 0 ? 1 : 0;
                State s = metrics.forceBucketForTest(count, 0);
                worst = worst.worst(s);
            }
            System.out.println("  IP #" + ip + " worst state over 40 buckets: " + worst);
        }
    }

    private static void benignSubnetBurst() {
        SourceMetrics<Integer> subnet = newSubnetMetrics();
        State worst = State.NORMAL;
        int[] joinsPerBucket = {5, 15, 30, 40, 25, 15, 8, 4, 2, 1, 1, 1, 0, 0, 0};
        for (int count : joinsPerBucket) {
            State s = subnet.forceBucketForTest(count, 0);
            worst = worst.worst(s);
        }
        System.out.println("  Subnet burst worst state: " + worst);
    }

    private static void maliciousPerIpFlood(int weight) {
        SourceMetrics<InetAddress> metrics = newPerIpMetrics();
        int connectionsPerBucket = 6;
        for (int bucket = 0; bucket < 10; bucket++) {
            long weightedCount = (long) connectionsPerBucket * weight;
            State s = metrics.forceBucketForTest(weightedCount, 0);
            if (s == State.ATTACK) {
                System.out.println("  weight=" + weight + " tripped ATTACK after " + (bucket + 1) + " buckets");
                return;
            }
        }
        System.out.println("  weight=" + weight + " never reached ATTACK within 10 buckets");
    }
}
