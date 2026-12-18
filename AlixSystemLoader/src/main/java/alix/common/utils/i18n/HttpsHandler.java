package alix.common.utils.i18n;

import alix.common.utils.other.throwable.AlixException;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

public final class HttpsHandler {

    public static JsonElement getResponse(String urlLink) {
        try {
            return readURL(urlLink);
        } catch (IOException e) {
            throw new AlixException(e);
        }
    }

    public static JsonElement readURL(String urlLink) throws IOException {
        HttpURLConnection connection = null;
        try {
            JsonElement out;
            URL url = new URL(urlLink);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            if (connection.getResponseCode() == 200) {//HttpsURLConnection.HTTP_OK
                try (InputStream inputStream = connection.getInputStream()) {
                    out = new JsonParser().parse(new InputStreamReader(inputStream));
                }
            } else {
                connection.disconnect();//make sure we close the connection
                return null;//probably out of queries or maybe the server is down
            }
            return out;
        } catch (Exception e) {
            return null;//some sort of error occurred, assume the service is unavailable
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public record JsonResponse(JsonElement element, String failureReason) {
    }

    /**
     * Fetches and parses JSON from {@code urlLink}, capturing HTTP status/body or exception details
     * when {@code includeFailureReason} is {@code true}.
     */
    public static JsonResponse readJsonResponse(String urlLink, boolean includeFailureReason) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(urlLink);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            int statusCode = connection.getResponseCode();
            if (statusCode == HttpURLConnection.HTTP_OK) {
                try (InputStream inputStream = connection.getInputStream()) {
                    JsonElement out = new JsonParser().parse(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
                    if (out == null) {
                        return new JsonResponse(null, includeFailureReason ? "empty response body (HTTP 200)" : null);
                    }
                    return new JsonResponse(out, null);
                }
            }
            if (!includeFailureReason) {
                return new JsonResponse(null, null);
            }
            String statusMsg = connection.getResponseMessage();
            String errorBody = readSnippet(connection.getErrorStream(), 256);
            StringBuilder reason = new StringBuilder("HTTP ").append(statusCode);
            if (statusMsg != null && !statusMsg.isEmpty()) {
                reason.append(' ').append(statusMsg);
            }
            if (errorBody != null && !errorBody.isEmpty()) {
                reason.append(": ").append(errorBody);
            }
            return new JsonResponse(null, reason.toString());
        } catch (Exception e) {
            if (!includeFailureReason) {
                return new JsonResponse(null, null);
            }
            String msg = e.getMessage();
            return new JsonResponse(null, e.getClass().getSimpleName() + (msg != null && !msg.isEmpty() ? ": " + msg : ""));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readSnippet(InputStream stream, int maxChars) {
        if (stream == null) return null;
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            char[] buf = new char[Math.min(maxChars, 256)];
            StringBuilder sb = new StringBuilder();
            int read;
            boolean truncated = false;
            while (sb.length() < maxChars && (read = reader.read(buf, 0, Math.min(buf.length, maxChars - sb.length()))) != -1) {
                sb.append(buf, 0, read);
            }
            if (sb.length() >= maxChars && reader.read() != -1) {
                truncated = true;
            }
            String collapsed = sb.toString().replaceAll("\\s+", " ").trim();
            if (collapsed.isEmpty()) return null;
            return truncated ? collapsed + "..." : collapsed;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static String getHtmlResponse(String uri) {
        try {
            URL url = new URL(uri);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            try (InputStream is = connection.getInputStream()) {
                StringBuilder response = new StringBuilder();
                try (Scanner scanner = new Scanner(is)) {
                    while (scanner.hasNextLine()) {
                        response.append(scanner.nextLine());
                    }
                }
                return response.toString();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return null;
    }

    public static String getUrlResponse(String url, String jsonInputString) {
        try {
            URL urlObj = new URL(url);
            HttpURLConnection conn = (HttpURLConnection) urlObj.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setDoOutput(true);


            try (OutputStream os = conn.getOutputStream()) {
                byte[] input = jsonInputString.getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }

            StringBuilder response = new StringBuilder();
            try (Scanner scanner = new Scanner(conn.getInputStream())) {
                while (scanner.hasNextLine()) {
                    response.append(scanner.nextLine());
                }
            }
            conn.disconnect();
            return response.toString();
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }

    public static String queryURL(String query) {
        try {
            for (int i = 0; i < 3; i++) {
                try {
                    HttpsURLConnection con = (HttpsURLConnection) new URL("https://api.mineskin.org/generate/url/").openConnection();

                    con.setRequestMethod("POST");
                    con.setRequestProperty("Content-length", String.valueOf(query.length()));
                    con.setRequestProperty("Accept", "application/json");
                    con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    con.setRequestProperty("User-Agent", "SkinsRestorer");
                    con.setConnectTimeout(90000);
                    con.setReadTimeout(90000);
                    con.setDoOutput(true);
                    con.setDoInput(true);

                    DataOutputStream output = new DataOutputStream(con.getOutputStream());
                    output.writeBytes(query);
                    output.close();
                    StringBuilder outStr = new StringBuilder();
                    InputStream is;

                    try {
                        is = con.getInputStream();
                    } catch (Exception e) {
                        is = con.getErrorStream();
                    }

                    DataInputStream input = new DataInputStream(is);
                    for (int c = input.read(); c != -1; c = input.read())
                        outStr.append((char) c);

                    input.close();
                    return outStr.toString();
                } catch (IOException e) {
                    if (i == 2)
                        throw e;
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        throw new RuntimeException("IO");
    }

    private HttpsHandler() {
    }
}