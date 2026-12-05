package com.kevinpalaquibay.rankedtracker.domain;

/**
 * Maps a probability to the hedge word the commentary must use. The app decides how sure to
 * sound; the language model only decides how to say it.
 */
public enum Confidence {
    LONG_SHOT("a long shot"),
    MAYBE("maybe"),
    PROBABLY("probably"),
    ALMOST_CERTAINLY("almost certainly");

    private final String phrase;

    Confidence(String phrase) {
        this.phrase = phrase;
    }

    public String phrase() {
        return phrase;
    }

    public static Confidence of(double probability) {
        if (probability >= 0.85) {
            return ALMOST_CERTAINLY;
        }
        if (probability >= 0.6) {
            return PROBABLY;
        }
        if (probability >= 0.35) {
            return MAYBE;
        }
        return LONG_SHOT;
    }
}
