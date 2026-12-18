package alix.common.connection.vpn.check.resolver;

import alix.common.connection.vpn.IPInfo;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Picks the IPInfo most likely to be accurate out of several provider answers.
 * <p>
 * 1. Every field gets a trust-weighted consensus (weight = internalConfidence()).
 * 2. Every IPInfo is scored by how well it agrees with that consensus, scaled by its own trust.
 * 3. The best-scoring IPInfo is returned; any field it lacks is filled in from the consensus.
 * <p>
 * Must live in the same package as IPInfo (its constructor is package-private; we go through Builder).
 */
public final class IPInfoResolver {

    private static final Pattern ASN = Pattern.compile("^(?:AS)?\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

    private IPInfoResolver() {
    }

    public static IPInfo resolve(IPInfo[] input) {
        if (input == null) return null;
        IPInfo[] infos = Arrays.stream(input).filter(Objects::nonNull).toArray(IPInfo[]::new);
        if (infos.length == 0) return null;
        if (infos.length == 1) return infos[0];

        Consensus c = Consensus.of(infos);

        IPInfo best = infos[0];
        double bestScore = -1;
        for (IPInfo info : infos) {
            double s = score(info, c);
            if (s > bestScore) {
                bestScore = s;
                best = info;
            }
        }

        return new IPInfo.Builder(best.getIp(), best.getProviderName())
                .proxy(or(best.isProxy(), c.proxy))
                .isVpn(or(best.isVpn(), c.vpn))
                .isTor(or(best.isTor(), c.tor))
                .isScraper(or(best.isScraper(), c.scraper))
                .isCompromised(or(best.isCompromised(), c.compromised))
                .isHosting(or(best.isHosting(), c.hosting))
                .country(known(best.getCountry()) ? best.getCountry() : c.country)
                .asn(known(best.getAsn()) ? best.getAsn() : c.asn)
                .isp(known(best.getIsp()) ? best.getIsp() : c.isp)
                // these can't be "missing" (primitives / defaulted enum), so they come from the winner as-is
                .proxyType(best.getProxyType())
                .riskScore(best.getRiskScore())
                .confidenceScore(best.getConfidenceScore())
                .hasAttackHistory(best.isHasAttackHistory())
                .build();
    }



    private static double score(IPInfo i, Consensus c) {
        int[] r = {
                cmp(i.isProxy(), c.proxy),
                cmp(i.isVpn(), c.vpn),
                cmp(i.isTor(), c.tor),
                cmp(i.isScraper(), c.scraper),
                cmp(i.isCompromised(), c.compromised),
                cmp(i.isHosting(), c.hosting),
                cmp(normCountry(i.getCountry()), c.country),
                cmp(normAsn(i.getAsn()), c.asn)
        };
        int checked = 0, matched = 0;
        for (int x : r) {
            if (x != 0) checked++;
            if (x > 0) matched++;
        }
        return weight(i) * (matched + 1.0) / (checked + 2.0);
    }

    /** 0 = can't compare (missing on either side), 1 = agrees, -1 = disagrees. */
    private static int cmp(Object value, Object consensus) {
        if (value == null || consensus == null) return 0;
        return value.equals(consensus) ? 1 : -1;
    }

    // -------------------------------------------------------------- consensus

    private record Consensus(Boolean proxy, Boolean vpn, Boolean tor, Boolean scraper,
                             Boolean compromised, Boolean hosting,
                             String country, String asn, String isp) {
        static Consensus of(IPInfo[] infos) {
            return new Consensus(
                    vote(infos, IPInfo::isProxy),
                    vote(infos, IPInfo::isVpn),
                    vote(infos, IPInfo::isTor),
                    vote(infos, IPInfo::isScraper),
                    vote(infos, IPInfo::isCompromised),
                    vote(infos, IPInfo::isHosting),
                    vote(infos, i -> normCountry(i.getCountry())),
                    vote(infos, i -> normAsn(i.getAsn())),
                    // ISP names rarely match exactly between providers, so this usually just
                    // resolves to the most trusted provider that has one
                    vote(infos, i -> known(i.getIsp()) ? i.getIsp().trim() : null));
        }
    }

    /**
     * Trust-weighted vote among non-null values. Returns null if nobody has the field.
     * Ties go to the value backed by the single most trusted provider.
     */
    private static <T> T vote(IPInfo[] infos, Function<IPInfo, T> getter) {
        Map<T, double[]> votes = new HashMap<>(); // value -> {total weight, strongest single voter}
        for (IPInfo info : infos) {
            T v = getter.apply(info);
            if (v == null) continue;
            double w = weight(info);
            double[] e = votes.computeIfAbsent(v, k -> new double[2]);
            e[0] += w;
            e[1] = Math.max(e[1], w);
        }

        T best = null;
        double[] bestE = null;
        for (Map.Entry<T, double[]> en : votes.entrySet()) {
            double[] e = en.getValue();
            if (bestE == null || e[0] > bestE[0] || (e[0] == bestE[0] && e[1] > bestE[1])) {
                best = en.getKey();
                bestE = e;
            }
        }
        return best;
    }

    private static double weight(IPInfo info) {
        return Math.max(1, info.internalConfidence()); // floor of 1 so a 0-trust provider still breaks ties
    }

    private static <T> T or(T a, T b) {
        return a != null ? a : b;
    }

    private static boolean known(String s) {
        return s != null && !s.isBlank() && !s.equalsIgnoreCase("Unknown");
    }

    private static String normCountry(String s) {
        return known(s) ? s.trim().toUpperCase(Locale.ROOT) : null;
    }

    /** "13335", "as13335", "AS13335 Cloudflare, Inc." -> "AS13335" */
    private static String normAsn(String s) {
        if (!known(s)) return null;
        Matcher m = ASN.matcher(s.trim());
        return m.find() ? "AS" + m.group(1) : s.trim().toUpperCase(Locale.ROOT);
    }
}