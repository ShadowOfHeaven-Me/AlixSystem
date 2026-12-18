package alix.common.connection.vpn.proxy;

public enum ProxyCheckType {

    // Unauthenticated ip2location.io/?ip= only flags basic public proxies (PUB) and misses most VPNs/Tor/DCs,
    // though its geolocation/ASN is accurate and false positives are very low.
    IP2PROXY(55, "IP2Location"),
    // Primarily a geolocation API; reliable hosting/ASN/country flags, but basic/lagging VPN detection and HTTP-only.
    IP_API(50, "ip-api.com"),
    // Dedicated threat-intel API using active VPN exit-node enumeration and granular ASN tracking; full payload free.
    IP_API_IS(92, "ipapi.is"),
    // Indie Minecraft-focused API; binary-only response, sparse metadata, and ~3.2% false-positive rate in benchmarks.
    KAURI(40, "Kauri (Funkemunky)"),
    // Dedicated v3 proxy/VPN/threat engine (honeypots, active checks, risk/confidence, attack history).
    PROXY_CHECK_IO(88, "proxycheck.io (v3)"),
    // Dedicated VPN/Tor/relay detector, but a newer indie service (2025) lacking public benchmarks and with unauthenticated tier limits.
    VPN_DETECTION_IO(58, "vpndetection.io"),
    // Indie Minecraft-oriented daily aggregated & crowdsourced feed (ProxyShield); multi-flag but less authoritative.
    PAPERSTREAM(45, "PaperStream Intel");

    private final int internalConfidence;
    private final String providerName;

    ProxyCheckType(int internalConfidence, String providerName) {
        this.internalConfidence = internalConfidence;
        this.providerName = providerName;
    }

    public int getInternalConfidence() {
        return internalConfidence;
    }

    public String getProviderName() {
        return providerName;
    }

    public static ProxyCheckType fromProviderName(String providerName) {
        if (providerName == null || providerName.isEmpty()) return null;
        for (ProxyCheckType type : values()) {
            if (type.providerName.equalsIgnoreCase(providerName)) {
                return type;
            }
        }
        return null;
    }
}