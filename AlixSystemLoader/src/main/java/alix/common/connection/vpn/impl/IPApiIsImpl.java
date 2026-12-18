package alix.common.connection.vpn.impl;

import alix.common.connection.vpn.check.CheckResultHolder;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.proxy.ProxyCheck;
import alix.common.connection.vpn.proxy.ProxyCheckType;
import alix.common.connection.vpn.proxy.ProxyType;
import alix.common.connection.vpn.utils.DailyUTCRateLimiter;
import alix.common.connection.vpn.utils.RateLimiter;
import alix.common.utils.file.managers.RateLimitersFileManager;
import com.google.gson.JsonObject;

public final class IPApiIsImpl implements ProxyCheck {

    private final RateLimiter rateLimiter = RateLimitersFileManager.register(this.type(), new DailyUTCRateLimiter(1000));

    @Override
    public CheckResultHolder isProxy(String address) {
        if (!rateLimiter.tryAcquire())
            return CheckResultHolder.unavailable("local daily rate limit exceeded (1000/day)");

        ProxyCheck.JsonObjectResult res = ProxyCheck.fetchJsonObject("https://api.ipapi.is/?q=" + address);
        if (!res.isSuccess())
            return CheckResultHolder.unavailable(res.failureReason());

        JsonObject root = res.json();
        if (ProxyCheck.has(root, "error"))
            return CheckResultHolder.unavailable(() -> "API error in response: " + ProxyCheck.summarize(root));
        IPInfo.Builder builder = new IPInfo.Builder(address, this.type());

        boolean isTor = ProxyCheck.has(root, "is_tor") && root.get("is_tor").getAsBoolean();
        boolean isVpn = ProxyCheck.has(root, "is_vpn") && root.get("is_vpn").getAsBoolean();
        boolean isHosting = ProxyCheck.has(root, "is_datacenter") && root.get("is_datacenter").getAsBoolean();
        boolean isAbuser = ProxyCheck.has(root, "is_abuser") && root.get("is_abuser").getAsBoolean();
        boolean isProxyFlag = (ProxyCheck.has(root, "is_proxy") && root.get("is_proxy").getAsBoolean()) || isTor || isVpn || isHosting;

        builder.proxy(isProxyFlag)
                .isTor(isTor)
                .isVpn(isVpn)
                .isHosting(isHosting);

        // Treat their generic abuser flag equivalently to compromised/attack history risk mapping
        if (isAbuser) {
            builder.isCompromised(true);
            builder.riskScore(100);
        }

        if (root.has("location") && root.get("location").isJsonObject()) {
            JsonObject loc = root.getAsJsonObject("location");
            if (ProxyCheck.has(loc, "country")) builder.country(loc.get("country").getAsString());
        }

        if (root.has("company") && root.get("company").isJsonObject()) {
            JsonObject comp = root.getAsJsonObject("company");
            if (ProxyCheck.has(comp, "name")) builder.isp(comp.get("name").getAsString());
        }

        if (root.has("asn") && root.get("asn").isJsonObject()) {
            JsonObject asnObj = root.getAsJsonObject("asn");
            if (ProxyCheck.has(asnObj, "asn")) builder.asn("AS" + asnObj.get("asn").getAsInt());
        }

        ProxyType type = ProxyType.NOT_A_PROXY;
        if (isTor) type = ProxyType.TOR;
        else if (isVpn) type = ProxyType.VPN;
        else if (isHosting) type = ProxyType.DATACENTER;
        else if (isProxyFlag) type = ProxyType.PUBLIC_PROXY;
        builder.proxyType(type);

        IPInfo info = builder.build();
        return isProxyFlag ? CheckResultHolder.proxy(info) : CheckResultHolder.nonProxy(info);
    }

    @Override
    public ProxyCheckType type() {
        return ProxyCheckType.IP_API_IS;
    }
}