package com.kevinpalaquibay.rankedtracker.metrics;

import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.ForecastKind;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Business metrics for Grafana. Prometheus names after Micrometer's conversion:
 * <ul>
 *   <li>{@code rt_player_rp{player}}: current RP (the live line per friend)</li>
 *   <li>{@code rt_player_in_match{player}}: 1 while in a match</li>
 *   <li>{@code rt_session_rp_change{player}}: RP gained in the open session</li>
 *   <li>{@code rt_games_total{player,result}}: gain / loss / unranked</li>
 *   <li>{@code rt_game_rp_change{player}}: distribution of RP per game</li>
 *   <li>{@code rt_forecast_probability{player,kind}}: the latest guess</li>
 *   <li>{@code apex_api_responses_total{status}}: read by PatchDay's 429-rate check</li>
 *   <li>{@code apex_parse_errors_total}: read by PatchDay's parse-error check</li>
 *   <li>{@code rt_commentary_total{source}}: model vs template fallback</li>
 * </ul>
 * Every metric also carries {@code service} and {@code version} (common tags in application.yml),
 * which is how PatchDay tells a canary from stable.
 */
@Component
public class TrackerMetrics {

    private final MeterRegistry registry;
    private final Map<String, AtomicInteger> rp = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> inMatch = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> sessionDelta = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> forecast = new ConcurrentHashMap<>();
    private final Counter parseErrors;

    public TrackerMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.parseErrors = Counter.builder("apex.parse.errors")
                .description("API responses the tracker could not parse")
                .register(registry);
    }

    public void reading(String player, Integer rpValue, boolean playing) {
        if (rpValue != null) {
            gauge(rp, "rt.player.rp", player, "Current ranked points").set(rpValue);
        }
        gauge(inMatch, "rt.player.in.match", player, "1 while the API reports a match").set(playing ? 1 : 0);
    }

    public void apexResponse(int status) {
        Counter.builder("apex.api.responses")
                .description("Responses from the Apex Legends Status API by HTTP status (0 = network error)")
                .tag("status", String.valueOf(status))
                .register(registry)
                .increment();
    }

    public void parseError() {
        parseErrors.increment();
    }

    public void commentary(String source) {
        Counter.builder("rt.commentary").tag("source", source).register(registry).increment();
    }

    public void onEvent(TrackerEvent event) {
        switch (event) {
            case GameResolved g -> {
                String result = !g.ranked() ? "unranked" : g.delta() >= 0 ? "gain" : "loss";
                Counter.builder("rt.games").tag("player", g.player()).tag("result", result).register(registry).increment();
                if (g.ranked()) {
                    io.micrometer.core.instrument.DistributionSummary.builder("rt.game.rp.change")
                            .tag("player", g.player())
                            .register(registry)
                            .record(g.delta());
                }
            }
            case SessionChanged s -> gauge(sessionDelta, "rt.session.rp.change", s.player(), "RP change in the open session")
                    .set(s.status() == SessionStatus.CLOSED ? 0 : s.delta());
            case Forecast f -> {
                String key = f.player() + "|" + f.kind();
                AtomicLong holder = forecast.computeIfAbsent(key, k -> {
                    AtomicLong h = new AtomicLong();
                    Gauge.builder("rt.forecast.probability", h, v -> Double.longBitsToDouble(v.get()))
                            .tag("player", f.player())
                            .tag("kind", f.kind() == ForecastKind.FINAL_ZONE_CLAIM ? "final_zone_claim" : "checkpoint")
                            .register(registry);
                    return h;
                });
                holder.set(Double.doubleToLongBits(f.probability()));
            }
            default -> { }
        }
    }

    private AtomicInteger gauge(Map<String, AtomicInteger> holders, String name, String player, String description) {
        return holders.computeIfAbsent(player, p -> {
            AtomicInteger holder = new AtomicInteger();
            Gauge.builder(name, holder, AtomicInteger::get).description(description).tag("player", p).register(registry);
            return holder;
        });
    }
}
