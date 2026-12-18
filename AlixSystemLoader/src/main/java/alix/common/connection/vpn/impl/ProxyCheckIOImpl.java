package alix.common.connection.vpn.impl;

import alix.common.connection.vpn.check.CheckResultHolder;
import alix.common.connection.vpn.IPInfo;
import alix.common.connection.vpn.proxy.ProxyCheck;
import alix.common.connection.vpn.proxy.ProxyCheckType;
import alix.common.connection.vpn.proxy.ProxyType;
import alix.common.connection.vpn.utils.DailyUTCRateLimiter;
import alix.common.connection.vpn.utils.RateLimiter;
import alix.common.utils.file.managers.RateLimitersFileManager;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

public final class ProxyCheckIOImpl implements ProxyCheck {

    // ProxyCheck explicitly requests a cap of 100/day on the free tier, resetting at UTC 0:00
    private final RateLimiter rateLimiter = RateLimitersFileManager.register(this.type(), new DailyUTCRateLimiter(100));

    @Override
    public CheckResultHolder isProxy(String address) {
        if (!rateLimiter.tryAcquire())
            return CheckResultHolder.unavailable("local daily rate limit exceeded (100/day)");

        ProxyCheck.JsonObjectResult res = ProxyCheck.fetchJsonObject("https://proxycheck.io/v3/" + address);
        if (!res.isSuccess())
            return CheckResultHolder.unavailable(res.failureReason());

        JsonObject root = res.json();

        if (!ProxyCheck.has(root, "status") || !"ok".equalsIgnoreCase(root.get("status").getAsString())) {
            return CheckResultHolder.unavailable(() -> "unexpected status in response: " + ProxyCheck.summarize(root));
        }

        JsonElement ipElement = root.get(address);
        if (ipElement == null || !ipElement.isJsonObject())
            return CheckResultHolder.unavailable(() -> "missing or non-object IP entry '" + address + "' in response: " + ProxyCheck.summarize(root));

        JsonObject ipObj = ipElement.getAsJsonObject();
        IPInfo.Builder builder = new IPInfo.Builder(address, this.type());

        // 1. Network / ISP
        if (ipObj.has("network") && ipObj.get("network").isJsonObject()) {
            JsonObject network = ipObj.getAsJsonObject("network");
            if (ProxyCheck.has(network, "asn")) builder.asn(network.get("asn").getAsString());
            if (ProxyCheck.has(network, "provider")) builder.isp(network.get("provider").getAsString());
        }

        // 2. Location
        if (ipObj.has("location") && ipObj.get("location").isJsonObject()) {
            JsonObject loc = ipObj.getAsJsonObject("location");
            if (ProxyCheck.has(loc, "country_name")) builder.country(loc.get("country_name").getAsString());
        }

        // 3. Detections
        boolean proxyFlag = false;
        if (ipObj.has("detections") && ipObj.get("detections").isJsonObject()) {
            JsonObject det = ipObj.getAsJsonObject("detections");

            boolean isProxy = ProxyCheck.has(det, "proxy") && det.get("proxy").getAsBoolean();
            boolean isVpn = ProxyCheck.has(det, "vpn") && det.get("vpn").getAsBoolean();
            boolean isTor = ProxyCheck.has(det, "tor") && det.get("tor").getAsBoolean();
            boolean isScraper = ProxyCheck.has(det, "scraper") && det.get("scraper").getAsBoolean();
            boolean isCompromised = ProxyCheck.has(det, "compromised") && det.get("compromised").getAsBoolean();
            boolean isHosting = ProxyCheck.has(det, "hosting") && det.get("hosting").getAsBoolean();

            proxyFlag = isProxy || isVpn || isTor || isScraper || isCompromised || isHosting;

            builder.proxy(proxyFlag)
                    .isVpn(isVpn)
                    .isTor(isTor)
                    .isScraper(isScraper)
                    .isCompromised(isCompromised)
                    .isHosting(isHosting);

            if (ProxyCheck.has(det, "risk")) builder.riskScore(det.get("risk").getAsInt());
            if (ProxyCheck.has(det, "confidence")) builder.confidenceScore(det.get("confidence").getAsInt());

            // Primary ProxyType assignment
            ProxyType type = ProxyType.NOT_A_PROXY;
            if (isTor) type = ProxyType.TOR;
            else if (isScraper) type = ProxyType.SCRAPER;
            else if (isCompromised) type = ProxyType.COMPROMISED;
            else if (isVpn) type = ProxyType.VPN;
            else if (isHosting) type = ProxyType.DATACENTER;
            else if (isProxy) type = ProxyType.PUBLIC_PROXY;

            builder.proxyType(type);
        }

        // 4. Attack History Count
        if (ipObj.has("attack_history") && ipObj.get("attack_history").isJsonObject()) {
            //JsonObject attacks = ipObj.getAsJsonObject("attack_history");
            builder.hasAttackHistory(true);
        }

        IPInfo info = builder.build();
        return proxyFlag ? CheckResultHolder.proxy(info) : CheckResultHolder.nonProxy(info);
    }

    @Override
    public ProxyCheckType type() {
        return ProxyCheckType.PROXY_CHECK_IO;
    }
}