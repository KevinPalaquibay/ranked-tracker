package com.kevinpalaquibay.rankedtracker.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small, explainable model built from the squad's own match history.
 *
 * <p><b>Checkpoint forecasts</b> use the empirical survival curve of match durations:
 * {@code P(reach F | alive at t) = S(F) / S(t)}, where {@code S(t)} is the share of matches that
 * lasted at least {@code t}. Before there is any data, a prior of evenly spaced pseudo-matches
 * between {@code priorMin} and {@code priorMax} (2 to 20 minutes, from how the squad describes
 * its games) keeps the answer sensible; real games outweigh it after a handful of matches.
 *
 * <p><b>The final-zone claim</b> uses a Beta(1, 1) prior (Laplace smoothing): of past matches that
 * were still running at the final-zone time, how many really ended with a big RP gain.
 *
 * <p>Deliberately not a neural network: with a few dozen games, an explainable estimate you can
 * score beats a black box you can't.
 */
public final class EmpiricalForecaster implements Forecaster {

    private record Observation(Long seconds, boolean madeFinalZone) {}

    private final long finalZoneSeconds;
    private final List<double[]> prior = new ArrayList<>();
    private final Map<String, Observation> observed = new LinkedHashMap<>();

    public EmpiricalForecaster(Duration finalZoneAt, Duration priorMin, Duration priorMax, int priorPoints, double priorWeight) {
        if (priorPoints < 2 || priorWeight <= 0) {
            throw new IllegalArgumentException("need at least 2 prior points and a positive weight");
        }
        this.finalZoneSeconds = finalZoneAt.toSeconds();
        double step = (priorMax.toSeconds() - priorMin.toSeconds()) / (double) (priorPoints - 1);
        for (int i = 0; i < priorPoints; i++) {
            prior.add(new double[] {priorMin.toSeconds() + i * step, priorWeight / priorPoints});
        }
    }

    public static EmpiricalForecaster withDefaults(Duration finalZoneAt) {
        return new EmpiricalForecaster(finalZoneAt, Duration.ofMinutes(2), Duration.ofMinutes(20), 10, 5.0);
    }

    @Override
    public synchronized double reachFinalZone(Duration elapsed) {
        double atElapsed = survival(elapsed.toSeconds());
        if (atElapsed <= 0) {
            return 0.5;
        }
        return clamp(survival(finalZoneSeconds) / atElapsed);
    }

    @Override
    public synchronized double finalZoneClaimConfidence() {
        int reached = 0;
        int hits = 0;
        for (Observation o : observed.values()) {
            if (o.seconds() != null && o.seconds() >= finalZoneSeconds) {
                reached++;
                if (o.madeFinalZone()) {
                    hits++;
                }
            }
        }
        return (hits + 1.0) / (reached + 2.0);
    }

    @Override
    public synchronized void observe(String gameKey, Duration inMatch, boolean madeFinalZone) {
        observed.putIfAbsent(gameKey, new Observation(inMatch == null ? null : inMatch.toSeconds(), madeFinalZone));
    }

    @Override
    public synchronized int observations() {
        return observed.size();
    }

    private double survival(long t) {
        double total = 0;
        double atLeast = 0;
        for (double[] p : prior) {
            total += p[1];
            if (p[0] >= t) {
                atLeast += p[1];
            }
        }
        for (Observation o : observed.values()) {
            if (o.seconds() == null) {
                continue;
            }
            total += 1;
            if (o.seconds() >= t) {
                atLeast += 1;
            }
        }
        return total == 0 ? 0 : atLeast / total;
    }

    private static double clamp(double p) {
        return Math.max(0, Math.min(1, p));
    }
}
