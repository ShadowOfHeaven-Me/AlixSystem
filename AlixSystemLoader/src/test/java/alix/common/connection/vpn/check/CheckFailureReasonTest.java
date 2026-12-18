package alix.common.connection.vpn.check;

import alix.common.utils.i18n.HttpsHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class CheckFailureReasonTest {

    @Test
    void unavailableCarriesFailureReasonWhenDebugEnabled() {
        CheckResultHolder holder = CheckResultHolder.unavailable("local rate limit exceeded");
        assertEquals(CheckResult.UNAVAILABLE, holder.getStatus());
        assertEquals("local rate limit exceeded", holder.getFailureReason());

        CheckResultHolder supplied = CheckResultHolder.unavailable(() -> "supplied reason");
        assertEquals(CheckResult.UNAVAILABLE, supplied.getStatus());
        assertEquals("supplied reason", supplied.getFailureReason());
    }

    @Test
    void readJsonResponseCapturesHttpErrorAndNetworkFailure() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port;
        try {
            server.createContext("/rate-limit", exchange -> {
                byte[] body = "{\"error\":\"daily quota reached\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(429, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            server.start();
            port = server.getAddress().getPort();

            HttpsHandler.JsonResponse rateLimit = HttpsHandler.readJsonResponse("http://127.0.0.1:" + port + "/rate-limit", true);
            assertNull(rateLimit.element());
            assertNotNull(rateLimit.failureReason());
            assertTrue(rateLimit.failureReason().contains("429"), rateLimit.failureReason());
            assertTrue(rateLimit.failureReason().contains("daily quota reached"), rateLimit.failureReason());

            HttpsHandler.JsonResponse noDebug = HttpsHandler.readJsonResponse("http://127.0.0.1:" + port + "/rate-limit", false);
            assertNull(noDebug.element());
            assertNull(noDebug.failureReason());
        } finally {
            server.stop(0);
        }

        // Connection refused after server stopped
        HttpsHandler.JsonResponse refused = HttpsHandler.readJsonResponse("http://127.0.0.1:" + port + "/rate-limit", true);
        assertNull(refused.element());
        assertNotNull(refused.failureReason());
        assertTrue(refused.failureReason().contains("ConnectException"), refused.failureReason());
    }
}
