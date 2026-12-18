package alix.common.connection.vpn.impl;

import alix.common.connection.vpn.check.CheckResultHolder;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.proxy.ProxyCheck;
import alix.common.connection.vpn.proxy.ProxyCheckType;
import alix.common.connection.vpn.proxy.ProxyType;
import alix.common.connection.vpn.utils.DynamicMonthlyRateLimiter;
import alix.common.utils.file.managers.RateLimitersFileManager;
import com.google.gson.JsonObject;

public final class KauriImpl implements ProxyCheck {

    // 20,000 queries per month
    private final DynamicMonthlyRateLimiter rateLimiter = RateLimitersFileManager.register(this.type(), new DynamicMonthlyRateLimiter(20_000));

    @Override
    public CheckResultHolder isProxy(String address) {
        if (!rateLimiter.tryAcquire())
            return CheckResultHolder.unavailable("local monthly rate limit exceeded (20000/month)");

        ProxyCheck.JsonObjectResult res = ProxyCheck.fetchJsonObject("https://funkemunky.cc/vpn?ip=" + address);
        if (!res.isSuccess())
            return CheckResultHolder.unavailable(res.failureReason());

        JsonObject obj = res.json();

        // Sync our local rate limit counter with the definitive API value
        if (ProxyCheck.has(obj, "queriesLeft")) {
            rateLimiter.sync(obj.get("queriesLeft").getAsInt());
        }

        if (!ProxyCheck.has(obj, "proxy"))
            return CheckResultHolder.unavailable(() -> "missing 'proxy' in response: " + ProxyCheck.summarize(obj));

        boolean isProxy = obj.get("proxy").getAsBoolean();
        IPInfo.Builder builder = new IPInfo.Builder(address, this.type())
                .proxy(isProxy);

        if (ProxyCheck.has(obj, "countryName")) {
            String country = obj.get("countryName").getAsString();
            if (!"unknown".equalsIgnoreCase(country)) builder.country(country);
        }

        if (ProxyCheck.has(obj, "isp")) {
            String isp = obj.get("isp").getAsString();
            if (!"unknown".equalsIgnoreCase(isp)) builder.isp(isp);
        } else if (ProxyCheck.has(obj, "organization")) {
            // Fallback to organization if ISP is missing or 'unknown'
            String org = obj.get("organization").getAsString();
            if (!"unknown".equalsIgnoreCase(org)) builder.isp(org);
        }

        if (ProxyCheck.has(obj, "asn")) {
            String asn = obj.get("asn").getAsString();
            if (!"unknown".equalsIgnoreCase(asn)) {
                builder.asn(asn.startsWith("AS") ? asn : "AS" + asn);
            }
        }

        // Kauri does not currently specify proxy subtypes, so we fall back to generic types
        builder.proxyType(isProxy ? ProxyType.PROXY : ProxyType.NOT_A_PROXY);

        IPInfo info = builder.build();
        return isProxy ? CheckResultHolder.proxy(info) : CheckResultHolder.nonProxy(info);
    }

    @Override
    public ProxyCheckType type() {
        return ProxyCheckType.KAURI;
    }
}