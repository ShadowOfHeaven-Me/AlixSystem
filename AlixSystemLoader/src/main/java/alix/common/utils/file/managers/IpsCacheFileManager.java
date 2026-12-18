package alix.common.utils.file.managers;

import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.proxy.ProxyCheckType;
import alix.common.data.PersistentUserData;
import alix.common.data.file.UserFileManager;
import alix.common.messages.Messages;
import alix.common.utils.file.types.IPsCacheFile;
import io.netty.util.NetUtil;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.function.BiConsumer;

public final class IpsCacheFileManager {

    private static final IPsCacheFile file = new IPsCacheFile();

    public static void add(InetAddress ip, IPInfo ipInfo) {
        file.getMap().put(ip, ipInfo);
    }

    public static IPInfo getInfo(InetAddress ip) {
        return file.getMap().get(ip);
    }

    public static <T> boolean sendDebugInfo(T sender, String rawTarget, InetAddress onlineFallbackIp, BiConsumer<T, String> sendMessage) {
        String target = rawTarget != null ? rawTarget.trim() : "";
        if (target.isEmpty()) {
            sendMessage.accept(sender, Messages.get("as-ipinfo-not-found", rawTarget));
            return false;
        }

        PersistentUserData data = findUser(target);
        InetAddress ip;
        String resolvedFromUser = null;

        if (data != null) {
            ip = data.getSavedIP();
            if (ip.equals(PersistentUserData.UNKNOWN_IP) && onlineFallbackIp != null) {
                ip = onlineFallbackIp;
            }
            resolvedFromUser = data.getName();
        } else if (onlineFallbackIp != null) {
            ip = onlineFallbackIp;
            resolvedFromUser = target;
        } else {
            byte[] literalBytes = NetUtil.createByteArrayFromIpAddressString(target);
            if (literalBytes == null) {
                sendMessage.accept(sender, Messages.get("as-ipinfo-not-found", target));
                return false;
            }
            try {
                ip = InetAddress.getByAddress(literalBytes);
            } catch (UnknownHostException e) {
                sendMessage.accept(sender, Messages.get("as-ipinfo-not-found", target));
                return false;
            }
        }

        IPInfo info = getInfo(ip);
        String ipAddress = ip.getHostAddress();
        if (info == null) {
            if (resolvedFromUser != null) {
                sendMessage.accept(sender, Messages.get("as-ipinfo-not-cached-user", resolvedFromUser, ipAddress));
            } else {
                sendMessage.accept(sender, Messages.get("as-ipinfo-not-cached-ip", ipAddress));
            }
            return true;
        }

        sendMessage.accept(sender, "");
        if (resolvedFromUser != null) {
            sendMessage.accept(sender, Messages.get("as-ipinfo-header-user", ipAddress, resolvedFromUser));
        } else {
            sendMessage.accept(sender, Messages.get("as-ipinfo-header", ipAddress));
        }

        String provider = valueOrUnknown(info.getProviderName());
        ProxyCheckType checkType = info.getCheckType();
        if (checkType != null) {
            provider += " " + Messages.get("as-ipinfo-internal-confidence", checkType.getInternalConfidence());
        }

        sendMessage.accept(sender, Messages.get("as-ipinfo-provider", provider));
        sendMessage.accept(sender, Messages.get("as-ipinfo-country", valueOrUnknown(info.getCountry())));
        sendMessage.accept(sender, Messages.get("as-ipinfo-isp", valueOrUnknown(info.getIsp())));
        sendMessage.accept(sender, Messages.get("as-ipinfo-asn", valueOrUnknown(info.getAsn())));
        sendMessage.accept(sender, Messages.get("as-ipinfo-proxy",
                formatTriState(info.isProxy()),
                info.getProxyType() != null ? info.getProxyType().name() : "Unknown"));
        sendMessage.accept(sender, Messages.get("as-ipinfo-flags-network",
                formatTriState(info.isVpn()),
                formatTriState(info.isTor()),
                formatTriState(info.isHosting())));
        sendMessage.accept(sender, Messages.get("as-ipinfo-flags-threat",
                formatTriState(info.isScraper()),
                formatTriState(info.isCompromised()),
                formatTriState(info.isHasAttackHistory())));
        sendMessage.accept(sender, Messages.get("as-ipinfo-scores", info.getRiskScore(), info.getConfidenceScore()));
        sendMessage.accept(sender, "");
        return true;
    }

    private static PersistentUserData findUser(String target) {
        PersistentUserData exact = UserFileManager.get(target);
        if (exact != null) return exact;

        for (PersistentUserData d : UserFileManager.getAllData()) {
            if (d.getName().equalsIgnoreCase(target)) {
                return d;
            }
        }
        return null;
    }

    private static String valueOrUnknown(String val) {
        return val == null || val.isBlank() ? "Unknown" : val;
    }

    private static String formatTriState(Boolean val) {
        if (val == null) return Messages.get("as-ipinfo-bool-null");
        return Messages.get(val ? "as-ipinfo-bool-true" : "as-ipinfo-bool-false");
    }

    public static void save() {
        file.save();
    }

    static {
        file.load();
    }

    public static void init() {
    }
}