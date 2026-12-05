package com.kevinpalaquibay.rankedtracker.commentary;

import com.kevinpalaquibay.rankedtracker.domain.Confidence;
import com.kevinpalaquibay.rankedtracker.domain.SquadGrouper;
import com.kevinpalaquibay.rankedtracker.domain.SquadGrouper.Member;
import com.kevinpalaquibay.rankedtracker.domain.SquadGrouper.SquadGame;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.ForecastKind;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RankChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides <i>when</i> to say something and <i>what facts</i> to say it with. Pure logic.
 *
 * <ul>
 *   <li><b>Final-zone guess:</b> once per squad game, when the first player's match clock passes
 *       the final-zone time.</li>
 *   <li><b>Squad game:</b> one line per match for the whole trio, sent when every player's result
 *       is in (or the grouping window has passed), including whether the guess was right.</li>
 *   <li><b>Rank change:</b> immediately.</li>
 *   <li><b>Session summary:</b> when the last open session in the squad closes.</li>
 * </ul>
 * One message per event keeps a 6-hour session from spamming Discord or the API bill.
 */
public final class CommentaryPlanner {

    public enum Kind { FINAL_ZONE_GUESS, SQUAD_GAME, RANK_CHANGE, SESSION_SUMMARY }

    public record Request(Kind kind, Instant at, Facts facts, String dedupeKey, String sessionKey, String gameKey) {}

    private final int squadSize;
    private final Duration squadWindow;
    private final int finalZoneRp;

    private final List<Member> pending = new ArrayList<>();
    private final Map<String, GameResolved> resolvedByKey = new HashMap<>();
    private final Map<String, Forecast> claims = new HashMap<>();
    private final Map<String, SessionChanged> openSessions = new LinkedHashMap<>();
    private final Map<String, SessionChanged> closedSessions = new LinkedHashMap<>();
    private Instant lastGuessAt;

    public CommentaryPlanner(int squadSize, Duration squadWindow, int finalZoneRp) {
        this.squadSize = squadSize;
        this.squadWindow = squadWindow;
        this.finalZoneRp = finalZoneRp;
    }

    public synchronized List<Request> onEvent(TrackerEvent event) {
        List<Request> out = new ArrayList<>();
        switch (event) {
            case Forecast f when f.kind() == ForecastKind.FINAL_ZONE_CLAIM -> {
                claims.put(f.gameKey(), f);
                if (lastGuessAt == null || Duration.between(lastGuessAt, f.at()).compareTo(squadWindow) > 0) {
                    lastGuessAt = f.at();
                    Facts facts = new Facts()
                            .put("event", "the squad is still in the match after the final-zone time")
                            .put("player", f.player())
                            .put("match_minutes", f.elapsed().toMinutes())
                            .put("hedge_word", Confidence.of(f.probability()).phrase())
                            .put("confidence_percent", Math.round(f.probability() * 100))
                            .put("evidence", f.evidence() == TrackerEvent.Evidence.REALTIME
                                    ? "the API says they are in a match"
                                    : "estimated from time since their last game");
                    out.add(new Request(Kind.FINAL_ZONE_GUESS, f.at(), facts, "guess:" + f.gameKey(), null, f.gameKey()));
                }
            }
            case GameResolved g when g.ranked() -> {
                pending.add(new Member(g.player(), g.gameKey(), g.endedAt(), g.delta(), true));
                resolvedByKey.put(g.gameKey(), g);
            }
            case RankChanged r -> {
                Facts facts = new Facts()
                        .put("event", r.promoted() ? "rank up" : "rank down")
                        .put("player", r.player())
                        .put("from", r.from())
                        .put("to", r.to());
                out.add(new Request(Kind.RANK_CHANGE, r.at(), facts, "rank:" + r.player() + ":" + r.at().getEpochSecond(), null, null));
            }
            case SessionChanged s -> onSession(s, out);
            default -> { }
        }
        return out;
    }

    /** Call once per poll cycle: emits squad-game lines whose results are complete. */
    public synchronized List<Request> flush(Instant now) {
        List<Request> out = new ArrayList<>();
        if (pending.isEmpty()) {
            return out;
        }
        List<Member> emitted = new ArrayList<>();
        for (SquadGame game : SquadGrouper.group(pending, squadWindow)) {
            boolean complete = game.isFullSquad(squadSize)
                    || Duration.between(game.endedAt(), now).compareTo(squadWindow) >= 0;
            if (!complete) {
                continue;
            }
            out.add(squadGameRequest(game));
            emitted.addAll(game.members());
        }
        pending.removeAll(emitted);
        emitted.forEach(m -> resolvedByKey.remove(m.gameKey()));
        return out;
    }

    private Request squadGameRequest(SquadGame game) {
        Facts facts = new Facts().put("event", "squad game finished");
        String sessionKey = null;
        for (Member m : game.members()) {
            facts.put(m.player() + "_rp_change", Facts.signed(m.delta()));
            GameResolved g = resolvedByKey.get(m.gameKey());
            if (g != null) {
                facts.put(m.player() + "_rp_now", g.rpAfter());
                if (g.inMatch() != null) {
                    facts.put(m.player() + "_minutes_in_match", g.inMatch().toMinutes());
                }
                sessionKey = sessionKey == null ? g.sessionKey() : sessionKey;
            }
        }
        if (game.members().size() > 1) {
            facts.put("squad_rp_change", Facts.signed(game.totalDelta()));
        }
        boolean guessReported = false;
        for (Member m : game.members()) {
            Forecast claim = claims.remove(m.gameKey());
            if (claim != null && !guessReported) {
                guessReported = true;
                boolean right = m.delta() >= finalZoneRp;
                facts.put("final_zone_guess", Confidence.of(claim.probability()).phrase()
                        + " (" + Math.round(claim.probability() * 100) + "%)");
                facts.put("guess_was", right ? "right" : "wrong");
            }
        }
        Member first = game.members().get(0);
        return new Request(Kind.SQUAD_GAME, game.endedAt(), facts, "game:" + first.gameKey(), sessionKey, first.gameKey());
    }

    private void onSession(SessionChanged s, List<Request> out) {
        if (s.status() != SessionStatus.CLOSED) {
            openSessions.put(s.player(), s);
            return;
        }
        openSessions.remove(s.player());
        closedSessions.put(s.player(), s);
        if (!openSessions.isEmpty()) {
            return;
        }
        Facts facts = new Facts().put("event", "session over");
        int total = 0;
        Instant start = null;
        Instant end = null;
        for (SessionChanged c : closedSessions.values()) {
            facts.put(c.player() + "_rp_change", Facts.signed(c.delta()));
            facts.put(c.player() + "_ranked_games", c.rankedGames());
            facts.put(c.player() + "_peak_rp", c.peakRp());
            total += c.delta();
            start = start == null || c.startedAt().isBefore(start) ? c.startedAt() : start;
            end = end == null || c.endedAt().isAfter(end) ? c.endedAt() : end;
        }
        if (closedSessions.size() > 1) {
            facts.put("squad_rp_change", Facts.signed(total));
        }
        if (start != null && end != null) {
            Duration d = Duration.between(start, end);
            facts.put("session_length", d.toHours() + "h " + d.toMinutesPart() + "m");
        }
        out.add(new Request(Kind.SESSION_SUMMARY, s.at(), facts, "summary:" + s.sessionKey(), s.sessionKey(), null));
        closedSessions.clear();
    }
}
