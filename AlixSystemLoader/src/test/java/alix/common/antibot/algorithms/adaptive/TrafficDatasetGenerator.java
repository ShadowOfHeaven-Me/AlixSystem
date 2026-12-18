package alix.common.antibot.algorithms.adaptive;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates labeled behavioral feature vectors by simulating realistic Minecraft connection
 * trajectories directly through {@link SourceProfile} and {@link TrafficFeatures}.
 *
 * Includes hard edge cases so the learned CART decision tree never takes fragile shortcuts:
 * - Unmapped roommate / school / mobile CGNAT bursts (0% mapped IPs)
 * - Multi-entry server list refreshes (2..12 entries, both before and after StatusRequests complete)
 * - Mixed-reputation /24s where an attacker shares a subnet with a legitimate mapped player
 * - Both Epoll SYN-enabled and SYN-unavailable (-1, Windows/NIO/ProxyProtocol) environments
 */
public final class TrafficDatasetGenerator {

    public record Sample(double[] features, TrafficClass label) {
    }

    private TrafficDatasetGenerator() {
    }

    public static List<Sample> generate(long seed, int trajectoriesPerScenario) {
        Random rng = new Random(seed);
        List<Sample> out = new ArrayList<>(trajectoriesPerScenario * 48);

        for (int i = 0; i < trajectoriesPerScenario; i++) {
            simOrdinaryPlayer(rng, out);
            simMultiEntryServerPinger(rng, out);
            simSingleIpNatCgnat(rng, out);
            simSubnetNatCgnat(rng, out);
            simMildBurstSuspicious(rng, out);
            simEmptyTcpFlood(rng, out);
            simLoginFlood(rng, out);
            simPingDoSFlood(rng, out);
            simInvalidPacketFlood(rng, out);
            simDistributedSubnetBotnet(rng, out);
        }
        return out;
    }

    public static void writeCsv(List<Sample> samples, Path path) throws IOException {
        Files.createDirectories(path.getParent());
        try (BufferedWriter w = Files.newBufferedWriter(path)) {
            w.write(TrafficFeatures.csvHeader());
            w.newLine();
            for (Sample s : samples) {
                w.write(TrafficFeatures.toCsvRow(s.features(), s.label()));
                w.newLine();
            }
        }
    }

    private static void simOrdinaryPlayer(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        boolean mapped = rng.nextDouble() < 0.50;
        boolean hasSyn = rng.nextDouble() < 0.70;
        int baseSyn = hasSyn ? (rng.nextDouble() < 0.85 ? pickBenignSyn(rng) : (50 + rng.nextInt(25))) : -1;
        State global = pickBenignGlobalState(rng);
        int slot = rng.nextInt(256);

        int steps = 2 + rng.nextInt(5);
        for (int s = 0; s < steps; s++) {
            int syn = hasSyn ? clampSyn(baseSyn + rng.nextInt(11) - 5) : -1;
            ip.recordConnection(now, syn, mapped, slot);
            sn.recordConnection(now, syn, mapped, slot);
            out.add(snapshot(ip, sn, mapped, syn, global, now, TrafficClass.BENIGN_NORMAL));

            if (rng.nextDouble() < 0.08) {
                ip.recordEmptyClose(now + 100);
                sn.recordEmptyClose(now + 100);
            } else if (rng.nextDouble() < 0.35) {
                ip.recordStatusRequest(now + 35);
                sn.recordStatusRequest(now + 35);
            } else {
                ip.recordLoginStart(now + 40, mapped);
                sn.recordLoginStart(now + 40, mapped);
                if (rng.nextDouble() < 0.50) {
                    ip.recordVerified(now + 2500);
                    sn.recordVerified(now + 2500);
                }
            }
            now += (rng.nextDouble() < 0.25) ? (300 + rng.nextInt(900)) : (1500 + rng.nextInt(15_000));
        }
    }

    private static void simMultiEntryServerPinger(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        boolean mapped = rng.nextDouble() < 0.35;
        boolean hasSyn = rng.nextDouble() < 0.70;
        int baseSyn = hasSyn ? (rng.nextDouble() < 0.80 ? pickBenignSyn(rng) : (45 + rng.nextInt(45))) : -1;
        State global = pickBenignGlobalState(rng);
        int slot = rng.nextInt(256);

        // Players legally having 2..12 server entries for the same server and refreshing 1..3 times
        int serverEntries = 2 + rng.nextInt(11);
        int refreshes = 1 + rng.nextInt(3);

        for (int r = 0; r < refreshes; r++) {
            long rtt = 20 + rng.nextInt(60);
            for (int e = 0; e < serverEntries; e++) {
                long connTime = now + e * (12L + rng.nextInt(25));
                int syn = hasSyn ? clampSyn(baseSyn + rng.nextInt(7) - 3) : -1;
                ip.recordConnection(connTime, syn, mapped, slot);
                sn.recordConnection(connTime, syn, mapped, slot);
                out.add(snapshot(ip, sn, mapped, syn, global, connTime, TrafficClass.BENIGN_PINGER));

                if (e >= 1 && rtt < 65) {
                    ip.recordStatusRequest(connTime);
                    sn.recordStatusRequest(connTime);
                }
            }
            long completeTime = now + serverEntries * 20L + rtt;
            for (int e = 0; e < serverEntries; e++) {
                ip.recordStatusRequest(completeTime);
                sn.recordStatusRequest(completeTime);
            }
            now = completeTime + 1100 + rng.nextInt(2200);
        }
    }

    private static void simSingleIpNatCgnat(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        int slot = rng.nextInt(256);
        boolean coldUnmappedGroup = rng.nextDouble() < 0.35; // roommates / new school / cybercafe
        int players = coldUnmappedGroup ? (2 + rng.nextInt(6)) : (5 + rng.nextInt(18));
        State global = pickBenignGlobalState(rng);

        boolean noPingsAtAll = coldUnmappedGroup && rng.nextDouble() < 0.65;
        for (int p = 0; p < players; p++) {
            boolean mapped = !coldUnmappedGroup && rng.nextDouble() < 0.55;
            boolean hasSyn = rng.nextDouble() < 0.70;
            int syn = hasSyn ? pickBenignSyn(rng) : -1;

            if (!noPingsAtAll && rng.nextDouble() < 0.60) {
                int entries = 1 + rng.nextInt(3);
                for (int e = 0; e < entries; e++) {
                    ip.recordConnection(now, syn, mapped, slot);
                    sn.recordConnection(now, syn, mapped, slot);
                    out.add(snapshot(ip, sn, mapped, syn, global, now, TrafficClass.BENIGN_NAT_CGNAT));
                    ip.recordStatusRequest(now + 30);
                    sn.recordStatusRequest(now + 30);
                    now += 40;
                }
            }

            ip.recordConnection(now, syn, mapped, slot);
            sn.recordConnection(now, syn, mapped, slot);
            out.add(snapshot(ip, sn, mapped, syn, global, now, TrafficClass.BENIGN_NAT_CGNAT));
            ip.recordLoginStart(now + 40, mapped);
            sn.recordLoginStart(now + 40, mapped);
            if (!coldUnmappedGroup && (mapped || rng.nextDouble() < 0.65)) {
                ip.recordVerified(now + 1500);
                sn.recordVerified(now + 1500);
            }
            now += coldUnmappedGroup ? (250 + rng.nextInt(900)) : (400 + rng.nextInt(2000));
        }
    }

    private static void simSubnetNatCgnat(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile sn = new SourceProfile(true, now);
        boolean unmappedCarrier = rng.nextDouble() < 0.35; // new server or mobile CGNAT /24 without prior mappings
        boolean busyCgnat = !unmappedCarrier && rng.nextDouble() < 0.40; // large ISP / school / LAN event (3-10 conn/s)
        int distinctHosts = unmappedCarrier ? (15 + rng.nextInt(22)) : (busyCgnat ? (25 + rng.nextInt(60)) : (12 + rng.nextInt(45)));
        SourceProfile[] ips = new SourceProfile[distinctHosts];
        boolean[] mappedFlags = new boolean[distinctHosts];
        for (int i = 0; i < distinctHosts; i++) {
            ips[i] = new SourceProfile(false, now);
            mappedFlags[i] = !unmappedCarrier && rng.nextDouble() < (busyCgnat ? 0.65 : 0.50);
        }
        State global = pickBenignGlobalState(rng);

        int events = busyCgnat ? (50 + rng.nextInt(60)) : (unmappedCarrier ? (35 + rng.nextInt(35)) : (25 + rng.nextInt(55)));
        double statusProb = unmappedCarrier && rng.nextBoolean() ? 0.10 : 0.45;
        for (int ev = 0; ev < events; ev++) {
            int hostIdx = rng.nextInt(distinctHosts);
            SourceProfile ip = ips[hostIdx];
            boolean mapped = mappedFlags[hostIdx];
            boolean hasSyn = rng.nextDouble() < 0.70;
            int syn = hasSyn ? pickBenignSyn(rng) : -1;

            ip.recordConnection(now, syn, mapped, hostIdx);
            sn.recordConnection(now, syn, mapped, hostIdx);
            out.add(snapshot(ip, sn, mapped, syn, global, now, TrafficClass.BENIGN_NAT_CGNAT));

            if (rng.nextDouble() < statusProb) {
                ip.recordStatusRequest(now + 35);
                sn.recordStatusRequest(now + 35);
            } else {
                ip.recordLoginStart(now + 45, mapped);
                sn.recordLoginStart(now + 45, mapped);
                if (!unmappedCarrier && (mapped || rng.nextDouble() < 0.65)) {
                    ip.recordVerified(now + 1200);
                    sn.recordVerified(now + 1200);
                }
            }
            if (busyCgnat) {
                now += 80 + rng.nextInt(240);
            } else if (unmappedCarrier) {
                now += 450 + rng.nextInt(1200);
            } else {
                now += 150 + rng.nextInt(900);
            }
        }
    }

    private static void simMildBurstSuspicious(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        int slot = rng.nextInt(256);
        boolean hasSyn = rng.nextDouble() < 0.70;
        int syn = hasSyn ? (75 + rng.nextInt(85)) : -1;

        int variant = rng.nextInt(3);
        if (variant == 0 && hasSyn) {
            // Global attack + suspicious datacenter/tunnel SYN from unmapped IP
            for (int i = 0; i < 6; i++) {
                ip.recordConnection(now, syn, false, slot);
                sn.recordConnection(now, syn, false, slot);
                if (i >= 2) {
                    out.add(snapshot(ip, sn, false, syn, State.ATTACK, now, TrafficClass.SUSPICIOUS_RATE_LIMIT));
                }
                ip.recordLoginStart(now + 20, false);
                sn.recordLoginStart(now + 20, false);
                now += 350 + rng.nextInt(450);
            }
        } else if (variant == 1) {
            // Unverified login burst exceeding normal NAT size (15..22 in 4s)
            int count = 16 + rng.nextInt(7);
            for (int i = 0; i < count; i++) {
                ip.recordConnection(now, syn, false, slot);
                sn.recordConnection(now, syn, false, slot);
                ip.recordLoginStart(now + 10, false);
                sn.recordLoginStart(now + 10, false);
                if (i >= 14) {
                    out.add(snapshot(ip, sn, false, syn, State.NORMAL, now, TrafficClass.SUSPICIOUS_RATE_LIMIT));
                }
                now += 60 + rng.nextInt(100);
            }
        } else {
            // Moderate empty close pattern (25-38% empty)
            for (int i = 0; i < 10; i++) {
                ip.recordConnection(now, syn, false, slot);
                sn.recordConnection(now, syn, false, slot);
                if (i >= 4) {
                    out.add(snapshot(ip, sn, false, syn, State.ELEVATED, now, TrafficClass.SUSPICIOUS_RATE_LIMIT));
                }
                if (i % 2 == 0) {
                    ip.recordEmptyClose(now + 20);
                    sn.recordEmptyClose(now + 20);
                } else {
                    ip.recordLoginStart(now + 20, false);
                    sn.recordLoginStart(now + 20, false);
                }
                now += 200 + rng.nextInt(300);
            }
        }
    }

    private static void simEmptyTcpFlood(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        seedOptionalSubnetNeighbor(rng, sn, now);
        int slot = rng.nextInt(256);
        boolean hasSyn = rng.nextDouble() < 0.70;
        int syn = hasSyn ? (rng.nextDouble() < 0.7 ? 75 + rng.nextInt(90) : 10 + rng.nextInt(40)) : -1;
        State global = rng.nextDouble() < 0.65 ? State.ATTACK : State.ELEVATED;

        int total = 18 + rng.nextInt(25);
        if (rng.nextDouble() < 0.25) {
            int decoys = 1 + rng.nextInt(2);
            for (int d = 0; d < decoys; d++) {
                ip.recordConnection(now, syn, false, slot);
                sn.recordConnection(now, syn, false, slot);
                ip.recordStatusRequest(now + 10);
                sn.recordStatusRequest(now + 10);
                now += 40;
            }
        }
        for (int i = 0; i < total; i++) {
            ip.recordConnection(now, syn, false, slot);
            sn.recordConnection(now, syn, false, slot);
            if (i >= 7) {
                out.add(snapshot(ip, sn, false, syn, global, now, TrafficClass.ATTACK_EMPTY_FLOOD));
            }
            ip.recordEmptyClose(now + 20);
            sn.recordEmptyClose(now + 20);
            now += 60 + rng.nextInt(280);
        }
    }

    private static void simLoginFlood(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        seedOptionalSubnetNeighbor(rng, sn, now);
        int slot = rng.nextInt(256);
        boolean hasSyn = rng.nextDouble() < 0.70;
        int syn = hasSyn ? (rng.nextDouble() < 0.75 ? 70 + rng.nextInt(100) : 10 + rng.nextInt(50)) : -1;
        State global = rng.nextDouble() < 0.6 ? State.ATTACK : State.ELEVATED;

        boolean moderate = rng.nextDouble() < 0.35;
        int total = moderate ? (18 + rng.nextInt(16)) : (24 + rng.nextInt(26));
        if (rng.nextDouble() < 0.25) {
            int decoys = 1 + rng.nextInt(2);
            for (int d = 0; d < decoys; d++) {
                ip.recordConnection(now, syn, false, slot);
                sn.recordConnection(now, syn, false, slot);
                ip.recordStatusRequest(now + 10);
                sn.recordStatusRequest(now + 10);
                now += 40;
            }
        }
        for (int i = 0; i < total; i++) {
            ip.recordConnection(now, syn, false, slot);
            sn.recordConnection(now, syn, false, slot);
            ip.recordLoginStart(now + 10, false);
            sn.recordLoginStart(now + 10, false);
            if (i >= 14) {
                out.add(snapshot(ip, sn, false, syn, global, now, TrafficClass.ATTACK_LOGIN_FLOOD));
            }
            now += moderate ? (120 + rng.nextInt(140)) : (35 + rng.nextInt(90));
        }
    }

    private static void simPingDoSFlood(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        seedOptionalSubnetNeighbor(rng, sn, now);
        int slot = rng.nextInt(256);
        boolean hasSyn = rng.nextDouble() < 0.70;
        int syn = hasSyn ? (50 + rng.nextInt(100)) : -1;
        State global = rng.nextDouble() < 0.5 ? State.ELEVATED : State.NORMAL;

        int total = 34 + rng.nextInt(32);
        for (int i = 0; i < total; i++) {
            ip.recordConnection(now, syn, false, slot);
            sn.recordConnection(now, syn, false, slot);
            ip.recordStatusRequest(now + 5);
            sn.recordStatusRequest(now + 5);
            if (i >= 28) {
                out.add(snapshot(ip, sn, false, syn, global, now, TrafficClass.ATTACK_PING_FLOOD));
            }
            now += 15 + rng.nextInt(40);
        }
    }

    private static void simInvalidPacketFlood(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile ip = new SourceProfile(false, now);
        SourceProfile sn = new SourceProfile(true, now);
        seedOptionalSubnetNeighbor(rng, sn, now);
        int slot = rng.nextInt(256);
        boolean hasSyn = rng.nextDouble() < 0.70;
        int syn = hasSyn ? (50 + rng.nextInt(130)) : -1;
        State global = rng.nextDouble() < 0.7 ? State.ATTACK : State.ELEVATED;

        int total = 10 + rng.nextInt(15);
        for (int i = 0; i < total; i++) {
            ip.recordConnection(now, syn, false, slot);
            sn.recordConnection(now, syn, false, slot);
            if (i >= 4) {
                out.add(snapshot(ip, sn, false, syn, global, now, TrafficClass.ATTACK_INVALID_FLOOD));
            }
            ip.recordInvalidPacket(now + 10);
            sn.recordInvalidPacket(now + 10);
            now += 80 + rng.nextInt(220);
        }
    }

    private static void simDistributedSubnetBotnet(Random rng, List<Sample> out) {
        long now = 1_000_000L;
        SourceProfile sn = new SourceProfile(true, now);
        seedOptionalSubnetNeighbor(rng, sn, now);
        int botCount = 30 + rng.nextInt(90);
        SourceProfile[] bots = new SourceProfile[botCount];
        for (int i = 0; i < botCount; i++) {
            bots[i] = new SourceProfile(false, now);
        }
        State global = rng.nextDouble() < 0.75 ? State.ATTACK : State.ELEVATED;
        boolean emptyMode = rng.nextBoolean();
        boolean withFirewall = rng.nextDouble() < 0.35;
        if (!withFirewall && rng.nextDouble() < 0.45) {
            int pings = 1 + rng.nextInt(3);
            for (int p = 0; p < pings; p++) {
                sn.recordConnection(now, 60, false, 240 + p);
                sn.recordStatusRequest(now + 15);
            }
        }

        for (int i = 0; i < botCount * 2; i++) {
            int idx = i % botCount;
            SourceProfile ip = bots[idx];
            boolean hasSyn = rng.nextDouble() < 0.70;
            int syn = hasSyn ? (75 + rng.nextInt(95)) : -1;

            ip.recordConnection(now, syn, false, idx % 250);
            sn.recordConnection(now, syn, false, idx % 250);

            if (i >= 24) {
                out.add(snapshot(ip, sn, false, syn, global, now, TrafficClass.ATTACK_SUBNET_BOTNET));
            }

            if (emptyMode) {
                ip.recordEmptyClose(now + 20);
                sn.recordEmptyClose(now + 20);
            } else {
                ip.recordLoginStart(now + 20, false);
                sn.recordLoginStart(now + 20, false);
                if (withFirewall && rng.nextDouble() < 0.15) {
                    ip.recordFirewall(now + 30);
                    sn.recordFirewall(now + 30);
                }
            }
            now += 20 + rng.nextInt(70);
        }
    }

    /**
     * Occasionally seeds legitimate mapped connections and/or decoy status pings on the same
     * IP/subnet before an attack so the tree cannot falsely shortcut on decoy pings or 1 mapped neighbor.
     */
    private static void seedOptionalSubnetNeighbor(Random rng, SourceProfile sn, long now) {
        double r = rng.nextDouble();
        if (r < 0.25) {
            int count = 1 + rng.nextInt(2);
            for (int i = 0; i < count; i++) {
                sn.recordConnection(now, 0, true, 251 + i);
                sn.recordLoginStart(now + 20, true);
            }
        } else if (r < 0.50) {
            int pings = 1 + rng.nextInt(3);
            for (int i = 0; i < pings; i++) {
                sn.recordConnection(now, 50, false, 248 + i);
                sn.recordStatusRequest(now + 15);
            }
        }
    }

    private static State pickBenignGlobalState(Random rng) {
        double r = rng.nextDouble();
        if (r < 0.65) return State.NORMAL;
        if (r < 0.88) return State.ELEVATED;
        return State.ATTACK;
    }

    private static int pickBenignSyn(Random rng) {
        double p = rng.nextDouble();
        if (p < 0.65) return 0;
        if (p < 0.85) return 5 + rng.nextInt(15);
        return 20 + rng.nextInt(30);
    }

    private static int clampSyn(int syn) {
        return Math.max(0, Math.min(200, syn));
    }

    private static Sample snapshot(SourceProfile ip,
                                   SourceProfile sn,
                                   boolean mapped,
                                   int syn,
                                   State global,
                                   long now,
                                   TrafficClass label) {
        double[] f = new double[TrafficFeatures.COUNT];
        TrafficFeatures.populate(f, ip, sn, mapped, syn, global, now);
        return new Sample(f, label);
    }

    public static void main(String[] args) throws IOException {
        List<Sample> samples = generate(42L, 350);
        System.out.println("Generated " + samples.size() + " samples.");
        if (args.length > 0) {
            Path p = Path.of(args[0]);
            writeCsv(samples, p);
            System.out.println("Wrote CSV to " + p.toAbsolutePath());
        }
    }
}
