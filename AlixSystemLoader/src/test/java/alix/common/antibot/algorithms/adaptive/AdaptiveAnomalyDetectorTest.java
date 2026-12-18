package alix.common.antibot.algorithms.adaptive;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class AdaptiveAnomalyDetectorTest {

    private static InetAddress ipv4(int a, int b, int c, int d) {
        try {
            return InetAddress.getByAddress(new byte[]{(byte) a, (byte) b, (byte) c, (byte) d});
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }

    private static AdaptiveDetectorEngine newEngine(AtomicLong clock, Set<InetAddress> mapped) {
        return new AdaptiveDetectorEngine(clock::get, mapped::contains, TrafficDecisionTree.defaultTree(), null);
    }

    @Test
    void ordinaryPlayerNeverBlocked() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);
        InetAddress player = ipv4(198, 51, 100, 10);

        for (int i = 0; i < 20; i++) {
            ConnectionVerdict v = engine.onConnection(player, 0);
            assertEquals(ConnectionVerdict.ALLOWED, v, "Ordinary player blocked at connection #" + i);
            engine.onHandshake(player, 2);
            engine.onLoginStart(player, i > 0);
            if (i == 0) {
                engine.onVerified(player);
                mapped.add(player);
            }
            clock.addAndGet(15_000L);
            engine.tick();
        }
        assertEquals(State.NORMAL, engine.sourceState(player));
    }

    @Test
    void multiEntryServerListPingsNeverFalsePositive() {
        int[] synModes = {-1, 0, 80}; // ProxyProtocol (-1), Windows (0), and WireGuard VPN (80)
        for (int syn : synModes) {
            AtomicLong clock = new AtomicLong(1_000_000L);
            Set<InetAddress> mapped = new HashSet<>();
            AdaptiveDetectorEngine engine = newEngine(clock, mapped);
            InetAddress player = ipv4(203, 0, 113, 25);

            // Player saved the server 10 times in their server list and refreshes 3 times
            for (int refresh = 0; refresh < 3; refresh++) {
                // Simulate 10 simultaneous TCP connects arriving before StatusRequest completes
                for (int entry = 0; entry < 10; entry++) {
                    ConnectionVerdict v = engine.onConnection(player, syn);
                    assertEquals(ConnectionVerdict.ALLOWED, v,
                            "Multi-entry pinger blocked (syn=" + syn + ", refresh=" + refresh + ", entry=" + entry + ")");
                    clock.addAndGet(15L);
                }
                clock.addAndGet(40L);
                for (int entry = 0; entry < 10; entry++) {
                    engine.onHandshake(player, 1);
                    engine.onStatusRequest(player);
                }
                clock.addAndGet(1_500L);
                engine.tick();
            }
            assertNotEquals(State.ATTACK, engine.sourceState(player),
                    "Multi-entry pinger falsely flagged as ATTACK for syn=" + syn);
        }
    }

    @Test
    void singleIpNatAndCgnatMultiplePlayersAllowed() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);
        InetAddress natIp = ipv4(100, 64, 10, 5);

        // 15 players behind one school/CGNAT IP: 6 already mapped, 9 new joining over ~35s
        for (int p = 0; p < 15; p++) {
            boolean isKnown = p < 6;
            if (isKnown) mapped.add(natIp);

            // Optional 2-entry ping
            for (int e = 0; e < 2; e++) {
                assertEquals(ConnectionVerdict.ALLOWED, engine.onConnection(natIp, 0));
                engine.onHandshake(natIp, 1);
                engine.onStatusRequest(natIp);
                clock.addAndGet(30L);
            }

            assertEquals(ConnectionVerdict.ALLOWED, engine.onConnection(natIp, 0),
                    "NAT player #" + p + " blocked");
            engine.onHandshake(natIp, 2);
            engine.onLoginStart(natIp, isKnown);
            engine.onVerified(natIp);

            clock.addAndGet(2_200L);
            engine.tick();
        }
    }

    @Test
    void cgnatSubnetCalmAndMappedNeighborExemptFromAttackNeighbor() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);

        InetAddress mappedNeighbor = ipv4(172, 16, 40, 200);
        mapped.add(mappedNeighbor);

        // 28 distinct unmapped mobile CGNAT users in /24 joining calmly at ~1/sec
        for (int i = 1; i <= 28; i++) {
            InetAddress user = ipv4(172, 16, 40, i);
            assertEquals(ConnectionVerdict.ALLOWED, engine.onConnection(user, 0),
                    "Calm CGNAT user #" + i + " falsely blocked");
            engine.onHandshake(user, 2);
            engine.onLoginStart(user, false);
            clock.addAndGet(1_000L);
            engine.tick();
        }

        // Now suppose 40 rogue bots on that same /24 start flooding empty closes
        for (int i = 1; i <= 120; i++) {
            InetAddress bot = ipv4(172, 16, 40, 10 + (i % 50));
            engine.onConnection(bot, 110);
            engine.onEmptyClose(bot);
            clock.addAndGet(30L);
            if (i % 20 == 0) engine.tick();
        }

        // Mapped neighbor in that same /24 must remain ALLOWED
        assertEquals(ConnectionVerdict.ALLOWED, engine.onConnection(mappedNeighbor, 0));
    }

    @Test
    void emptyTcpFloodDetectedQuicklyAndRecoversAfterIdle() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);
        InetAddress attacker = ipv4(45, 155, 205, 99);

        int blocked = 0;
        for (int i = 0; i < 30; i++) {
            ConnectionVerdict v = engine.onConnection(attacker, 110);
            if (v != ConnectionVerdict.ALLOWED) {
                blocked++;
            }
            engine.onEmptyClose(attacker);
            clock.addAndGet(100L);
        }

        assertTrue(blocked >= 15, "Expected empty TCP flood to block quickly, blocked=" + blocked);
        assertEquals(State.ATTACK, engine.sourceState(attacker));

        // After 4 minutes of total silence, exponential decay restores IP cleanly without permanent lockout
        clock.addAndGet(240_000L);
        engine.tick();
        assertEquals(ConnectionVerdict.ALLOWED, engine.onConnection(attacker, 0));
        assertEquals(State.NORMAL, engine.sourceState(attacker));
    }

    @Test
    void loginFloodDetectedBothWithAndWithoutSynTelemetry() {
        for (int syn : new int[]{120, -1}) {
            AtomicLong clock = new AtomicLong(1_000_000L);
            Set<InetAddress> mapped = new HashSet<>();
            AdaptiveDetectorEngine engine = newEngine(clock, mapped);
            InetAddress attacker = ipv4(91, 210, 100, 42);

            int blocked = 0;
            for (int i = 0; i < 35; i++) {
                ConnectionVerdict v = engine.onConnection(attacker, syn);
                if (v != ConnectionVerdict.ALLOWED) {
                    blocked++;
                }
                engine.onHandshake(attacker, 2);
                engine.onLoginStart(attacker, false);
                clock.addAndGet(50L);
            }
            assertTrue(blocked >= 10, "Expected login flood to be rate-limited (syn=" + syn + "), blocked=" + blocked);
        }
    }

    @Test
    void pingDoSFloodThrottledAboveReasonableServerListSize() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);
        InetAddress pinger = ipv4(185, 220, 101, 15);

        int blocked = 0;
        for (int i = 0; i < 70; i++) {
            ConnectionVerdict v = engine.onConnection(pinger, 60);
            if (v != ConnectionVerdict.ALLOWED) {
                blocked++;
            }
            engine.onHandshake(pinger, 1);
            engine.onStatusRequest(pinger);
            clock.addAndGet(25L);
        }
        assertTrue(blocked >= 10, "Expected massive 70-ping/1.75s DoS flood to be throttled, blocked=" + blocked);
    }

    @Test
    void invalidPacketFloodBlockedPromptly() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);
        InetAddress scanner = ipv4(192, 0, 2, 77);

        int blocked = 0;
        for (int i = 0; i < 15; i++) {
            ConnectionVerdict v = engine.onConnection(scanner, -1);
            if (v != ConnectionVerdict.ALLOWED) {
                blocked++;
            }
            engine.onInvalidPacket(scanner);
            clock.addAndGet(100L);
        }
        assertTrue(blocked >= 5, "Expected invalid packet flood to block promptly, blocked=" + blocked);
    }

    @Test
    void distributedSubnetBotnetDetectedEvenWithDecoyPings() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        Set<InetAddress> mapped = new HashSet<>();
        AdaptiveDetectorEngine engine = newEngine(clock, mapped);

        // Decoy status pings on the /24 before attack starts
        for (int p = 1; p <= 3; p++) {
            InetAddress decoy = ipv4(198, 18, 5, p);
            engine.onConnection(decoy, 70);
            engine.onHandshake(decoy, 1);
            engine.onStatusRequest(decoy);
        }

        int blocked = 0;
        for (int i = 0; i < 160; i++) {
            InetAddress bot = ipv4(198, 18, 5, 10 + (i % 70));
            ConnectionVerdict v = engine.onConnection(bot, -1);
            if (v != ConnectionVerdict.ALLOWED) {
                blocked++;
            }
            engine.onHandshake(bot, 2);
            engine.onLoginStart(bot, false);
            clock.addAndGet(30L);
            if (i % 30 == 0) engine.tick();
        }
        assertTrue(blocked >= 50, "Expected distributed /24 botnet to be throttled even with decoy pings, blocked=" + blocked);
    }

    @Test
    void volumeAnomalyDetectorHandlesColdStartAndSilentDecay() {
        VolumeAnomalyDetector detector = new VolumeAnomalyDetector(0.05, 60, 0.5, 4, 8, 30, 4.0, 2.0, 5);

        // First bucket with small burst must not freeze baseline at 0
        assertEquals(State.NORMAL, detector.onBucket(5));
        assertTrue(detector.baseline() > 0.0);

        // Heavy spike pushes into ATTACK
        for (int i = 0; i < 5; i++) {
            detector.onBucket(50);
        }
        assertEquals(State.ATTACK, detector.state());

        // Silent idle period decays CUSUM completely back to NORMAL
        detector.advanceSilentBuckets(60);
        assertEquals(State.NORMAL, detector.state());
        assertEquals(0.0, detector.cusum(), 1e-6);
    }

    @Test
    void defaultDecisionTreeAndCartTrainerAchieveLowFprAndHighTpr() {
        List<TrafficDatasetGenerator.Sample> freshEval = TrafficDatasetGenerator.generate(777L, 120);
        CartTrainer.Metrics defaultMetrics = CartTrainer.evaluate(TrafficDecisionTree.defaultTree(), freshEval);

        assertTrue(defaultMetrics.benignFalsePositiveRate() < 0.01,
                "Expected <1% benign FPR for default tree, got " + defaultMetrics.benignFalsePositiveRate());
        assertTrue(defaultMetrics.attackDetectionRate() > 0.94,
                "Expected >94% attack detection rate for default tree, got " + defaultMetrics.attackDetectionRate());

        CartTrainer trainer = new CartTrainer(7, 15, 1e-4);
        List<TrafficDatasetGenerator.Sample> trainData = TrafficDatasetGenerator.generate(123L, 120);
        DecisionTree trained = trainer.train(trainData);
        CartTrainer.Metrics trainedMetrics = CartTrainer.evaluate(trained, freshEval);

        assertTrue(trainedMetrics.benignFalsePositiveRate() < 0.01);
        assertTrue(trainedMetrics.attackDetectionRate() > 0.94);
    }
}