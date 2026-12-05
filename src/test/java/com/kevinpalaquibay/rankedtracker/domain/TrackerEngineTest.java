package com.kevinpalaquibay.rankedtracker.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Evidence;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.ForecastKind;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.MatchStarted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RankChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RpAdjusted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrackerEngineTest {

    private static final Instant T0 = Instant.parse("2026-12-05T01:00:00Z");
    private static final String P = "StabbedZombie";

    private final EngineConfig config = EngineConfig.defaults();

    private TrackerEngine engine() {
        return new TrackerEngine(config, EmpiricalForecaster.withDefaults(config.finalZoneAt()));
    }

    private static Instant at(int minutes, int seconds) {
        return T0.plusSeconds(minutes * 60L + seconds);
    }

    private static Snapshot lobby(Instant at, int rp) {
        return new Snapshot(P, at, rp, "Gold", 1, true, false, "inLobby", null);
    }

    private static Snapshot match(Instant at, int rp, Instant since) {
        return new Snapshot(P, at, rp, "Gold", 1, true, true, "inMatch", since);
    }

    private static <T> List<T> ofType(List<TrackerEvent> events, Class<T> type) {
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static List<TrackerEvent> feed(TrackerEngine engine, List<Snapshot> snapshots) {
        List<TrackerEvent> all = new ArrayList<>();
        snapshots.forEach(s -> all.addAll(engine.onSnapshot(s)));
        return all;
    }

    @Test
    void realtimeGameResolvesOnceRpIsStable() {
        Instant start = at(1, 10);
        List<TrackerEvent> events = feed(engine(), List.of(
                lobby(at(0, 0), 8400),
                match(at(1, 30), 8400, start),
                match(at(6, 0), 8400, start),
                lobby(at(13, 0), 8400),
                lobby(at(13, 30), 8460),
                lobby(at(14, 0), 8460)));

        List<GameResolved> games = ofType(events, GameResolved.class);
        assertEquals(1, games.size());
        GameResolved g = games.get(0);
        assertEquals(60, g.delta());
        assertTrue(g.ranked());
        assertEquals(Evidence.REALTIME, g.evidence());
        assertEquals(start, g.startedAt());
        assertEquals(at(13, 0), g.endedAt());
        assertEquals(Duration.between(start, at(13, 0)), g.inMatch());
        assertEquals("rt:" + P + ":" + start.getEpochSecond(), g.gameKey());

        List<SessionChanged> sessions = ofType(events, SessionChanged.class);
        assertEquals(SessionStatus.OPENED, sessions.get(0).status());
        assertEquals(start, sessions.get(0).startedAt());
        SessionChanged last = sessions.get(sessions.size() - 1);
        assertEquals(1, last.rankedGames());
        assertEquals(60, last.delta());
        assertEquals(8460, last.peakRp());
    }

    @Test
    void entryCostDipDuringMatchIsNotAGame() {
        Instant start = at(1, 0);
        List<TrackerEvent> events = feed(engine(), List.of(
                lobby(at(0, 0), 8400),
                match(at(1, 30), 8400, start),
                match(at(2, 0), 8365, start),
                match(at(2, 30), 8365, start),
                match(at(8, 0), 8365, start),
                lobby(at(9, 0), 8365),
                lobby(at(9, 30), 8420),
                lobby(at(10, 0), 8420)));

        List<GameResolved> games = ofType(events, GameResolved.class);
        assertEquals(1, games.size());
        assertEquals(20, games.get(0).delta());
    }

    @Test
    void nonRankedModeIsLabelledUnrankedAfterGrace() {
        Instant start = at(1, 0);
        List<TrackerEvent> events = feed(engine(), List.of(
                lobby(at(0, 0), 8400),
                match(at(1, 30), 8400, start),
                lobby(at(10, 0), 8400),
                lobby(at(12, 0), 8400),
                lobby(at(14, 30), 8400)));

        List<GameResolved> games = ofType(events, GameResolved.class);
        assertEquals(1, games.size());
        assertFalse(games.get(0).ranked());
        assertEquals(0, games.get(0).delta());
        SessionChanged last = ofType(events, SessionChanged.class).getLast();
        assertEquals(0, last.rankedGames());
        assertEquals(1, last.unrankedGames());
    }

    @Test
    void finalZoneClaimIsMadeOnceAndCheckpointsOncePerMatch() {
        Instant start = at(0, 0);
        List<Snapshot> snaps = new ArrayList<>();
        snaps.add(lobby(at(0, 0).minusSeconds(30), 8400));
        for (int s = 30; s <= 19 * 60; s += 30) {
            snaps.add(match(T0.plusSeconds(s), 8400, start));
        }
        List<Forecast> forecasts = ofType(feed(engine(), snaps), Forecast.class);

        List<Forecast> claims = forecasts.stream().filter(f -> f.kind() == ForecastKind.FINAL_ZONE_CLAIM).toList();
        List<Forecast> checkpoints = forecasts.stream().filter(f -> f.kind() == ForecastKind.CHECKPOINT).toList();
        assertEquals(1, claims.size());
        assertEquals(Duration.ofMinutes(17), claims.get(0).elapsed());
        assertEquals(3, checkpoints.size());
        assertTrue(checkpoints.get(0).probability() < checkpoints.get(2).probability(),
                "surviving longer should make the final zone more likely");
    }

    @Test
    void rpOnlyModeDetectsGamesAndEstimatesTheMatchClock() {
        TrackerEngine engine = engine();
        List<TrackerEvent> events = feed(engine, List.of(
                Snapshot.rpOnly(P, at(0, 0), 8400),
                Snapshot.rpOnly(P, at(0, 30), 8450),
                Snapshot.rpOnly(P, at(1, 0), 8450)));
        List<GameResolved> first = ofType(events, GameResolved.class);
        assertEquals(1, first.size());
        assertEquals(Evidence.RP_ONLY, first.get(0).evidence());
        assertNull(first.get(0).inMatch());
        assertEquals(at(0, 30), first.get(0).endedAt());

        List<Snapshot> next = new ArrayList<>();
        for (int s = 90; s <= 20 * 60; s += 30) {
            next.add(Snapshot.rpOnly(P, T0.plusSeconds(s), 8450));
        }
        next.add(Snapshot.rpOnly(P, at(20, 30), 8530));
        next.add(Snapshot.rpOnly(P, at(21, 0), 8530));
        List<TrackerEvent> later = feed(engine, next);

        List<Forecast> forecasts = ofType(later, Forecast.class);
        assertTrue(forecasts.stream().anyMatch(f -> f.kind() == ForecastKind.FINAL_ZONE_CLAIM));
        assertTrue(forecasts.stream().allMatch(f -> f.evidence() == Evidence.RP_ONLY));
        GameResolved second = ofType(later, GameResolved.class).get(0);
        assertEquals(80, second.delta());
        assertTrue(forecasts.stream().allMatch(f -> f.gameKey().equals(second.gameKey())),
                "guesses must link to the game they were about, or they can't be scored");
    }

    @Test
    void theFirstTwoRpOnlyGamesOfASessionGetDifferentKeys() {
        List<Snapshot> readings = new ArrayList<>();
        for (int s = 0; s <= 30 * 60; s += 30) {
            readings.add(Snapshot.rpOnly(P, T0.plusSeconds(s), 8696));
        }
        readings.add(Snapshot.rpOnly(P, at(30, 30), 8703));
        readings.add(Snapshot.rpOnly(P, at(31, 0), 8703));
        for (int s = 31 * 60 + 30; s <= 45 * 60; s += 30) {
            readings.add(Snapshot.rpOnly(P, T0.plusSeconds(s), 8703));
        }
        readings.add(Snapshot.rpOnly(P, at(45, 30), 8724));
        readings.add(Snapshot.rpOnly(P, at(46, 0), 8724));

        List<TrackerEvent> events = feed(engine(), readings);
        List<GameResolved> games = ofType(events, GameResolved.class);
        assertEquals(2, games.size());
        assertEquals(7, games.get(0).delta());
        assertEquals(21, games.get(1).delta());
        assertFalse(games.get(0).gameKey().equals(games.get(1).gameKey()),
                "the session's first game must not share a key with the second, or the second overwrites it");
        assertEquals(at(30, 0), ofType(events, SessionChanged.class).get(0).startedAt());
    }

    @Test
    void sessionClosesAfterIdleAndANewOneOpensLater() {
        Instant start = at(1, 0);
        Instant later = at(90, 0);
        List<TrackerEvent> events = feed(engine(), List.of(
                lobby(at(0, 0), 8400),
                match(at(1, 30), 8400, start),
                lobby(at(10, 0), 8400),
                lobby(at(10, 30), 8440),
                lobby(at(11, 0), 8440),
                lobby(at(50, 0), 8440),
                match(later.plusSeconds(30), 8440, later)));

        List<SessionChanged> sessions = ofType(events, SessionChanged.class);
        SessionChanged closed = sessions.stream().filter(s -> s.status() == SessionStatus.CLOSED).findFirst().orElseThrow();
        assertEquals(at(11, 0), closed.endedAt());
        assertEquals(40, closed.delta());
        long opened = sessions.stream().filter(s -> s.status() == SessionStatus.OPENED).count();
        assertEquals(2, opened);
    }

    @Test
    void replayingTheSameSnapshotsEmitsNothingNewAndIsDeterministic() {
        Instant start = at(1, 0);
        List<Snapshot> snaps = List.of(
                lobby(at(0, 0), 8400), match(at(1, 30), 8400, start), lobby(at(12, 0), 8400),
                lobby(at(12, 30), 8380), lobby(at(13, 0), 8380));
        TrackerEngine a = engine();
        List<TrackerEvent> first = feed(a, snaps);
        assertTrue(feed(a, snaps).isEmpty(), "old or duplicate snapshots must be ignored");
        assertEquals(first, feed(engine(), snaps), "same input, same events");
    }

    @Test
    void hugeJumpIsAnAdjustmentNotAGame() {
        List<TrackerEvent> events = feed(engine(), List.of(
                lobby(at(0, 0), 8400), lobby(at(0, 30), 2000), lobby(at(1, 0), 2000)));
        assertEquals(1, ofType(events, RpAdjusted.class).size());
        assertTrue(ofType(events, GameResolved.class).isEmpty());
    }

    @Test
    void aPromotionGameWorthMoreThan400IsStillAGame() {
        Snapshot before = new Snapshot(P, at(0, 0), 8370, "Gold", 1, null, null, null, null);
        Snapshot jump = new Snapshot(P, at(1, 0), 8788, "Platinum", 4, null, null, null, null);
        Snapshot held = new Snapshot(P, at(1, 30), 8788, "Platinum", 4, null, null, null, null);
        List<TrackerEvent> events = feed(engine(), List.of(before, jump, held));
        List<GameResolved> games = ofType(events, GameResolved.class);
        assertEquals(1, games.size(), "the real Dec 3 promotion game: 8370 to 8788");
        assertEquals(418, games.get(0).delta());
        assertTrue(ofType(events, RpAdjusted.class).isEmpty());
        assertEquals(1, ofType(events, RankChanged.class).size());
    }

    @Test
    void rankChangeIsReported() {
        Snapshot before = new Snapshot(P, at(0, 0), 8990, "Gold", 1, true, false, "inLobby", null);
        Snapshot after = new Snapshot(P, at(0, 30), 9010, "Platinum", 4, true, false, "inLobby", null);
        List<RankChanged> ranks = ofType(feed(engine(), List.of(before, after)), RankChanged.class);
        assertEquals(1, ranks.size());
        assertEquals("Gold 1", ranks.get(0).from());
        assertEquals("Platinum 4", ranks.get(0).to());
        assertTrue(ranks.get(0).promoted());
    }

    @Test
    void stateSinceOlderThanThePreviousLobbyReadingIsClamped() {
        Instant stale = at(0, 0).minusSeconds(600);
        List<MatchStarted> started = ofType(feed(engine(), List.of(
                lobby(at(0, 0), 8400), match(at(0, 30), 8400, stale))), MatchStarted.class);
        assertEquals(at(0, 0), started.get(0).startedAt());
    }

    @Test
    void failedReadingsAreSkipped() {
        TrackerEngine engine = engine();
        engine.onSnapshot(lobby(at(0, 0), 8400));
        Snapshot failed = new Snapshot(P, at(0, 30), null, null, null, null, null, null, null);
        assertTrue(engine.onSnapshot(failed).isEmpty());
    }
}
