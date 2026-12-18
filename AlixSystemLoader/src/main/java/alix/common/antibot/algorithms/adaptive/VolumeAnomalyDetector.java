package alix.common.antibot.algorithms.adaptive;

final class VolumeAnomalyDetector {
    private final Ewma baseline;
    private final MADBaseline baselineJitter;
    private double cusum = 0;
    private final double slack;
    private final double elevatedAt;
    private final double attackAt;
    private final double minVolumeToInstantAttack;
    private final double minVolumeToElevate;
    private final double minSigma;
    private final int warmupBuckets;
    private final boolean seedFirstNormalBucket;
    private int samplesSeen = 0;
    private State state = State.NORMAL;

    VolumeAnomalyDetector(double alpha, int windowSize, double slack, double elevatedAt, double attackAt, double minVolumeToInstantAttack) {
        this(alpha, windowSize, slack, elevatedAt, attackAt, minVolumeToInstantAttack,
                2.0, 1.5, 0, false);
    }

    VolumeAnomalyDetector(double alpha, int windowSize, double slack, double elevatedAt, double attackAt,
                          double minVolumeToInstantAttack, double minVolumeToElevate, double minSigma, int warmupBuckets) {
        this(alpha, windowSize, slack, elevatedAt, attackAt, minVolumeToInstantAttack,
                minVolumeToElevate, minSigma, warmupBuckets, true);
    }

    private VolumeAnomalyDetector(double alpha, int windowSize, double slack, double elevatedAt, double attackAt,
                                  double minVolumeToInstantAttack, double minVolumeToElevate, double minSigma,
                                  int warmupBuckets, boolean seedFirstNormalBucket) {
        this.baseline = new Ewma(alpha);
        this.baselineJitter = new MADBaseline(windowSize);
        this.slack = slack;
        this.elevatedAt = elevatedAt;
        this.attackAt = attackAt;
        this.minVolumeToInstantAttack = minVolumeToInstantAttack;
        this.minVolumeToElevate = minVolumeToElevate;
        this.minSigma = minSigma;
        this.warmupBuckets = warmupBuckets;
        this.seedFirstNormalBucket = seedFirstNormalBucket;
    }

    State onBucket(double current) {
        if (!baseline.isInitialized() && seedFirstNormalBucket) {
            samplesSeen++;
            if (current >= minVolumeToInstantAttack) {
                baseline.update(0.0);
                baselineJitter.add(0.0);
                cusum = attackAt * 1.5;
                state = State.ATTACK;
                return state;
            }
            baseline.update(current);
            baselineJitter.add(current);
            state = State.NORMAL;
            return state;
        }

        double base = baseline.get();
        double jitter = effectiveSigma(base);
        double z = (current - base) / jitter;

        // Capped so a one-off legitimate burst can't take forever to decay back from a frozen baseline.
        cusum = Math.min(attackAt * 2, Math.max(0, cusum + z - slack));
        samplesSeen++;

        if (current >= minVolumeToInstantAttack && z > 8) {
            cusum = Math.max(cusum, attackAt + 1);
            state = State.ATTACK;
        } else if (samplesSeen >= warmupBuckets && cusum > attackAt && current >= minVolumeToElevate) {
            state = State.ATTACK;
        } else if (samplesSeen >= warmupBuckets && cusum > elevatedAt && current >= minVolumeToElevate) {
            state = State.ELEVATED;
        } else if (cusum == 0) {
            state = State.NORMAL;
        } else if (state == State.ATTACK && cusum <= attackAt) {
            state = cusum <= elevatedAt ? (cusum == 0 ? State.NORMAL : State.ELEVATED) : State.ELEVATED;
        } else if (state == State.ELEVATED && cusum <= elevatedAt * 0.5) {
            state = State.NORMAL;
        }

        // Don't let attack traffic redefine "normal" - freeze baseline while non-normal.
        if (state == State.NORMAL) {
            baseline.update(current);
            baselineJitter.add(current);
        }

        return state;
    }

    /**
     * Advances CUSUM/baseline across {@code silentBuckets} zero-traffic intervals so idle periods
     * smoothly decay any prior elevated/attack state instead of leaving baselines frozen indefinitely.
     */
    void advanceSilentBuckets(long silentBuckets) {
        if (silentBuckets <= 0) return;

        if (!baseline.isInitialized()) {
            baseline.update(0.0);
            baselineJitter.addRepeated(0.0, (int) Math.min(silentBuckets, 64));
            return;
        }

        double base = baseline.get();
        double jitter = effectiveSigma(base);
        double stepDecay = slack + (base / jitter);

        if (cusum > 0.0) {
            double totalDecay = silentBuckets * stepDecay;
            if (totalDecay >= cusum) {
                long bucketsToZero = (long) Math.ceil(cusum / stepDecay);
                cusum = 0.0;
                state = State.NORMAL;
                long remainingNormal = silentBuckets - bucketsToZero;
                if (remainingNormal > 0) {
                    baseline.decay(remainingNormal);
                    baselineJitter.addRepeated(0.0, (int) Math.min(remainingNormal, 64));
                }
                return;
            }
            cusum -= totalDecay;
            if (cusum <= elevatedAt) {
                state = State.ELEVATED;
            }
            return;
        }

        state = State.NORMAL;
        baseline.decay(silentBuckets);
        baselineJitter.addRepeated(0.0, (int) Math.min(silentBuckets, 64));
    }

    private double effectiveSigma(double base) {
        // Combine MAD jitter with a Poisson sqrt(lambda) floor and configured minimum sigma so
        // low-traffic periods with zero MAD don't amplify minor spikes into extreme z-scores.
        double poissonFloor = Math.sqrt(Math.max(1.0, base));
        return Math.max(minSigma, Math.max(baselineJitter.sigma(), poissonFloor));
    }

    State state() {
        return state;
    }

    double cusum() {
        return cusum;
    }

    double baseline() {
        return baseline.get();
    }
}
