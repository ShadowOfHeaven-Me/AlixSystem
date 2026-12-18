package alix.common.antibot.algorithms.adaptive;

public enum TrafficClass {
    BENIGN_NORMAL(State.NORMAL, true, "Normal traffic"),
    BENIGN_PINGER(State.NORMAL, true, "Legitimate server list pings"),
    BENIGN_NAT_CGNAT(State.NORMAL, true, "Legitimate NAT/CGNAT player group"),
    SUSPICIOUS_RATE_LIMIT(State.ELEVATED, false, "Suspicious burst rate-limited"),
    ATTACK_EMPTY_FLOOD(State.ATTACK, false, "Empty/dead connection flood"),
    ATTACK_LOGIN_FLOOD(State.ATTACK, false, "Login bot flood"),
    ATTACK_PING_FLOOD(State.ATTACK, false, "Excessive status ping flood"),
    ATTACK_INVALID_FLOOD(State.ATTACK, false, "Malformed packet/scanner flood"),
    ATTACK_SUBNET_BOTNET(State.ATTACK, false, "Distributed subnet botnet flood");

    private final State state;
    private final boolean benign;
    private final String description;

    TrafficClass(State state, boolean benign, String description) {
        this.state = state;
        this.benign = benign;
        this.description = description;
    }

    public State state() {
        return state;
    }

    public boolean isBenign() {
        return benign;
    }

    public String description() {
        return description;
    }
}
