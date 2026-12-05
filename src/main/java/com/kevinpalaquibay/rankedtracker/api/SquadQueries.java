package com.kevinpalaquibay.rankedtracker.api;

import com.kevinpalaquibay.rankedtracker.domain.PredictionScorer;
import com.kevinpalaquibay.rankedtracker.domain.PredictionScorer.Score;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.CommentaryView;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.GameView;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.LatestReading;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.PlayerComparison;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.PredictionView;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.SessionView;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Read-side use cases shared by the REST API and the MCP tools, so both always agree. */
@Service
public class SquadQueries {

    public record PlayerStatus(String player, LatestReading reading, SessionView session, GameView currentGame,
                               Long matchSeconds, PredictionView latestGuess) {}

    public record Status(String at, List<PlayerStatus> players, Accuracy accuracy, List<CommentaryView> commentary) {}

    public record Accuracy(Score allGuesses, Score finalZoneClaims) {}

    public record BadNight(String player, int hours, int rankedGames, int losses, int gains, int rpChange,
                           int earlyExits, Integer worstGame, Integer bestGame, Double avgMinutesInMatch,
                           String note) {}

    private final QueryRepository queries;

    public SquadQueries(QueryRepository queries) {
        this.queries = queries;
    }

    public Status status() {
        Map<String, SessionView> sessions = queries.openSessions().stream()
                .collect(Collectors.toMap(SessionView::player, Function.identity(), (a, b) -> a));
        Map<String, GameView> games = queries.currentGames().stream()
                .collect(Collectors.toMap(GameView::player, Function.identity(), (a, b) -> a));
        Instant now = Instant.now();
        List<PlayerStatus> players = new ArrayList<>();
        for (LatestReading r : queries.latestReadings()) {
            GameView g = Boolean.TRUE.equals(r.inMatch()) ? games.get(r.player()) : null;
            Long seconds = g == null || g.startedAt() == null ? null
                    : Duration.between(Instant.parse(g.startedAt()), now).toSeconds();
            PredictionView guess = g == null ? null : queries.latestPrediction(r.player(), g.gameKey()).orElse(null);
            players.add(new PlayerStatus(r.player(), r, sessions.get(r.player()), g, seconds, guess));
        }
        return new Status(now.toString(), players, accuracy(), queries.recentCommentary(15));
    }

    public Accuracy accuracy() {
        return new Accuracy(PredictionScorer.score(queries.scoredPredictions(null)),
                PredictionScorer.score(queries.scoredPredictions("FINAL_ZONE_CLAIM")));
    }

    public List<PlayerComparison> compare(int hours) {
        return queries.compare(Duration.ofHours(clamp(hours, 1, 24 * 90)));
    }

    public List<SessionView> recap() {
        return queries.latestSessionPerPlayer();
    }

    public List<SessionView> sessions(int limit) {
        return queries.recentSessions(clamp(limit, 1, 200));
    }

    public List<GameView> games(int limit) {
        return queries.recentGames(clamp(limit, 1, 500));
    }

    public List<PredictionView> guesses(int limit) {
        return queries.recentPredictions(clamp(limit, 1, 500));
    }

    /** Facts about a rough stretch, for an assistant to explain. Interpretation is left to the model. */
    public BadNight badNight(String player, int hours) {
        int h = clamp(hours, 1, 72);
        List<GameView> games = queries.gamesSince(player, Instant.now().minus(Duration.ofHours(h))).stream()
                .filter(g -> Boolean.TRUE.equals(g.ranked()))
                .toList();
        int losses = (int) games.stream().filter(g -> g.delta() != null && g.delta() < 0).count();
        int gains = (int) games.stream().filter(g -> g.delta() != null && g.delta() > 0).count();
        int rp = games.stream().mapToInt(g -> g.delta() == null ? 0 : g.delta()).sum();
        int early = (int) games.stream().filter(g -> g.inMatchSeconds() != null && g.inMatchSeconds() < 300).count();
        Integer worst = games.stream().map(GameView::delta).filter(d -> d != null).min(Integer::compare).orElse(null);
        Integer best = games.stream().map(GameView::delta).filter(d -> d != null).max(Integer::compare).orElse(null);
        Double avgMinutes = games.stream().filter(g -> g.inMatchSeconds() != null)
                .mapToInt(GameView::inMatchSeconds).average().stream().map(s -> Math.round(s / 6.0) / 10.0)
                .boxed().findFirst().orElse(null);
        String note = games.isEmpty() ? "no ranked games in this window"
                : "early exits = matches shorter than 5 minutes; match length is only known when the API reports match state";
        return new BadNight(player, h, games.size(), losses, gains, rp, early, worst, best, avgMinutes, note);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
