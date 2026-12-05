package com.kevinpalaquibay.rankedtracker.store;

import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.function.Consumer;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SnapshotRepository {

    private final JdbcClient jdbc;

    public SnapshotRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Idempotent insert: the unique (player, tick) key plus ON CONFLICT DO NOTHING means a retry,
     * a re-import or a second poller can never create a duplicate reading.
     *
     * @return true if this reading was new
     */
    public boolean insert(long playerId, Snapshot s, String rawJson, String source) {
        int rows = jdbc.sql("""
                        INSERT INTO rp_snapshots
                            (player_id, captured_at, rp, rank_name, rank_div, online, in_match, state, state_since, source, raw)
                        VALUES
                            (:playerId, :capturedAt, :rp, :rankName, :rankDiv, :online, :inMatch, :state, :stateSince, :source,
                             CAST(:raw AS jsonb))
                        ON CONFLICT (player_id, captured_at) DO NOTHING""")
                .param("playerId", playerId)
                .param("capturedAt", Db.ts(s.at()))
                .param("rp", s.rp())
                .param("rankName", s.rankName())
                .param("rankDiv", s.rankDiv())
                .param("online", s.online())
                .param("inMatch", s.inMatch())
                .param("state", s.state())
                .param("stateSince", Db.ts(s.stateSince()))
                .param("source", source)
                .param("raw", rawJson)
                .update();
        return rows == 1;
    }

    /** Streams snapshots in time order (oldest first), the order the engine needs. */
    public void forEachSince(Instant from, Consumer<Snapshot> consumer) {
        jdbc.sql("""
                        SELECT p.name, s.captured_at, s.rp, s.rank_name, s.rank_div, s.online, s.in_match, s.state, s.state_since
                        FROM rp_snapshots s JOIN players p ON p.id = s.player_id
                        WHERE s.captured_at >= :from
                        ORDER BY s.captured_at, s.id""")
                .param("from", Db.ts(from))
                .query((RowCallbackHandler) rs -> consumer.accept(map(rs)));
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM rp_snapshots").query(Long.class).single();
    }

    static Snapshot map(ResultSet rs) throws SQLException {
        return new Snapshot(
                rs.getString("name"),
                Db.instant(rs, "captured_at"),
                Db.intOrNull(rs, "rp"),
                rs.getString("rank_name"),
                Db.intOrNull(rs, "rank_div"),
                Db.boolOrNull(rs, "online"),
                Db.boolOrNull(rs, "in_match"),
                rs.getString("state"),
                Db.instant(rs, "state_since"));
    }
}
