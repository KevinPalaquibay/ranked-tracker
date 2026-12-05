package com.kevinpalaquibay.rankedtracker.store;

import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.MatchStarted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes engine events as rows. Every write is an upsert keyed by the event's deterministic key,
 * so replaying the same snapshots (after a restart, or a full rebuild) converges on the same rows.
 */
@Repository
public class ProjectionRepository {

    private final JdbcClient jdbc;

    public ProjectionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsertSession(long playerId, SessionChanged s) {
        jdbc.sql("""
                        INSERT INTO sessions (player_id, session_key, started_at, ended_at, start_rp, current_rp, peak_rp,
                                              low_rp, ranked_games, unranked_games, updated_at)
                        VALUES (:pid, :key, :startedAt, :endedAt, :startRp, :currentRp, :peakRp, :lowRp, :ranked, :unranked, now())
                        ON CONFLICT (player_id, session_key) DO UPDATE SET
                            ended_at = EXCLUDED.ended_at,
                            current_rp = EXCLUDED.current_rp,
                            peak_rp = EXCLUDED.peak_rp,
                            low_rp = EXCLUDED.low_rp,
                            ranked_games = EXCLUDED.ranked_games,
                            unranked_games = EXCLUDED.unranked_games,
                            updated_at = now()""")
                .param("pid", playerId)
                .param("key", s.sessionKey())
                .param("startedAt", Db.ts(s.startedAt()))
                .param("endedAt", Db.ts(s.endedAt()))
                .param("startRp", s.startRp())
                .param("currentRp", s.currentRp())
                .param("peakRp", s.peakRp())
                .param("lowRp", s.lowRp())
                .param("ranked", s.rankedGames())
                .param("unranked", s.unrankedGames())
                .update();
    }

    public void upsertMatchStarted(long playerId, MatchStarted m) {
        jdbc.sql("""
                        INSERT INTO games (player_id, game_key, status, started_at, evidence)
                        VALUES (:pid, :key, 'in_match', :startedAt, 'REALTIME')
                        ON CONFLICT (player_id, game_key) DO NOTHING""")
                .param("pid", playerId)
                .param("key", m.gameKey())
                .param("startedAt", Db.ts(m.startedAt()))
                .update();
    }

    @Transactional
    public void upsertGameResolved(long playerId, GameResolved g, int finalZoneRp) {
        jdbc.sql("""
                        INSERT INTO games (player_id, game_key, session_key, status, started_at, ended_at, rp_before, rp_after,
                                           delta, ranked, in_match_seconds, evidence, updated_at)
                        VALUES (:pid, :key, :sessionKey, 'resolved', :startedAt, :endedAt, :rpBefore, :rpAfter, :delta,
                                :ranked, :inMatch, :evidence, now())
                        ON CONFLICT (player_id, game_key) DO UPDATE SET
                            session_key = EXCLUDED.session_key,
                            status = 'resolved',
                            started_at = EXCLUDED.started_at,
                            ended_at = EXCLUDED.ended_at,
                            rp_before = EXCLUDED.rp_before,
                            rp_after = EXCLUDED.rp_after,
                            delta = EXCLUDED.delta,
                            ranked = EXCLUDED.ranked,
                            in_match_seconds = EXCLUDED.in_match_seconds,
                            evidence = EXCLUDED.evidence,
                            updated_at = now()""")
                .param("pid", playerId)
                .param("key", g.gameKey())
                .param("sessionKey", g.sessionKey())
                .param("startedAt", Db.ts(g.startedAt()))
                .param("endedAt", Db.ts(g.endedAt()))
                .param("rpBefore", g.rpBefore())
                .param("rpAfter", g.rpAfter())
                .param("delta", g.delta())
                .param("ranked", g.ranked())
                .param("inMatch", g.inMatch() == null ? null : (int) g.inMatch().toSeconds())
                .param("evidence", g.evidence().name())
                .update();
        resolvePredictions(playerId, g.gameKey(), finalZoneRp);
    }

    public void insertPrediction(long playerId, Forecast f) {
        jdbc.sql("""
                        INSERT INTO predictions (player_id, game_key, kind, elapsed_seconds, probability, evidence, made_at)
                        VALUES (:pid, :key, :kind, :elapsed, :p, :evidence, :madeAt)
                        ON CONFLICT (player_id, game_key, kind, elapsed_seconds) DO NOTHING""")
                .param("pid", playerId)
                .param("key", f.gameKey())
                .param("kind", f.kind().name())
                .param("elapsed", (int) f.elapsed().toSeconds())
                .param("p", f.probability())
                .param("evidence", f.evidence().name())
                .param("madeAt", Db.ts(f.at()))
                .update();
    }

    /**
     * The outcome of a guess: a placement label from a photo wins (top 2 squads = final zone);
     * otherwise a gain of at least {@code finalZoneRp}. Non-ranked games are never scored.
     */
    public void resolvePredictions(long playerId, String gameKey, int finalZoneRp) {
        jdbc.sql("""
                        UPDATE predictions p SET
                            outcome = CASE WHEN l.placement IS NOT NULL THEN l.placement <= 2 ELSE g.delta >= :threshold END,
                            resolved_at = now()
                        FROM games g
                        LEFT JOIN game_labels l ON l.player_id = g.player_id AND l.game_key = g.game_key
                        WHERE p.player_id = g.player_id AND p.game_key = g.game_key
                          AND g.player_id = :pid AND g.game_key = :key
                          AND g.status = 'resolved' AND g.ranked""")
                .param("pid", playerId)
                .param("key", gameKey)
                .param("threshold", finalZoneRp)
                .update();
    }

    @Transactional
    public void label(long playerId, String gameKey, Integer placement, Integer kills, String note, int finalZoneRp) {
        jdbc.sql("""
                        INSERT INTO game_labels (player_id, game_key, placement, kills, note)
                        VALUES (:pid, :key, :placement, :kills, :note)
                        ON CONFLICT (player_id, game_key) DO UPDATE SET
                            placement = EXCLUDED.placement, kills = EXCLUDED.kills, note = EXCLUDED.note, labeled_at = now()""")
                .param("pid", playerId)
                .param("key", gameKey)
                .param("placement", placement)
                .param("kills", kills)
                .param("note", note)
                .update();
        resolvePredictions(playerId, gameKey, finalZoneRp);
    }

    /** Before replay: close every open session; replay reopens the ones that are really still open. */
    public int closeOpenSessions() {
        return jdbc.sql("UPDATE sessions SET ended_at = updated_at WHERE ended_at IS NULL").update();
    }

    /** Before a full rebuild. Labels and commentary are kept on purpose: they can't be re-derived. */
    @Transactional
    public void clearDerived() {
        jdbc.sql("DELETE FROM predictions").update();
        jdbc.sql("DELETE FROM games").update();
        jdbc.sql("DELETE FROM sessions").update();
    }

    /** @return true if this dedupe key was new, i.e. the line should be published */
    public boolean insertCommentary(String dedupeKey, String kind, String sessionKey, String gameKey, String source,
                                    String model, String styleVersion, String rejectedReason, String facts, String text) {
        return jdbc.sql("""
                        INSERT INTO commentary (dedupe_key, kind, session_key, game_key, source, model, style_version,
                                                rejected_reason, facts, text)
                        VALUES (:dedupe, :kind, :sessionKey, :gameKey, :source, :model, :style, :rejected, :facts, :text)
                        ON CONFLICT (dedupe_key) DO NOTHING""")
                .param("dedupe", dedupeKey)
                .param("kind", kind)
                .param("sessionKey", sessionKey)
                .param("gameKey", gameKey)
                .param("source", source)
                .param("model", model)
                .param("style", styleVersion)
                .param("rejected", rejectedReason)
                .param("facts", facts)
                .param("text", text)
                .update() == 1;
    }

    public boolean commentaryExists(String dedupeKey) {
        return jdbc.sql("SELECT count(*) FROM commentary WHERE dedupe_key = :k")
                .param("k", dedupeKey)
                .query(Long.class)
                .single() > 0;
    }
}
