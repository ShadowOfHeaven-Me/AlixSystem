package alix.common.connection.vpn.proxy;

import alix.common.connection.vpn.check.CheckComposer;
import alix.common.connection.vpn.check.CheckResultHolder;
import alix.common.utils.i18n.HttpsHandler;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

public interface ProxyCheck {

    CheckResultHolder isProxy(String address);

    ProxyCheckType type();

    static JsonElement getResponse(String urlLink) {
        return HttpsHandler.getResponse(urlLink);
    }

    record JsonObjectResult(JsonObject json, String failureReason) {
        public boolean isSuccess() {
            return json != null;
        }
    }

    /**
     * Fetches a JSON object from {@code urlLink}, preserving exact HTTP/network/JSON failure reasons
     * when {@link CheckComposer#DEBUG} is enabled.
     */
    static JsonObjectResult fetchJsonObject(String urlLink) {
        HttpsHandler.JsonResponse response = HttpsHandler.readJsonResponse(urlLink, CheckComposer.DEBUG);
        JsonElement element = response.element();
        if (element == null) {
            return new JsonObjectResult(null, response.failureReason());
        }
        if (!element.isJsonObject()) {
            return new JsonObjectResult(null, CheckComposer.DEBUG
                    ? "expected JSON object, got " + element.getClass().getSimpleName() + ": " + summarize(element)
                    : null);
        }
        return new JsonObjectResult(element.getAsJsonObject(), null);
    }

    static String summarize(JsonElement element) {
        if (element == null) return "null";
        String raw = element.toString().replaceAll("\\s+", " ").trim();
        int maxLen = 256;
        return raw.length() <= maxLen ? raw : raw.substring(0, maxLen) + "...";
    }

    /**
     * @return true if {@code key} is present in {@code obj} AND its value isn't JSON null. {@link
     * JsonObject#has} alone only checks presence - a third-party API returning an explicit null for a
     * field it doesn't have data for on some IPs (common: country/ISP/ASN lookups) still counts as
     * "present" to has(), and calling e.g. getAsString() on that null value throws
     * UnsupportedOperationException rather than returning null.
     */
    static boolean has(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull();
    }
}