package com.kevinpalaquibay.rankedtracker.commentary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kevinpalaquibay.rankedtracker.commentary.CommentaryPlanner.Kind;
import com.kevinpalaquibay.rankedtracker.commentary.CommentaryPlanner.Request;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Evidence;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.ForecastKind;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommentaryLogicTest {

    private static final Instant T = Instant.parse("2026-12-05T02:00:00Z");

    private static GameResolved game(String player, String key, int seconds, int delta) {
        Instant end = T.plusSeconds(seconds);
        return new GameResolved(player, end, key, "s:" + player, end.minusSeconds(900), end, 8000, 8000 + delta,
                true, Duration.ofMinutes(15), Evidence.REALTIME);
    }

    private static Forecast claim(String player, String key, int seconds, double p) {
        return new Forecast(player, T.plusSeconds(seconds), key, ForecastKind.FINAL_ZONE_CLAIM,
                Duration.ofMinutes(17), p, Evidence.REALTIME);
    }

    @Test
    void oneGuessPerSquadGameThenOneLineWithTheVerdict() {
        CommentaryPlanner planner = new CommentaryPlanner(3, Duration.ofMinutes(3), 75);
        List<Request> guesses = planner.onEvent(claim("A", "a1", 0, 0.72));
        assertEquals(1, guesses.size());
        assertEquals(Kind.FINAL_ZONE_GUESS, guesses.get(0).kind());
        assertEquals("probably", guesses.get(0).facts().get("hedge_word"));
        assertTrue(planner.onEvent(claim("B", "b1", 20, 0.72)).isEmpty(), "teammates don't repeat the guess");

        planner.onEvent(game("A", "a1", 300, 120));
        planner.onEvent(game("B", "b1", 330, 110));
        assertTrue(planner.flush(T.plusSeconds(340)).isEmpty(), "wait for the third player");

        planner.onEvent(game("C", "c1", 360, 95));
        List<Request> lines = planner.flush(T.plusSeconds(361));
        assertEquals(1, lines.size());
        Facts f = lines.get(0).facts();
        assertEquals("+120", f.get("A_rp_change"));
        assertEquals("+325", f.get("squad_rp_change"));
        assertEquals("right", f.get("guess_was"));
        assertTrue(planner.flush(T.plusSeconds(900)).isEmpty(), "never sent twice");
    }

    @Test
    void aLoneResultIsSentOnceTheWindowPasses() {
        CommentaryPlanner planner = new CommentaryPlanner(3, Duration.ofMinutes(3), 75);
        planner.onEvent(game("A", "a1", 0, -35));
        assertTrue(planner.flush(T.plusSeconds(60)).isEmpty());
        assertEquals(1, planner.flush(T.plusSeconds(181)).size());
    }

    @Test
    void summaryWaitsForTheLastOpenSession() {
        CommentaryPlanner planner = new CommentaryPlanner(2, Duration.ofMinutes(3), 75);
        planner.onEvent(session("A", SessionStatus.OPENED, 0, 0));
        planner.onEvent(session("B", SessionStatus.OPENED, 0, 0));
        assertTrue(planner.onEvent(session("A", SessionStatus.CLOSED, 7200, 150)).isEmpty());
        List<Request> summary = planner.onEvent(session("B", SessionStatus.CLOSED, 7500, -40));
        assertEquals(1, summary.size());
        assertEquals("+110", summary.get(0).facts().get("squad_rp_change"));
        assertEquals("2h 5m", summary.get(0).facts().get("session_length"));
    }

    private static SessionChanged session(String player, SessionStatus status, int endSeconds, int delta) {
        Instant end = status == SessionStatus.CLOSED ? T.plusSeconds(endSeconds) : null;
        return new SessionChanged(player, T.plusSeconds(endSeconds), "s:" + player, status, T, end,
                8000, 8000 + delta, 8200, 7900, 6, 1);
    }

    @Test
    void groundingRejectsInventedNumbersAndMassPings() {
        GroundingCheck check = new GroundingCheck(280);
        Facts facts = new Facts().put("A_rp_change", "+45").put("match_minutes", 17).put("confidence_percent", 72);
        assertTrue(check.check("17 minutes deep, 72% sure we're in final ring. +45 for A.", facts).ok());
        assertTrue(check.check("Top 3 energy.", facts).ok(), "small counting words are fine");
        assertFalse(check.check("A dropped 12 kills!", facts).ok());
        assertFalse(check.check("@everyone look", facts).ok());
        assertFalse(check.check("", facts).ok());
        assertFalse(check.check("x".repeat(281), facts).ok());
    }

    @Test
    void templatesAlwaysProduceText() {
        Facts game = new Facts().put("A_rp_change", "+45").put("B_rp_change", "-12").put("squad_rp_change", "+33");
        String line = TemplateVoice.render(Kind.SQUAD_GAME, game);
        assertEquals("Game done: A +45, B -12 (squad +33).", line);
        assertTrue(new GroundingCheck(280).check(line, game).ok(), "templates pass their own guardrail");
    }
}
