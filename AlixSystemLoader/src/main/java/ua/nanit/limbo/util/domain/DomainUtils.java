package ua.nanit.limbo.util.domain;

import alix.common.utils.AlixCache;
import com.google.common.net.InetAddresses;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class DomainUtils {

    private static final Pattern SPECIAL_CASES = Pattern.compile(
            "^(localhost|0)$",
            Pattern.CASE_INSENSITIVE
    );

    // Standard IPv4 validation (0.0.0.0 to 255.255.255.255)
    /*private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)$"
    );*/

    private static final Pattern DOMAIN_PATTERN = Pattern.compile(
            "^(?=.{1,253}$)([a-zA-Z0-9_]([a-zA-Z0-9_-]{0,61}[a-zA-Z0-9_])?\\.)+[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$"
    );

    public static final String INVALID_HOST = "";
    private static final ParsedHost INVALID_PARSED = new ParsedHost(INVALID_HOST, null, -1, Map.of());

    //private static final Map<String, Boolean> VALIDITY_CACHE = AlixCache.newBuilder().maximumSize(512).<String, Boolean>build().asMap();
    private static final Map<String, ParsedHost> PARSED_CACHE = AlixCache.newBuilder().maximumSize(512).<String, ParsedHost>build().asMap();

    /**
     * Parsed Minecraft handshake host string, including 26.4 query parameters and pre-resolution {@code _o} address.
     */
    public record ParsedHost(String actualHost, String originalHost, int originalPort, Map<String, String> properties) {

        public boolean isValid() {
            return !INVALID_HOST.equals(this.actualHost);
        }

        public boolean hasOriginal() {
            return this.originalHost != null && this.originalPort >= 1 && this.originalPort <= 65535;
        }

        public String transferHost() {
            return this.hasOriginal() ? this.originalHost : this.actualHost;
        }
    }

    public static boolean isValidDomainOrIp(String input) {
        /*Boolean cache = VALIDITY_CACHE.get(input);
        if (cache != null)
            return cache;*/

        String host = input.trim();
        if (host.isEmpty())
            return false;

        if (host.charAt(0) == '[' && host.charAt(host.length() - 1) == ']') {
            String inner = host.substring(1, host.length() - 1);
            return !inner.isEmpty() && InetAddresses.isInetAddress(inner);
        }

        //VALIDITY_CACHE.put(input, isValid);

        return DOMAIN_PATTERN.matcher(host).matches() ||
                InetAddresses.isInetAddress(host) ||
                SPECIAL_CASES.matcher(host).matches();
    }

    public static String extractHost(String host) {
        return parseHost(host).actualHost();
    }

    public static ParsedHost parseHost(String host) {
        if (host == null || host.isEmpty())
            return INVALID_PARSED;

        return PARSED_CACHE.computeIfAbsent(host, DomainUtils::parseHost0);
    }

    private static ParsedHost parseHost0(String host) {
        int idxNull = host.indexOf('\0');
        String f = idxNull != -1 ? host.substring(0, idxNull) : host;
        if (f.isEmpty())
            return INVALID_PARSED;

        // Per 26.4 spec: split hostName at the first '?' into actualHost and query map
        int idxQm = f.indexOf('?');
        String rawHostPart = idxQm != -1 ? f.substring(0, idxQm) : f;
        String rawQueryPart = idxQm != -1 ? f.substring(idxQm + 1) : null;

        String actualHost = validateHost0(rawHostPart);
        if (INVALID_HOST.equals(actualHost))
            return INVALID_PARSED;

        if (rawQueryPart == null || rawQueryPart.isEmpty())
            return new ParsedHost(actualHost, null, -1, Map.of());

        Map<String, String> query = parseQuery0(rawQueryPart);
        String origRaw = query.remove("_o");

        String originalHost = null;
        int originalPort = -1;
        if (origRaw != null && !origRaw.isEmpty()) {
            int lastColon = origRaw.lastIndexOf(':');
            if (lastColon > 0 && lastColon < origRaw.length() - 1) {
                int parsedPort = parsePort0(origRaw.substring(lastColon + 1));
                if (parsedPort != -1) {
                    String validatedOrigHost = validateHost0(origRaw.substring(0, lastColon));
                    if (!INVALID_HOST.equals(validatedOrigHost)) {
                        originalHost = validatedOrigHost;
                        originalPort = parsedPort;
                    }
                }
            }
        }

        Map<String, String> properties = query.isEmpty() ? Map.of() : Map.copyOf(query);
        return new ParsedHost(actualHost, originalHost, originalPort, properties);
    }

    private static String validateHost0(String rawHost) {
        String extracted = extractHostOnly0(rawHost);
        return isValidDomainOrIp(extracted) ? extracted : INVALID_HOST;
    }

    private static Map<String, String> parseQuery0(String rawQuery) {
        Map<String, String> map = new LinkedHashMap<>();
        int len = rawQuery.length();
        int start = 0;
        while (start < len) {
            int amp = rawQuery.indexOf('&', start);
            int end = amp != -1 ? amp : len;
            if (end > start) {
                int eq = rawQuery.indexOf('=', start);
                String key;
                String val;
                if (eq != -1 && eq < end) {
                    key = decodeForm0(rawQuery.substring(start, eq));
                    val = decodeForm0(rawQuery.substring(eq + 1, end));
                } else {
                    key = decodeForm0(rawQuery.substring(start, end));
                    val = "";
                }
                if (key != null && val != null)
                    map.put(key, val);
            }
            start = end + 1;
        }
        return map;
    }

    private static String decodeForm0(String s) {
        if (s.isEmpty())
            return s;
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static int parsePort0(String s) {
        if (s.isEmpty() || s.length() > 5)
            return -1;
        try {
            int port = Integer.parseInt(s);
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    //per: https://github.com/MinecraftForge/MinecraftForge/blob/478d8b3f181220c9be6911311ed2177d07febc08/src/main/java/net/minecraftforge/network/NetworkContext.java#L91
    //extra info can be sent from bedrock/forge players in the host name
    static String extractHost0(String host) {
        if (host.isEmpty())
            return host;

        int idx_null = host.indexOf('\0');
        var f = idx_null != -1 ? host.substring(0, idx_null) : host;
        if (f.isEmpty())
            return INVALID_HOST;

        int idx_qm = f.indexOf('?');
        f = idx_qm != -1 ? f.substring(0, idx_qm) : f;
        return extractHostOnly0(f);
    }

    private static String extractHostOnly0(String f) {
        if (f.isEmpty())
            return INVALID_HOST;

        //handle the FQDN dot
        var out = f.charAt(f.length() - 1) == '.' ? f.substring(0, f.length() - 1) : f;
        if (out.isEmpty())
            return INVALID_HOST;

        //ipv6
        if (out.charAt(0) == '[') {
            //Support [ipv6] and [ipv6]:port
            int idx_closing_bracket = out.indexOf(']');
            if (idx_closing_bracket <= 1)
                return INVALID_HOST;
            if (idx_closing_bracket == out.length() - 1)
                return out;
            if (out.charAt(idx_closing_bracket + 1) != ':')
                return INVALID_HOST;

            return out.substring(0, idx_closing_bracket + 1);
        }

        //unbracketed ipv6 (avoid splitting at first ':')
        if (InetAddresses.isInetAddress(out))
            return out;

        //port semicolon
        int idx_semicolon = out.indexOf(':');
        return idx_semicolon != -1 ? out.substring(0, idx_semicolon) : out;
    }
}