package com.kevinpalaquibay.rankedtracker.live;

import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.MatchStarted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RankChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RpAdjusted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Flat, explicit JSON shapes for the browser. Built by hand (not by serializing domain records)
 * so the page's contract doesn't change when a domain class does, and payloads stay well under
 * Postgres NOTIFY's 8000-byte limit.
 */
public final class LiveEvents {

    private LiveEvents() {}

    public static Map<String, Object> reading(Snapshot s) {
        Map<String, Object> m = base("reading", s.player(), s.at().toString());
        m.put("rp", s.rp());
        m.put("rank", s.rankName() == null ? null : s.rankLabel());
        m.put("inMatch", s.inMatch());
        m.put("state", s.state());
        return m;
    }

    public static Map<String, Object> commentary(String kind, String text, String source, String at) {
        Map<String, Object> m = base("commentary", null, at);
        m.put("kind", kind);
        m.put("text", text);
        m.put("source", source);
        return m;
    }

    public static Map<String, Object> of(TrackerEvent event) {
        return switch (event) {
            case SessionChanged s -> {
                Map<String, Object> m = base("session", s.player(), s.at().toString());
                m.put("status", s.status().name());
                m.put("startedAt", s.startedAt().toString());
                m.put("delta", s.delta());
                m.put("rankedGames", s.rankedGames());
                m.put("peakRp", s.peakRp());
                yield m;
            }
            case MatchStarted ms -> {
                Map<String, Object> m = base("match_started", ms.player(), ms.at().toString());
                m.put("startedAt", ms.startedAt().toString());
                yield m;
            }
            case GameResolved g -> {
                Map<String, Object> m = base("game", g.player(), g.at().toString());
                m.put("delta", g.delta());
                m.put("rpAfter", g.rpAfter());
                m.put("ranked", g.ranked());
                m.put("inMatchSeconds", g.inMatch() == null ? null : g.inMatch().toSeconds());
                yield m;
            }
            case Forecast f -> {
                Map<String, Object> m = base("forecast", f.player(), f.at().toString());
                m.put("kind", f.kind().name());
                m.put("elapsedSeconds", f.elapsed().toSeconds());
                m.put("probability", Math.round(f.probability() * 1000) / 1000.0);
                m.put("evidence", f.evidence().name());
                yield m;
            }
            case RankChanged r -> {
                Map<String, Object> m = base("rank", r.player(), r.at().toString());
                m.put("from", r.from());
                m.put("to", r.to());
                m.put("promoted", r.promoted());
                yield m;
            }
            case RpAdjusted a -> {
                Map<String, Object> m = base("adjustment", a.player(), a.at().toString());
                m.put("from", a.from());
                m.put("to", a.to());
                yield m;
            }
        };
    }

    private static Map<String, Object> base(String type, String player, String at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("player", player);
        m.put("at", at);
        return m;
    }
}
