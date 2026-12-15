package com.kevinpalaquibay.rankedtracker.apex;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntConsumer;

/**
 * Talks to the Apex Legends Status API's player lookup ("bridge") endpoint. Plain JDK HTTP client,
 * no framework, so the retry and rate-limit behaviour is easy to test against a local server.
 *
 * <ul>
 *   <li>The key goes in the {@code Authorization} header, never in the URL, so it can't leak into
 *       logs or exception messages (a PatchDay lesson).</li>
 *   <li>Every request waits for the token bucket first.</li>
 *   <li>429s, 5xx and network errors are retried with exponential backoff, honouring
 *       {@code Retry-After}. Other 4xx (unknown player) are not retried.</li>
 *   <li>Each attempt has a hard deadline covering the whole exchange, body included. The JDK's
 *       request timeout stops at the response headers, so a connection that stalls mid-body would
 *       otherwise block the single poller thread forever (Dec 6: polling went silent for an hour
 *       after a Wi-Fi drop).</li>
 *   <li>Each HTTP status is reported to a listener, which feeds the {@code apex_api_responses_total}
 *       metric that PatchDay's 429-rate check reads.</li>
 * </ul>
 */
public final class ApexClient {

    public record Result(int status, String body, int attempts, String currentRate) {}

    public static final class ApexException extends Exception {
        private final int status;

        public ApexException(String message, int status, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private static final Duration MAX_RETRY_AFTER = Duration.ofSeconds(30);
    static final Duration DEFAULT_ATTEMPT_DEADLINE = Duration.ofSeconds(20);

    private final HttpClient http;
    private final URI baseUrl;
    private final String apiKey;
    private final TokenBucket limiter;
    private final int maxRetries;
    private final Duration backoff;
    private final IntConsumer statusListener;
    private final TokenBucket.Sleeper sleeper;
    private final Duration attemptDeadline;

    public ApexClient(HttpClient http, URI baseUrl, String apiKey, TokenBucket limiter, int maxRetries,
                      Duration backoff, IntConsumer statusListener, TokenBucket.Sleeper sleeper) {
        this(http, baseUrl, apiKey, limiter, maxRetries, backoff, statusListener, sleeper, DEFAULT_ATTEMPT_DEADLINE);
    }

    ApexClient(HttpClient http, URI baseUrl, String apiKey, TokenBucket limiter, int maxRetries,
               Duration backoff, IntConsumer statusListener, TokenBucket.Sleeper sleeper, Duration attemptDeadline) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("APEX_API_KEY is not set");
        }
        this.http = http;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.limiter = limiter;
        this.maxRetries = maxRetries;
        this.backoff = backoff;
        this.statusListener = statusListener;
        this.sleeper = sleeper;
        this.attemptDeadline = attemptDeadline;
    }

    public Result fetchPlayer(String name, String platform) throws ApexException, InterruptedException {
        URI uri = URI.create(baseUrl.toString().replaceAll("/+$", "")
                + "/bridge?player=" + enc(name) + "&platform=" + enc(platform));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", apiKey)
                .header("User-Agent", "ranked-tracker/0.1")
                .GET()
                .build();

        int attempt = 0;
        while (true) {
            attempt++;
            limiter.acquire();
            int status;
            Duration wait;
            IOException ioError = null;
            try {
                HttpResponse<String> response = sendWithDeadline(request);
                status = response.statusCode();
                statusListener.accept(status);
                if (status / 100 == 2) {
                    return new Result(status, response.body(), attempt,
                            response.headers().firstValue("X-Current-Rate").orElse(null));
                }
                if (status != 429 && status / 100 != 5) {
                    throw new ApexException("Apex API returned HTTP " + status + " for " + name, status, null);
                }
                wait = retryAfter(response).orElse(backoffFor(attempt));
            } catch (IOException e) {
                statusListener.accept(0);
                status = 0;
                ioError = e;
                wait = backoffFor(attempt);
            }
            if (attempt > maxRetries) {
                String what = status == 0 ? "network error" : "HTTP " + status;
                throw new ApexException("Apex API failed after " + attempt + " attempts (" + what + ") for " + name,
                        status, ioError);
            }
            sleeper.sleep(wait);
        }
    }

    private HttpResponse<String> sendWithDeadline(HttpRequest request) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            return pending.get(attemptDeadline.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new IOException("no complete response within " + attemptDeadline.toSeconds() + "s", e);
        } catch (InterruptedException e) {
            pending.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException(e.getCause());
        }
    }

    private Duration backoffFor(int attempt) {
        return backoff.multipliedBy(1L << Math.min(attempt - 1, 5));
    }

    private static java.util.Optional<Duration> retryAfter(HttpResponse<?> response) {
        return response.headers().firstValue("Retry-After").flatMap(v -> {
            try {
                Duration d = Duration.ofSeconds(Long.parseLong(v.trim()));
                return java.util.Optional.of(d.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : d);
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        });
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
