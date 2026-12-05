package com.kevinpalaquibay.rankedtracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kevinpalaquibay.rankedtracker.commentary.CommentaryService;
import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.GameView;
import com.kevinpalaquibay.rankedtracker.track.ReplayService;
import com.kevinpalaquibay.rankedtracker.track.TrackerService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Full stack against a real Postgres (Testcontainers starts it from the jdbc:tc: URL; Docker must
 * be running). Readings are fed straight into the tracker, so no Apex API key is needed.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///ranked_tracker",
                "spring.datasource.username=test",
                "spring.datasource.password=test",
                "rt.poll.enabled=false",
                "rt.players=Alpha:PS4,Bravo:PS4",
                "management.metrics.tags.version=test-version"
        })
class TrackerIntegrationTest {

    @Autowired TrackerService tracker;
    @Autowired ReplayService replay;
    @Autowired QueryRepository queries;
    @Autowired CommentaryService commentary;
    @Autowired JdbcClient jdbc;
    @Value("${local.server.port}") int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final Instant t0 = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(1));

    private Snapshot lobby(int minute, int rp) {
        return new Snapshot("Alpha", t0.plusSeconds(minute * 60L), rp, "Gold", 1, true, false, "inLobby", null);
    }

    private Snapshot match(int minute, int rp) {
        return new Snapshot("Alpha", t0.plusSeconds(minute * 60L), rp, "Gold", 1, true, true, "inMatch", t0.plusSeconds(60));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void readingsBecomeGamesSessionsGuessesMetricsAndCommentary() throws Exception {
        List<Snapshot> readings = List.of(lobby(0, 8400), match(1, 8400), match(6, 8400), match(11, 8400),
                match(13, 8400), lobby(14, 8400), lobby(15, 8460), lobby(16, 8460));
        readings.forEach(s -> tracker.ingest(s, "{}", "test"));

        GameView game = queries.recentGames(10).get(0);
        assertEquals(60, game.delta());
        assertEquals("REALTIME", game.evidence());
        assertEquals(1, queries.openSessions().size());
        long guesses = jdbc.sql("SELECT count(*) FROM predictions WHERE outcome IS NOT NULL").query(Long.class).single();
        assertEquals(2, guesses, "the 5 and 10 minute checkpoints, both scored when the game resolved");

        long before = jdbc.sql("SELECT count(*) FROM rp_snapshots").query(Long.class).single();
        assertTrue(tracker.ingest(readings.get(3), "{}", "test").isEmpty(), "a repeated reading is ignored");
        assertEquals(before, jdbc.sql("SELECT count(*) FROM rp_snapshots").query(Long.class).single());

        replay.rebuildAll();
        GameView rebuilt = queries.recentGames(10).get(0);
        assertEquals(game.gameKey(), rebuilt.gameKey(), "a rebuild converges on the same rows");
        assertEquals(60, rebuilt.delta());

        HttpResponse<String> status = get("/api/status");
        assertEquals(200, status.statusCode());
        assertTrue(status.body().contains("\"Alpha\""));
        assertEquals(200, get("/healthz").statusCode());
        assertEquals(200, get("/readyz").statusCode());

        String metrics = get("/metrics").body();
        assertTrue(metrics.contains("http_requests_total{"), "PatchDay's error_rate check reads this");
        assertTrue(metrics.contains("http_request_duration_seconds_bucket{"), "PatchDay's p99 check reads this");
        assertTrue(metrics.contains("version=\"test-version\""), "every series carries the version label");
        assertTrue(metrics.contains("rt_player_rp{"));

        HttpResponse<String> labelled = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/games/label"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"player\":\"Alpha\",\"gameKey\":\"" + game.gameKey() + "\",\"placement\":1,\"kills\":4}"))
                        .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, labelled.statusCode());
        long right = jdbc.sql("SELECT count(*) FROM predictions WHERE outcome").query(Long.class).single();
        assertEquals(2, right, "a placement label overrides the RP threshold");

        commentary.flush(Instant.now().plus(Duration.ofMinutes(10)));
        long lines = 0;
        for (int i = 0; i < 50 && lines == 0; i++) {
            Thread.sleep(100);
            lines = jdbc.sql("SELECT count(*) FROM commentary WHERE kind = 'SQUAD_GAME'").query(Long.class).single();
        }
        assertEquals(1, lines, "one line for the game, from the template since no model is configured in tests");
    }
}
