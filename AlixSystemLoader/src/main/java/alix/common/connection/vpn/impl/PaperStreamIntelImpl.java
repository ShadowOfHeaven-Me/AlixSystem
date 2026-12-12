package alix.common.connection.vpn.impl;

import alix.common.connection.vpn.CheckResultHolder;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.ProxyCheck;
import alix.common.connection.vpn.ProxyType;
import alix.common.connection.vpn.utils.RateLimiter;
import alix.common.connection.vpn.utils.SlidingWindowRateLimiter;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.concurrent.TimeUnit;

public final class PaperStreamIntelImpl implements ProxyCheck {

    private final RateLimiter rateLimiter = new SlidingWindowRateLimiter(900, 1, TimeUnit.MINUTES);

    @Override
    public CheckResultHolder isProxy(String address) {
        if (!rateLimiter.tryAcquire()) return CheckResultHolder.UNAVAILABLE;

        JsonElement out = ProxyCheck.getResponse("https://intel.paperstream.dev/v1/ip/" + address);
        if (out == null || !out.isJsonObject()) return CheckResultHolder.UNAVAILABLE;

        JsonObject root = out.getAsJsonObject();
        if (!ProxyCheck.has(root, "vpn")) return CheckResultHolder.UNAVAILABLE;

        IPInfo.Builder builder = new IPInfo.Builder(address, "PaperStream Intel");

        boolean isVpn = root.get("vpn").getAsBoolean();
        boolean isTor = ProxyCheck.has(root, "tor") && root.get("tor").getAsBoolean();
        boolean isPublicProxy = ProxyCheck.has(root, "proxy") && root.get("proxy").getAsBoolean();
        boolean isHosting = ProxyCheck.has(root, "hosting") && root.get("hosting").getAsBoolean();
        boolean isProxyFlag = isVpn || isTor || isPublicProxy;

        builder.proxy(isProxyFlag)
                .isTor(isTor)
                .isVpn(isVpn)
                .isHosting(isHosting);

        if (ProxyCheck.has(root, "score")) builder.riskScore(root.get("score").getAsInt());
        if (ProxyCheck.has(root, "country")) builder.country(root.get("country").getAsString());
        if (ProxyCheck.has(root, "as_name")) builder.isp(root.get("as_name").getAsString());
        if (ProxyCheck.has(root, "asn")) builder.asn("AS" + root.get("asn").getAsLong());

        ProxyType type = ProxyType.NOT_A_PROXY;
        if (isTor) type = ProxyType.TOR;
        else if (isVpn) type = ProxyType.VPN;
        else if (isPublicProxy) type = ProxyType.PUBLIC_PROXY;
        else if (isHosting) type = ProxyType.DATACENTER;
        builder.proxyType(type);

        IPInfo info = builder.build();
        return isProxyFlag ? CheckResultHolder.proxy(info) : CheckResultHolder.nonProxy(info);
    }
}
