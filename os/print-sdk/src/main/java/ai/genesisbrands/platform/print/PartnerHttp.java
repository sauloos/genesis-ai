package ai.genesisbrands.platform.print;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The small JSON-over-HTTP surface a print partner needs, over the JDK client. Tests pass their
 * own transport to record requests and script replies. Network failures become retryable
 * {@link PrintPartnerException}s; status codes are left to the partner, which knows what they mean
 * (see {@link #failure(String, Response)} for the common mapping).
 */
public final class PartnerHttp {

    public record Request(String method, String url, Map<String, String> headers, String body) {}

    public record Response(int status, String body, Map<String, List<String>> headers) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public Optional<String> header(String name) {
            return headers.entrySet().stream()
                .filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty())
                .map(e -> e.getValue().get(0)).findFirst();
        }
    }

    private final Function<Request, Response> transport;

    public PartnerHttp() {
        this(jdk());
    }

    public PartnerHttp(Function<Request, Response> transport) {
        this.transport = transport;
    }

    public Response get(String url, Map<String, String> headers) {
        return transport.apply(new Request("GET", url, headers, null));
    }

    public Response postJson(String url, String json, Map<String, String> headers) {
        Map<String, String> h = new LinkedHashMap<>(headers);
        h.put("Content-Type", "application/json");
        return transport.apply(new Request("POST", url, h, json));
    }

    /** Maps a non-2xx reply to an exception: 408, 429 and 5xx are retryable, the rest are permanent. */
    public static PrintPartnerException failure(String partner, Response r) {
        String detail = r.body() == null ? "" : r.body().length() > 500 ? r.body().substring(0, 500) : r.body();
        String msg = partner + " answered HTTP " + r.status() + (detail.isBlank() ? "" : ": " + detail);
        boolean retry = r.status() == 408 || r.status() == 429 || r.status() >= 500;
        return new PrintPartnerException(msg, retry);
    }

    private static Function<Request, Response> jdk() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
        return req -> {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(req.url())).timeout(Duration.ofSeconds(60));
            req.headers().forEach(b::header);
            b.method(req.method(), req.body() == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(req.body(), StandardCharsets.UTF_8));
            try {
                HttpResponse<String> res = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
                return new Response(res.statusCode(), res.body(), res.headers().map());
            } catch (IOException e) {
                throw PrintPartnerException.retryable("Could not reach the partner: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw PrintPartnerException.retryable("Interrupted while calling the partner.");
            }
        };
    }
}
