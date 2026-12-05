package com.kevinpalaquibay.rankedtracker.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kevinpalaquibay.rankedtracker.domain.PredictionScorer.Score;
import com.kevinpalaquibay.rankedtracker.domain.PredictionScorer.Scored;
import com.kevinpalaquibay.rankedtracker.domain.SquadGrouper.Member;
import com.kevinpalaquibay.rankedtracker.domain.SquadGrouper.SquadGame;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelAndScoringTest {

    private static final Duration F = Duration.ofMinutes(17);

    @Test
    void priorAloneGivesSensibleForecasts() {
        EmpiricalForecaster f = EmpiricalForecaster.withDefaults(F);
        double early = f.reachFinalZone(Duration.ofMinutes(5));
        double late = f.reachFinalZone(Duration.ofMinutes(14));
        assertTrue(early > 0 && early < late && late < 1, early + " then " + late);
        assertEquals(0.5, f.finalZoneClaimConfidence(), 1e-9);
    }

    @Test
    void realGamesMoveTheForecastAndObservingTwiceCountsOnce() {
        EmpiricalForecaster f = EmpiricalForecaster.withDefaults(F);
        for (int i = 0; i < 20; i++) {
            f.observe("long-" + i, Duration.ofMinutes(19), true);
            f.observe("long-" + i, Duration.ofMinutes(19), true);
        }
        assertEquals(20, f.observations());
        assertTrue(f.reachFinalZone(Duration.ofMinutes(5)) > 0.8);
        assertTrue(f.finalZoneClaimConfidence() > 0.9);

        f.observe("spectating", Duration.ofMinutes(18), false);
        assertTrue(f.finalZoneClaimConfidence() < 21.0 / 22.0 + 1e-9);
    }

    @Test
    void rpOnlyGamesDoNotDistortTheSurvivalCurve() {
        EmpiricalForecaster f = EmpiricalForecaster.withDefaults(F);
        double before = f.reachFinalZone(Duration.ofMinutes(10));
        f.observe("rp-only", null, true);
        assertEquals(before, f.reachFinalZone(Duration.ofMinutes(10)), 1e-9);
    }

    @Test
    void scorerMeasuresAccuracyBrierAndBaseline() {
        Score perfect = PredictionScorer.score(List.of(new Scored(1.0, true), new Scored(0.0, false)));
        assertEquals(1.0, perfect.accuracy(), 1e-9);
        assertEquals(0.0, perfect.brier(), 1e-9);
        assertTrue(perfect.beatsBaseline());

        Score coinFlip = PredictionScorer.score(List.of(
                new Scored(0.5, true), new Scored(0.5, false), new Scored(0.5, true), new Scored(0.5, false)));
        assertEquals(0.25, coinFlip.brier(), 1e-9);
        assertEquals(0.25, coinFlip.baselineBrier(), 1e-9);
        assertFalse(coinFlip.beatsBaseline());

        assertEquals(0, PredictionScorer.score(List.of()).n());
    }

    @Test
    void squadGamesGroupByEndTimeAndNeverPutOnePlayerTwice() {
        Instant t = Instant.parse("2026-12-05T02:00:00Z");
        List<SquadGame> games = SquadGrouper.group(List.of(
                new Member("A", "a1", t, 40, true),
                new Member("B", "b1", t.plusSeconds(60), 55, true),
                new Member("C", "c1", t.plusSeconds(100), 30, true),
                new Member("A", "a2", t.plusSeconds(150), -20, true)), Duration.ofMinutes(3));
        assertEquals(2, games.size());
        assertTrue(games.get(0).isFullSquad(3));
        assertEquals(125, games.get(0).totalDelta());
        assertEquals(30, games.get(0).sharedDelta());
        assertEquals(1, games.get(1).members().size());
    }

    @Test
    void confidenceWordsFollowTheProbability() {
        assertEquals(Confidence.LONG_SHOT, Confidence.of(0.1));
        assertEquals(Confidence.MAYBE, Confidence.of(0.5));
        assertEquals(Confidence.PROBABLY, Confidence.of(0.7));
        assertEquals(Confidence.ALMOST_CERTAINLY, Confidence.of(0.9));
    }

    @Test
    void configRejectsCheckpointsAfterTheFinalZone() {
        assertThrows(IllegalArgumentException.class, () -> new EngineConfig(
                Duration.ofMinutes(30), Duration.ofHours(6), Duration.ofMinutes(4), F,
                List.of(Duration.ofMinutes(18)), Duration.ofSeconds(90), 75, 75, 400));
    }
}
