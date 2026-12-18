package alix.common.antibot.algorithms.adaptive;

/**
 * Holds the default CART-trained {@link DecisionTree} used by {@link AdaptiveDetectorEngine}.
 * Trained via Gini impurity minimization in {@code CartTrainer} on simulated connection
 * trajectories from {@code TrafficDatasetGenerator} (with heavy false-positive penalties
 * for ordinary players, multi-entry server-list pingers, and NAT/CGNAT traffic).
 */
public final class TrafficDecisionTree {

    private static final DecisionTree DEFAULT_TREE = buildTrainedTree();

    private TrafficDecisionTree() {
    }

    public static DecisionTree defaultTree() {
        return DEFAULT_TREE;
    }

    private static DecisionTree buildTrainedTree() {
        DecisionTree.Builder b = DecisionTree.builder();
        int n0 = b.addSplit(TrafficFeatures.IP_STATUS_RATIO, 0.6238);
        int n1 = b.addSplit(TrafficFeatures.SYN_SUSPICION, 49.0819);
        int n2 = b.addSplit(TrafficFeatures.SUBNET_STATUS_RATIO, 0.0337);
        int n3 = b.addSplit(TrafficFeatures.SUBNET_ACTIVE_IPS, 23.0000);
        int n4 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 0.4966);
        int n5 = b.addSplit(TrafficFeatures.SUBNET_ACTIVE_IPS, 1.5000);
        int n6 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 0.2523);
        int n7 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "ip_rate_per_sec<=0.252 (n=1171)");
        int n8 = b.addLeaf(TrafficClass.BENIGN_NORMAL, "ip_rate_per_sec>0.252 (n=561)");
        b.link(n6, n7, n8);
        int n9 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "subnet_active_ips>1.500 (n=958)");
        b.link(n5, n6, n9);
        int n10 = b.addSplit(TrafficFeatures.IP_LOGIN_RATE_PER_SEC, 0.0275);
        int n11 = b.addSplit(TrafficFeatures.IP_EMPTY_RATIO, 0.3140);
        int n12 = b.addLeaf(TrafficClass.BENIGN_PINGER, "ip_empty_ratio<=0.314 (n=1571)");
        int n13 = b.addLeaf(TrafficClass.ATTACK_EMPTY_FLOOD, "ip_empty_ratio>0.314 (n=2227)");
        b.link(n11, n12, n13);
        int n14 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 1.2353);
        int n15 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "ip_rate_per_sec<=1.235 (n=339)");
        int n16 = b.addLeaf(TrafficClass.ATTACK_LOGIN_FLOOD, "ip_rate_per_sec>1.235 (n=1960)");
        b.link(n14, n15, n16);
        b.link(n10, n11, n14);
        b.link(n4, n5, n10);
        int n17 = b.addLeaf(TrafficClass.ATTACK_SUBNET_BOTNET, "subnet_active_ips>23.000 (n=5761)");
        b.link(n3, n4, n17);
        int n18 = b.addSplit(TrafficFeatures.SUBNET_RATE_PER_SEC, 0.5989);
        int n19 = b.addSplit(TrafficFeatures.IP_STATUS_RATIO, 0.4985);
        int n20 = b.addSplit(TrafficFeatures.SUBNET_RATE_PER_SEC, 0.1854);
        int n21 = b.addLeaf(TrafficClass.BENIGN_NORMAL, "subnet_rate_per_sec<=0.185 (n=240)");
        int n22 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "subnet_rate_per_sec<=0.400 (n=1716)");
        b.link(n20, n21, n22);
        int n23 = b.addSplit(TrafficFeatures.SUBNET_RATE_PER_SEC, 0.3982);
        int n24 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 0.8843);
        int n25 = b.addLeaf(TrafficClass.BENIGN_PINGER, "ip_rate_per_sec<=0.884 (n=16)");
        int n26 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "ip_rate_per_sec>0.884 (n=52)");
        b.link(n24, n25, n26);
        int n27 = b.addLeaf(TrafficClass.BENIGN_PINGER, "subnet_mapped_ratio<=0.600 (n=331)");
        b.link(n23, n24, n27);
        b.link(n19, n20, n23);
        int n28 = b.addSplit(TrafficFeatures.SUBNET_EMPTY_RATIO, 0.1936);
        int n29 = b.addSplit(TrafficFeatures.IP_LOGIN_RATE_PER_SEC, 1.8907);
        int n30 = b.addSplit(TrafficFeatures.SUBNET_INVALID_OR_FW_RATIO, 0.0222);
        int n31 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "subnet_invalid_or_fw_ratio<=0.022 (n=22149)");
        int n32 = b.addLeaf(TrafficClass.ATTACK_INVALID_FLOOD, "subnet_invalid_or_fw_ratio>0.022 (n=519)");
        b.link(n30, n31, n32);
        int n33 = b.addLeaf(TrafficClass.ATTACK_LOGIN_FLOOD, "ip_login_rate_per_sec>1.891 (n=861)");
        b.link(n29, n30, n33);
        int n34 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 1.0063);
        int n35 = b.addLeaf(TrafficClass.ATTACK_SUBNET_BOTNET, "ip_rate_per_sec<=1.006 (n=603)");
        int n36 = b.addLeaf(TrafficClass.ATTACK_EMPTY_FLOOD, "ip_rate_per_sec>1.006 (n=1511)");
        b.link(n34, n35, n36);
        b.link(n28, n29, n34);
        b.link(n18, n19, n28);
        b.link(n2, n3, n18);
        int n37 = b.addSplit(TrafficFeatures.SUBNET_ACTIVE_IPS, 14.5000);
        int n38 = b.addSplit(TrafficFeatures.IP_INVALID_RATIO, 0.2194);
        int n39 = b.addSplit(TrafficFeatures.IP_EMPTY_RATIO, 0.4569);
        int n40 = b.addSplit(TrafficFeatures.IP_LOGIN_RATE_PER_SEC, 0.3857);
        int n41 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 0.4975);
        int n42 = b.addLeaf(TrafficClass.BENIGN_NORMAL, "ip_rate_per_sec<=0.498 (n=166)");
        int n43 = b.addLeaf(TrafficClass.BENIGN_PINGER, "ip_rate_per_sec>0.498 (n=219)");
        b.link(n41, n42, n43);
        int n44 = b.addSplit(TrafficFeatures.SUBNET_RATE_PER_SEC, 1.4020);
        int n45 = b.addLeaf(TrafficClass.SUSPICIOUS_RATE_LIMIT, "subnet_rate_per_sec<=1.402 (n=811)");
        int n46 = b.addLeaf(TrafficClass.ATTACK_LOGIN_FLOOD, "subnet_rate_per_sec>1.402 (n=3483)");
        b.link(n44, n45, n46);
        b.link(n40, n41, n44);
        int n47 = b.addLeaf(TrafficClass.ATTACK_EMPTY_FLOOD, "ip_empty_ratio>0.457 (n=3604)");
        b.link(n39, n40, n47);
        int n48 = b.addLeaf(TrafficClass.ATTACK_INVALID_FLOOD, "ip_invalid_ratio>0.219 (n=2711)");
        b.link(n38, n39, n48);
        int n49 = b.addLeaf(TrafficClass.ATTACK_SUBNET_BOTNET, "subnet_active_ips>14.500 (n=32871)");
        b.link(n37, n38, n49);
        b.link(n1, n2, n37);
        int n50 = b.addSplit(TrafficFeatures.IP_RATE_PER_SEC, 6.0737);
        int n51 = b.addSplit(TrafficFeatures.IP_LOGIN_RATE_PER_SEC, 0.1098);
        int n52 = b.addLeaf(TrafficClass.BENIGN_PINGER, "ip_login_rate_per_sec<=0.110 (n=2759)");
        int n53 = b.addLeaf(TrafficClass.BENIGN_NAT_CGNAT, "ip_login_rate_per_sec>0.110 (n=27)");
        b.link(n51, n52, n53);
        int n54 = b.addLeaf(TrafficClass.ATTACK_PING_FLOOD, "ip_rate_per_sec>6.074 (n=6779)");
        b.link(n50, n51, n54);
        b.link(n0, n1, n50);
        return b.build();
    }
}
