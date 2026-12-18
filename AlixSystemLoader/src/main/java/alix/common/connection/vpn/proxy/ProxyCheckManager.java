package alix.common.connection.vpn.proxy;

import alix.common.connection.profiler.ConnectionStage;
import alix.common.connection.profiler.LimboJoinProfiler;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.check.CheckComposer;
import alix.common.connection.vpn.impl.*;
import alix.common.utils.file.managers.IpsCacheFileManager;
import io.netty.channel.Channel;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class ProxyCheckManager {

    // ip -> ip info
    private static final Map<String, CheckComposer> inFlightRequests = new ConcurrentHashMap<>();

    public static final List<ProxyCheck> PROVIDERS = List.of(
            new IPAPIImpl(),//45 req/min
            new IPApiIsImpl(),//1000/day
            new ProxyCheckIOImpl(),//100/day for unregistered, 1000/day with an api key
            new IP2ProxyImpl(),//1000/day
            new VPNDetectionImpl(),//no limits?
            new PaperStreamIntelImpl()//1000/min
            //new KauriImpl()//20,000/month
    );

    public static void checkIp(Channel channel, InetAddress ip, String strAddress, Consumer<IPInfo> callback) {
        IPInfo cached = IpsCacheFileManager.getInfo(ip);
        if (cached != null) {
            callback.accept(cached);
            return;
        }

        LimboJoinProfiler.update(channel, ConnectionStage.VPN_BLOCKING_REQUESTED);

        // Deduplicate ongoing requests for the same IP address
        inFlightRequests.computeIfAbsent(strAddress, CheckComposer::new).compose(info -> {
            if (info != null) IpsCacheFileManager.add(ip, info);
            callback.accept(info);
            inFlightRequests.remove(strAddress);
        });
    }

    public static void isProxy(Channel channel, InetAddress ip, String strAddress, Consumer<Boolean> isProxyCallback) {
        checkIp(channel, ip, strAddress, info -> isProxyCallback.accept(info != null && info.isProxy()));
    }
}