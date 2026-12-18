package alix.common.antibot.algorithms.adaptive;

/**
 * Thread-safe, wall-clock-decaying behavioral tracker for a single IP address or subnet prefix.
 * Replaces bucketed MAD/EWMA per-source tracking which suffered from cold-start baseline freeze
 * and silent-period non-decay.
 */
final class SourceProfile {

    private static final long BURST_WINDOW_MS = 4_000L;
    private static final long IP_MASK_WINDOW_MS = 30_000L;
    private static final double IP_FAST_TAU_MS = 4_000.0;
    private static final double SUBNET_FAST_TAU_MS = 10_000.0;
    private static final double MED_TAU_MS = 30_000.0;

    private final boolean subnet;
    private final double fastTauMs;

    private long lastDecayMillis;
    private long burstWindowStart;
    private int burstCount;

    // Exponentially decayed event counts
    private double connectionsFast;
    private double loginStartsFast;
    private double emptyClosesFast;

    private double connectionsMed;
    private double statusRequestsMed;
    private double loginStartsMed;
    private double emptyClosesMed;
    private double invalidPacketsMed;
    private double firewalledMed;
    private double verifiedEventsMed;
    private double synSuspicionWeightedMed;
    private double synSamplesMed;

    // 256-bit distinct active host estimator (exact for IPv4 /24, hashed for IPv6 /64)
    private long ipMask0, ipMask1, ipMask2, ipMask3;
    private long ipMaskWindowStart;

    // Embedded token bucket rate limiter (avoids per-source ConcurrentHashMap overhead)
    private double tokens = -1.0;
    private long lastTokenRefillMillis;

    SourceProfile(boolean subnet, long now) {
        this.subnet = subnet;
        this.fastTauMs = subnet ? SUBNET_FAST_TAU_MS : IP_FAST_TAU_MS;
        this.lastDecayMillis = now;
        this.burstWindowStart = now;
        this.ipMaskWindowStart = now;
        this.lastTokenRefillMillis = now;
    }

    private void decay(long now) {
        if (now > lastDecayMillis) {
            double dt = now - lastDecayMillis;
            double fastDecay = dt >= fastTauMs * 16.0 ? 0.0 : Math.exp(-dt / fastTauMs);
            double medDecay = dt >= MED_TAU_MS * 16.0 ? 0.0 : Math.exp(-dt / MED_TAU_MS);

            connectionsFast *= fastDecay;
            loginStartsFast *= fastDecay;
            emptyClosesFast *= fastDecay;

            connectionsMed *= medDecay;
            statusRequestsMed *= medDecay;
            loginStartsMed *= medDecay;
            emptyClosesMed *= medDecay;
            invalidPacketsMed *= medDecay;
            firewalledMed *= medDecay;
            verifiedEventsMed *= medDecay;
            synSuspicionWeightedMed *= medDecay;
            synSamplesMed *= medDecay;
            lastDecayMillis = now;
        }
        if (now - burstWindowStart >= BURST_WINDOW_MS) {
            long elapsed = (now - burstWindowStart) / BURST_WINDOW_MS;
            burstWindowStart += elapsed * BURST_WINDOW_MS;
            burstCount = 0;
        }
        if (subnet && now - ipMaskWindowStart >= IP_MASK_WINDOW_MS) {
            ipMask0 = ipMask1 = ipMask2 = ipMask3 = 0L;
            ipMaskWindowStart = now;
        }
    }

    synchronized void recordConnection(long now, int synSuspicion, boolean isMapped, int hostSlot256) {
        decay(now);
        burstCount++;
        connectionsFast += 1.0;
        connectionsMed += 1.0;
        if (synSuspicion >= 0) {
            synSuspicionWeightedMed += synSuspicion;
            synSamplesMed += 1.0;
        }
        if (isMapped) {
            verifiedEventsMed += 1.0;
        }
        if (subnet) {
            markHostBit(hostSlot256);
        }
    }

    synchronized void recordHandshakeStatus(long now) {
        decay(now);
        // Handshake(nextState=1) alone is lighter than a completed StatusRequest,
        // wait for StatusRequest for full credit; no-op decay keeps window fresh.
    }

    synchronized void recordStatusRequest(long now) {
        decay(now);
        statusRequestsMed += 1.0;
    }

    synchronized void recordLoginStart(long now, boolean knownAccount) {
        decay(now);
        loginStartsFast += 1.0;
        loginStartsMed += 1.0;
        if (knownAccount) {
            // Very mild signal since names can be spoofed on offline servers;
            // real trust comes from GeoIPTracker.isMapped or captcha verification.
        }
    }

    synchronized void recordEmptyClose(long now) {
        decay(now);
        emptyClosesFast += 1.0;
        emptyClosesMed += 1.0;
    }

    synchronized void recordInvalidPacket(long now) {
        decay(now);
        invalidPacketsMed += 1.0;
    }

    synchronized void recordFirewall(long now) {
        decay(now);
        firewalledMed += 1.0;
    }

    synchronized void recordVerified(long now) {
        decay(now);
        verifiedEventsMed += 2.0;
        // Positive verification eases short-term burst pressure for legitimate NATs
        emptyClosesFast = Math.max(0.0, emptyClosesFast - 0.5);
    }

    synchronized boolean tryAcquireToken(long now, double maxBurst, double refillPerSec) {
        if (tokens < 0.0 || tokens > maxBurst) {
            tokens = maxBurst;
            lastTokenRefillMillis = now;
        } else if (now > lastTokenRefillMillis) {
            double dtSec = (now - lastTokenRefillMillis) / 1000.0;
            tokens = Math.min(maxBurst, tokens + dtSec * refillPerSec);
            lastTokenRefillMillis = now;
        }
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }

    synchronized void fillIpFeatures(double[] out, boolean isMapped, int currentSynSuspicion, long now) {
        decay(now);
        boolean trustedIp = isMapped || verifiedEventsMed >= 1.25;
        out[TrafficFeatures.IS_MAPPED] = trustedIp ? 1.0 : 0.0;
        out[TrafficFeatures.IP_BURST_4S] = burstCount;
        out[TrafficFeatures.IP_RATE_PER_SEC] = connectionsFast / (fastTauMs / 1000.0);

        double l7Total = statusRequestsMed + loginStartsMed;
        out[TrafficFeatures.IP_EMPTY_RATIO] = emptyClosesMed / (emptyClosesMed + l7Total + 4.0);
        out[TrafficFeatures.IP_STATUS_RATIO] = statusRequestsMed / (statusRequestsMed + loginStartsMed + emptyClosesMed + 3.0);
        out[TrafficFeatures.IP_LOGIN_RATE_PER_SEC] = loginStartsFast / (fastTauMs / 1000.0);
        out[TrafficFeatures.IP_INVALID_RATIO] = invalidPacketsMed / (connectionsMed + 4.0);

        if (currentSynSuspicion >= 0) {
            double avgSyn = synSamplesMed >= 0.5 ? (synSuspicionWeightedMed / synSamplesMed) : currentSynSuspicion;
            out[TrafficFeatures.SYN_SUSPICION] = 0.65 * currentSynSuspicion + 0.35 * avgSyn;
        } else if (synSamplesMed >= 0.5) {
            out[TrafficFeatures.SYN_SUSPICION] = synSuspicionWeightedMed / synSamplesMed;
        } else {
            out[TrafficFeatures.SYN_SUSPICION] = -1.0;
        }
    }

    synchronized void fillSubnetFeatures(double[] out, long now) {
        decay(now);
        out[TrafficFeatures.SUBNET_RATE_PER_SEC] = connectionsFast / (fastTauMs / 1000.0);

        double l7Total = statusRequestsMed + loginStartsMed;
        out[TrafficFeatures.SUBNET_EMPTY_RATIO] = emptyClosesMed / (emptyClosesMed + l7Total + 6.0);
        out[TrafficFeatures.SUBNET_STATUS_RATIO] = statusRequestsMed / (statusRequestsMed + loginStartsMed + emptyClosesMed + 4.0);
        out[TrafficFeatures.SUBNET_INVALID_OR_FW_RATIO] =
                (invalidPacketsMed + firewalledMed * 2.0) / (connectionsMed + 6.0);
        out[TrafficFeatures.SUBNET_MAPPED_RATIO] =
                Math.min(1.0, verifiedEventsMed / (connectionsMed + 4.0));
        out[TrafficFeatures.SUBNET_ACTIVE_IPS] = activeHostCount();
    }

    synchronized double connectionsFastRatePerSec(long now) {
        decay(now);
        return connectionsFast / (fastTauMs / 1000.0);
    }

    synchronized int burstCount(long now) {
        decay(now);
        return burstCount;
    }

    private void markHostBit(int slot256) {
        int idx = slot256 & 255;
        long bit = 1L << (idx & 63);
        switch (idx >>> 6) {
            case 0 -> ipMask0 |= bit;
            case 1 -> ipMask1 |= bit;
            case 2 -> ipMask2 |= bit;
            default -> ipMask3 |= bit;
        }
    }

    private int activeHostCount() {
        return Long.bitCount(ipMask0)
                + Long.bitCount(ipMask1)
                + Long.bitCount(ipMask2)
                + Long.bitCount(ipMask3);
    }
}
