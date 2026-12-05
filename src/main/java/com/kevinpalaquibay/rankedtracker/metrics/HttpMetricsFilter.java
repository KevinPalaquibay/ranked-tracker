package com.kevinpalaquibay.rankedtracker.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Emits exactly the two series PatchDay's canary checks query:
 * <pre>
 *   http_requests_total{service, version, method, route, status}
 *   http_request_duration_seconds_bucket{service, version, route, le}
 * </pre>
 * Same names, labels and buckets as PatchDay's Python services, which is what lets the platform
 * roll out a Java service with no new checks. {@code route} is the URL template
 * ({@code /api/games/label}), never the raw path, so ids can't explode the number of series.
 * Probes, the metrics scrape itself and long-lived streams are excluded: a 30-minute SSE
 * connection would wreck the p99 latency check.
 */
@Component
public class HttpMetricsFilter extends OncePerRequestFilter {

    private static final Set<String> SKIP = Set.of("/metrics", "/healthz", "/readyz", "/health", "/api/live/stream", "/mcp");
    private static final Duration[] BUCKETS = {
            Duration.ofMillis(5), Duration.ofMillis(10), Duration.ofMillis(25), Duration.ofMillis(50),
            Duration.ofMillis(100), Duration.ofMillis(250), Duration.ofMillis(500), Duration.ofSeconds(1),
            Duration.ofMillis(2500), Duration.ofSeconds(5), Duration.ofSeconds(10)};

    private final MeterRegistry registry;

    public HttpMetricsFilter(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return SKIP.contains(path) || path.startsWith("/mcp") || path.startsWith("/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        int status = 500;
        try {
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            String route = pattern == null ? "unmatched" : pattern.toString();
            Counter.builder("http.requests")
                    .description("HTTP requests")
                    .tag("method", request.getMethod())
                    .tag("route", route)
                    .tag("status", String.valueOf(status))
                    .register(registry)
                    .increment();
            Timer.builder("http.request.duration")
                    .description("HTTP request latency")
                    .tag("route", route)
                    .serviceLevelObjectives(BUCKETS)
                    .register(registry)
                    .record(Duration.ofNanos(System.nanoTime() - start));
        }
    }
}
