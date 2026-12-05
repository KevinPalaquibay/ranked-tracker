package com.kevinpalaquibay.rankedtracker.domain;

import java.util.List;

/**
 * Scores guesses against what really happened, so "the LLM guessed right" is a measured number,
 * not a feeling.
 *
 * <ul>
 *   <li><b>Accuracy:</b> a guess of 50% or more counts as "yes, final zone".</li>
 *   <li><b>Brier score:</b> mean of (probability - outcome)^2. 0 is perfect; lower is better.
 *       It rewards honest confidence: saying 90% and being wrong costs more than saying 60%.</li>
 *   <li><b>Baseline Brier:</b> the score of always guessing the squad's base rate. A model that
 *       can't beat this isn't learning anything from the match clock.</li>
 * </ul>
 */
public final class PredictionScorer {

    public record Scored(double probability, boolean outcome) {}

    public record Score(int n, int correct, double accuracy, double brier, double baselineBrier, double baseRate) {

        public boolean beatsBaseline() {
            return n > 0 && brier < baselineBrier;
        }
    }

    private PredictionScorer() {}

    public static Score score(List<Scored> predictions) {
        int n = predictions.size();
        if (n == 0) {
            return new Score(0, 0, 0, 0, 0, 0);
        }
        int correct = 0;
        int positives = 0;
        double brier = 0;
        for (Scored p : predictions) {
            boolean saidYes = p.probability() >= 0.5;
            if (saidYes == p.outcome()) {
                correct++;
            }
            if (p.outcome()) {
                positives++;
            }
            double o = p.outcome() ? 1 : 0;
            brier += (p.probability() - o) * (p.probability() - o);
        }
        double baseRate = positives / (double) n;
        double baseline = 0;
        for (Scored p : predictions) {
            double o = p.outcome() ? 1 : 0;
            baseline += (baseRate - o) * (baseRate - o);
        }
        return new Score(n, correct, correct / (double) n, brier / n, baseline / n, baseRate);
    }
}
