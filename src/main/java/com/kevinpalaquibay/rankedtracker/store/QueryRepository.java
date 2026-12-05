package com.kevinpalaquibay.rankedtracker.store;

import com.kevinpalaquibay.rankedtracker.domain.PredictionScorer.Scored;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read side for the REST API, the live page and the MCP tools. Times are ISO-8601 strings. */
@Repository
public class QueryRepository {

    public record LatestReading(String player, String capturedAt, Integer rp, String rank, Boolean online,
                                Boolean inMatch, String state, String stateSince) {}

    public record SessionView(String player, String sessionKey, String startedAt, String endedAt, int startRp,
                              int currentRp, int delta, int peakRp, int lowRp, int rankedGames, int unrankedGames,
                              double hours) {}

    public record GameView(String player, String gameKey, String status, String startedAt, String endedAt,
                           Integer rpBefore, Integer rpAfter, Integer delta, Boolean ranked, Integer inMatchSeconds,
                           String evidence, Integer placement, Integer kills) {}

    public record PredictionView(String player, String gameKey, String kind, int elapsedSeconds, double probability,
                                 String evidence, String madeAt, Boolean outcome) {}

    public record CommentaryView(String kind, String createdAt, String source, String text) {}

    public record PlayerComparison(String player, int rpChange, int rankedGames, int gains, int losses,
                                   double avgDelta, Integer bestGame, Integer worstGame, double sessionHours,
                                   double rpPerHour) {}

    public record ModelExample(String gameKey, Integer inMatchSeconds, boolean madeFinalZone) {}

    private final JdbcClient jdbc;

    public QueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<LatestReading> latestReadings() {
        return jdbc.sql("""
                        SELECT DISTINCT ON (s.player_id) p.name, s.captured_at, s.rp, s.rank_name, s.rank_div, s.online,
                               s.in_match, s.state, s.state_since
                        FROM rp_snapshots s JOIN players p ON p.id = s.player_id
                        WHERE s.rp IS NOT NULL
                        ORDER BY s.player_id, s.captured_at DESC""")
                .query((rs, n) -> {
                    String rank = rs.getString("rank_name");
                    Integer div = Db.intOrNull(rs, "rank_div");
                    return new LatestReading(rs.getString("name"), Db.iso(Db.instant(rs, "captured_at")),
                            Db.intOrNull(rs, "rp"), rank == null ? null : (div == null ? rank : rank + " " + div),
                            Db.boolOrNull(rs, "online"), Db.boolOrNull(rs, "in_match"), rs.getString("state"),
                            Db.iso(Db.instant(rs, "state_since")));
                })
                .list();
    }

    public List<SessionView> openSessions() {
        return jdbc.sql(SESSION_SELECT + " WHERE ss.ended_at IS NULL ORDER BY p.name").query(QueryRepository::session).list();
    }

    public List<SessionView> recentSessions(int limit) {
        return jdbc.sql(SESSION_SELECT + " ORDER BY ss.started_at DESC LIMIT :limit")
                .param("limit", limit)
                .query(QueryRepository::session)
                .list();
    }

    /** The most recent session of each player: the "recap" you share after playing. */
    public List<SessionView> latestSessionPerPlayer() {
        return jdbc.sql("SELECT * FROM (" + SESSION_SELECT.replace("SELECT ", "SELECT DISTINCT ON (ss.player_id) ")
                        + " ORDER BY ss.player_id, ss.started_at DESC) x ORDER BY name")
                .query(QueryRepository::session)
                .list();
    }

    public List<GameView> currentGames() {
        return jdbc.sql(GAME_SELECT + " WHERE g.status = 'in_match' ORDER BY g.started_at DESC")
                .query(QueryRepository::game)
                .list();
    }

    public List<GameView> recentGames(int limit) {
        return jdbc.sql(GAME_SELECT + " WHERE g.status = 'resolved' ORDER BY g.ended_at DESC LIMIT :limit")
                .param("limit", limit)
                .query(QueryRepository::game)
                .list();
    }

    public List<GameView> gamesSince(String player, Instant since) {
        return jdbc.sql(GAME_SELECT + " WHERE g.status = 'resolved' AND g.ended_at >= :since"
                        + " AND (CAST(:player AS text) IS NULL OR p.name = :player) ORDER BY g.ended_at")
                .param("since", Db.ts(since))
                .param("player", player)
                .query(QueryRepository::game)
                .list();
    }

    public Optional<PredictionView> latestPrediction(String player, String gameKey) {
        return jdbc.sql(PREDICTION_SELECT + " WHERE p.name = :player AND pr.game_key = :key ORDER BY pr.made_at DESC LIMIT 1")
                .param("player", player)
                .param("key", gameKey)
                .query(QueryRepository::prediction)
                .optional();
    }

    public List<PredictionView> recentPredictions(int limit) {
        return jdbc.sql(PREDICTION_SELECT + " ORDER BY pr.made_at DESC LIMIT :limit")
                .param("limit", limit)
                .query(QueryRepository::prediction)
                .list();
    }

    public List<Scored> scoredPredictions(String kind) {
        return jdbc.sql("""
                        SELECT probability, outcome FROM predictions
                        WHERE outcome IS NOT NULL AND (CAST(:kind AS text) IS NULL OR kind = :kind)""")
                .param("kind", kind)
                .query((rs, n) -> new Scored(rs.getDouble("probability"), rs.getBoolean("outcome")))
                .list();
    }

    public List<CommentaryView> recentCommentary(int limit) {
        return jdbc.sql("SELECT kind, created_at, source, text FROM commentary ORDER BY created_at DESC LIMIT :limit")
                .param("limit", limit)
                .query((rs, n) -> new CommentaryView(rs.getString("kind"), Db.iso(Db.instant(rs, "created_at")),
                        rs.getString("source"), rs.getString("text")))
                .list();
    }

    public List<PlayerComparison> compare(Duration window) {
        return jdbc.sql("""
                        WITH g AS (
                            SELECT p.name, sum(g.delta) AS rp_change, count(*) AS games,
                                   count(*) FILTER (WHERE g.delta > 0) AS gains,
                                   count(*) FILTER (WHERE g.delta < 0) AS losses,
                                   avg(g.delta) AS avg_delta, max(g.delta) AS best, min(g.delta) AS worst
                            FROM games g JOIN players p ON p.id = g.player_id
                            WHERE g.status = 'resolved' AND g.ranked AND g.ended_at >= :since
                            GROUP BY p.name),
                        s AS (
                            SELECT p.name,
                                   sum(extract(epoch FROM coalesce(ss.ended_at, now()) - greatest(ss.started_at, :since))) / 3600.0 AS hours
                            FROM sessions ss JOIN players p ON p.id = ss.player_id
                            WHERE coalesce(ss.ended_at, now()) >= :since
                            GROUP BY p.name)
                        SELECT g.*, coalesce(s.hours, 0) AS hours
                        FROM g LEFT JOIN s ON s.name = g.name
                        ORDER BY g.rp_change DESC""")
                .param("since", Db.ts(Instant.now().minus(window)))
                .query((rs, n) -> {
                    double hours = rs.getDouble("hours");
                    int rp = rs.getInt("rp_change");
                    return new PlayerComparison(rs.getString("name"), rp, rs.getInt("games"), rs.getInt("gains"),
                            rs.getInt("losses"), round(rs.getDouble("avg_delta")), Db.intOrNull(rs, "best"),
                            Db.intOrNull(rs, "worst"), round(hours), hours > 0 ? round(rp / hours) : 0);
                })
                .list();
    }

    /** Past ranked games with their outcome label, used to warm up the forecaster after a restart. */
    public List<ModelExample> modelExamples(int finalZoneRp) {
        return jdbc.sql("""
                        SELECT g.game_key, g.in_match_seconds,
                               CASE WHEN l.placement IS NOT NULL THEN l.placement <= 2 ELSE g.delta >= :t END AS made
                        FROM games g LEFT JOIN game_labels l ON l.player_id = g.player_id AND l.game_key = g.game_key
                        WHERE g.status = 'resolved' AND g.ranked""")
                .param("t", finalZoneRp)
                .query((rs, n) -> new ModelExample(rs.getString("game_key"), Db.intOrNull(rs, "in_match_seconds"),
                        rs.getBoolean("made")))
                .list();
    }

    private static final String SESSION_SELECT = """
            SELECT p.name, ss.session_key, ss.started_at, ss.ended_at, ss.start_rp, ss.current_rp, ss.peak_rp, ss.low_rp,
                   ss.ranked_games, ss.unranked_games,
                   extract(epoch FROM coalesce(ss.ended_at, now()) - ss.started_at) / 3600.0 AS hours
            FROM sessions ss JOIN players p ON p.id = ss.player_id""";

    private static final String GAME_SELECT = """
            SELECT p.name, g.game_key, g.status, g.started_at, g.ended_at, g.rp_before, g.rp_after, g.delta, g.ranked,
                   g.in_match_seconds, g.evidence, l.placement, l.kills
            FROM games g JOIN players p ON p.id = g.player_id
            LEFT JOIN game_labels l ON l.player_id = g.player_id AND l.game_key = g.game_key""";

    private static final String PREDICTION_SELECT = """
            SELECT p.name, pr.game_key, pr.kind, pr.elapsed_seconds, pr.probability, pr.evidence, pr.made_at, pr.outcome
            FROM predictions pr JOIN players p ON p.id = pr.player_id""";

    private static SessionView session(ResultSet rs, int n) throws SQLException {
        int start = rs.getInt("start_rp");
        int current = rs.getInt("current_rp");
        return new SessionView(rs.getString("name"), rs.getString("session_key"), Db.iso(Db.instant(rs, "started_at")),
                Db.iso(Db.instant(rs, "ended_at")), start, current, current - start, rs.getInt("peak_rp"),
                rs.getInt("low_rp"), rs.getInt("ranked_games"), rs.getInt("unranked_games"), round(rs.getDouble("hours")));
    }

    private static GameView game(ResultSet rs, int n) throws SQLException {
        return new GameView(rs.getString("name"), rs.getString("game_key"), rs.getString("status"),
                Db.iso(Db.instant(rs, "started_at")), Db.iso(Db.instant(rs, "ended_at")), Db.intOrNull(rs, "rp_before"),
                Db.intOrNull(rs, "rp_after"), Db.intOrNull(rs, "delta"), Db.boolOrNull(rs, "ranked"),
                Db.intOrNull(rs, "in_match_seconds"), rs.getString("evidence"), Db.intOrNull(rs, "placement"),
                Db.intOrNull(rs, "kills"));
    }

    private static PredictionView prediction(ResultSet rs, int n) throws SQLException {
        return new PredictionView(rs.getString("name"), rs.getString("game_key"), rs.getString("kind"),
                rs.getInt("elapsed_seconds"), rs.getDouble("probability"), rs.getString("evidence"),
                Db.iso(Db.instant(rs, "made_at")), Db.boolOrNull(rs, "outcome"));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
