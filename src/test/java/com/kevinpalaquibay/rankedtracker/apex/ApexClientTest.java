package com.kevinpalaquibay.rankedtracker.apex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class ApexClientTest {

    private record Seen(String query, String auth, String accept, String userAgent) {}

    private HttpServer server(List<Integer> statuses, List<Seen> seen, String retryAfter) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger call = new AtomicInteger();
        server.createContext("/bridge", exchange -> {
            seen.add(new Seen(exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Accept"), exchange.getRequestHeaders().getFirst("User-Agent")));
            int status = statuses.get(Math.min(call.getAndIncrement(), statuses.size() - 1));
            if (status == 429 && retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            byte[] body = (status == 200 ? "{\"global\":{}}" : "{\"Error\":\"x\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private ApexClient client(HttpServer server, List<Duration> sleeps, List<Integer> statuses) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        TokenBucket unlimited = new TokenBucket(1000, 1000, System::nanoTime, d -> { });
        return new ApexClient(HttpClient.newHttpClient(), base, "secret-key", unlimited, 2,
                Duration.ofSeconds(2), statuses::add, sleeps::add);
    }

    @Test
    void retriesA429HonouringRetryAfterAndKeepsTheKeyOutOfTheUrl() throws Exception {
        List<Seen> seen = new CopyOnWriteArrayList<>();
        HttpServer server = server(List.of(429, 200), seen, "7");
        try {
            List<Duration> sleeps = new ArrayList<>();
            List<Integer> statuses = new ArrayList<>();
            ApexClient.Result r = client(server, sleeps, statuses).fetchPlayer("Red X", "PS4");
            assertEquals(200, r.status());
            assertEquals(2, r.attempts());
            assertEquals(List.of(Duration.ofSeconds(7)), sleeps);
            assertEquals(List.of(429, 200), statuses);
            assertEquals("player=Red+X&platform=PS4", seen.get(0).query());
            assertEquals("secret-key", seen.get(0).auth());
            assertFalse(seen.get(0).query().contains("secret-key"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void sendsANamedUserAgentAndNoAcceptHeader() throws Exception {
        List<Seen> seen = new CopyOnWriteArrayList<>();
        HttpServer server = server(List.of(200), seen, null);
        try {
            client(server, new ArrayList<>(), new ArrayList<>()).fetchPlayer("x", "PS4");
            assertNull(seen.get(0).accept(), "the API answered HTTP 406 to Accept: application/json (Dec 3)");
            assertEquals("ranked-tracker/0.1", seen.get(0).userAgent());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void unknownPlayerIsNotRetried() throws Exception {
        List<Seen> seen = new CopyOnWriteArrayList<>();
        HttpServer server = server(List.of(404), seen, null);
        try {
            ApexClient.ApexException e = assertThrows(ApexClient.ApexException.class,
                    () -> client(server, new ArrayList<>(), new ArrayList<>()).fetchPlayer("nobody", "PS4"));
            assertEquals(404, e.status());
            assertEquals(1, seen.size());
            assertFalse(e.getMessage().contains("secret-key"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void serverErrorsBackOffExponentiallyThenGiveUp() throws Exception {
        List<Seen> seen = new CopyOnWriteArrayList<>();
        HttpServer server = server(List.of(503), seen, null);
        try {
            List<Duration> sleeps = new ArrayList<>();
            ApexClient.ApexException e = assertThrows(ApexClient.ApexException.class,
                    () -> client(server, sleeps, new ArrayList<>()).fetchPlayer("x", "PS4"));
            assertEquals(503, e.status());
            assertEquals(3, seen.size());
            assertEquals(List.of(Duration.ofSeconds(2), Duration.ofSeconds(4)), sleeps);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void tokenBucketSpacesRequestsAtTheConfiguredRate() throws Exception {
        AtomicLong now = new AtomicLong(0);
        List<Duration> slept = new ArrayList<>();
        TokenBucket bucket = new TokenBucket(0.5, 1, now::get, d -> {
            slept.add(d);
            now.addAndGet(d.toNanos());
        });
        assertEquals(Duration.ZERO, bucket.acquire());
        assertEquals(Duration.ofSeconds(2), bucket.acquire());
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        assertEquals(Duration.ZERO, bucket.acquire());
        assertEquals(1, slept.size());
        assertTrue(slept.get(0).toMillis() >= 2000);
    }

    @Test
    void missingKeyFailsFast() {
        assertThrows(IllegalArgumentException.class, () -> new ApexClient(HttpClient.newHttpClient(),
                URI.create("http://localhost"), " ", TokenBucket.perSecond(1), 1, Duration.ofSeconds(1), s -> { }, d -> { }));
    }
}
