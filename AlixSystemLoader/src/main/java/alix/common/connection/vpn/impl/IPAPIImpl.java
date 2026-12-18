package alix.common.connection.vpn.impl;

import alix.common.connection.vpn.check.CheckResultHolder;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.proxy.ProxyCheck;
import alix.common.connection.vpn.proxy.ProxyCheckType;
import alix.common.connection.vpn.proxy.ProxyType;
import alix.common.connection.vpn.utils.SlidingWindowRateLimiter;
import alix.common.connection.vpn.utils.RateLimiter;
import alix.common.utils.file.managers.RateLimitersFileManager;
import com.google.gson.JsonObject;

import java.util.concurrent.TimeUnit;

public final class IPAPIImpl implements ProxyCheck {

    // 45 req/min
    private final RateLimiter rateLimiter = RateLimitersFileManager.register(this.type(), new SlidingWindowRateLimiter(45, 1, TimeUnit.MINUTES));

    @Override
    public CheckResultHolder isProxy(String address) {
        if (!rateLimiter.tryAcquire())
            return CheckResultHolder.unavailable("local rate limit exceeded (45/min)");

        ProxyCheck.JsonObjectResult res = ProxyCheck.fetchJsonObject("http://ip-api.com/json/" + address + "?fields=status,message,country,isp,as,proxy,hosting");
        if (!res.isSuccess())
            return CheckResultHolder.unavailable(res.failureReason());

        JsonObject obj = res.json();
        if (!ProxyCheck.has(obj, "status") || !"success".equals(obj.get("status").getAsString()))
            return CheckResultHolder.unavailable(() -> "unexpected status in response: " + ProxyCheck.summarize(obj));

        boolean isProxyFlag = ProxyCheck.has(obj, "proxy") && obj.get("proxy").getAsBoolean();
        boolean isHosting = ProxyCheck.has(obj, "hosting") && obj.get("hosting").getAsBoolean();
        boolean isBad = isProxyFlag || isHosting;

        IPInfo.Builder builder = new IPInfo.Builder(address, this.type())
                .proxy(isBad)
                .isHosting(isHosting)
                .isVpn(isProxyFlag && !isHosting);

        if (ProxyCheck.has(obj, "country")) builder.country(obj.get("country").getAsString());
        if (ProxyCheck.has(obj, "isp")) builder.isp(obj.get("isp").getAsString());
        if (ProxyCheck.has(obj, "as")) builder.asn(obj.get("as").getAsString());

        if (isHosting) builder.proxyType(ProxyType.DATACENTER);
        else if (isProxyFlag) builder.proxyType(ProxyType.VPN);
        else builder.proxyType(ProxyType.NOT_A_PROXY);

        IPInfo info = builder.build();
        return isBad ? CheckResultHolder.proxy(info) : CheckResultHolder.nonProxy(info);
    }

    @Override
    public ProxyCheckType type() {
        return ProxyCheckType.IP_API;
    }
}