package alix.common.antibot.algorithms.adaptive;

/**
 * Fixed-layout feature vector extracted from per-IP, per-subnet, SYN, and global state.
 * Keep feature indices synchronized between online extraction and offline CART training.
 */
public final class TrafficFeatures {

    public static final int IS_MAPPED = 0;
    public static final int IP_BURST_4S = 1;
    public static final int IP_RATE_PER_SEC = 2;
    public static final int IP_EMPTY_RATIO = 3;
    public static final int IP_STATUS_RATIO = 4;
    public static final int IP_LOGIN_RATE_PER_SEC = 5;
    public static final int IP_INVALID_RATIO = 6;
    public static final int SUBNET_RATE_PER_SEC = 7;
    public static final int SUBNET_EMPTY_RATIO = 8;
    public static final int SUBNET_STATUS_RATIO = 9;
    public static final int SUBNET_INVALID_OR_FW_RATIO = 10;
    public static final int SUBNET_MAPPED_RATIO = 11;
    public static final int SUBNET_ACTIVE_IPS = 12;
    public static final int SYN_SUSPICION = 13;
    public static final int GLOBAL_PRESSURE = 14;

    public static final int COUNT = 15;

    private static final String[] NAMES = {
            "is_mapped",
            "ip_burst_4s",
            "ip_rate_per_sec",
            "ip_empty_ratio",
            "ip_status_ratio",
            "ip_login_rate_per_sec",
            "ip_invalid_ratio",
            "subnet_rate_per_sec",
            "subnet_empty_ratio",
            "subnet_status_ratio",
            "subnet_invalid_or_fw_ratio",
            "subnet_mapped_ratio",
            "subnet_active_ips",
            "syn_suspicion",
            "global_pressure"
    };

    private static final ThreadLocal<double[]> SCRATCH = ThreadLocal.withInitial(() -> new double[COUNT]);

    private TrafficFeatures() {
    }

    public static String featureName(int index) {
        return NAMES[index];
    }

    public static String csvHeader() {
        return String.join(",", NAMES) + ",label";
    }

    public static String toCsvRow(double[] features, TrafficClass label) {
        StringBuilder sb = new StringBuilder(128);
        for (int i = 0; i < COUNT; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(java.util.Locale.ROOT, "%.4f", features[i]));
        }
        sb.append(',').append(label.name());
        return sb.toString();
    }

    static double[] scratch() {
        return SCRATCH.get();
    }

    /**
     * Populates {@code out} with the current behavioral snapshot at {@code now}.
     * Callers must invoke this after updating/decaying {@code ipProfile} and {@code subnetProfile}.
     */
    static void populate(double[] out,
                         SourceProfile ipProfile,
                         SourceProfile subnetProfile,
                         boolean isMapped,
                         int currentSynSuspicion,
                         State globalState,
                         long now) {
        ipProfile.fillIpFeatures(out, isMapped, currentSynSuspicion, now);
        subnetProfile.fillSubnetFeatures(out, now);
        out[GLOBAL_PRESSURE] = globalState.ordinal();
    }
}
