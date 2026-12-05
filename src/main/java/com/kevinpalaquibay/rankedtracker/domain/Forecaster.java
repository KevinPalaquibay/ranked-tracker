package com.kevinpalaquibay.rankedtracker.domain;

import java.time.Duration;

/** Turns match time into probabilities. The engine asks; the commentary only phrases the answer. */
public interface Forecaster {

    /** P(the match lasts until the final zone | the squad is still in the match after {@code elapsed}). */
    double reachFinalZone(Duration elapsed);

    /**
     * Confidence that a squad still "in match" when the clock passes the final-zone time is really
     * alive in the final zone (and not spectating after a wipe).
     */
    double finalZoneClaimConfidence();

    /**
     * Learn from a finished ranked game. Idempotent per game key, so replaying history after a
     * restart never counts a game twice.
     *
     * @param inMatch       time in the match, or null when only an RP change was seen
     * @param madeFinalZone the outcome label (big RP gain, or a placement label from a photo)
     */
    void observe(String gameKey, Duration inMatch, boolean madeFinalZone);

    int observations();
}
