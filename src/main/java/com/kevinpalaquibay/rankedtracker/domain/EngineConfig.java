package com.kevinpalaquibay.rankedtracker.domain;

import java.time.Duration;
import java.util.List;

/**
 * Every threshold the engine uses. They start as placeholders and get tuned from real sessions
 * (probe data + end-of-match photos), which is why none of them are hard-coded.
 *
 * @param idleClose         a session ends after this long with no match and no RP change
 * @param maxSession        sessions longer than this are split so one forgotten night can't skew stats
 * @param unrankedGrace     out of a match this long with no RP change means it was a non-ranked mode
 * @param finalZoneAt       match time at which "probably in final zone" is claimed
 * @param checkpoints       match times at which the engine forecasts P(reaching final zone)
 * @param lobbyGap          without realtime data, time assumed between games (queue + drop ship)
 * @param bigSwingRp        an RP change at least this big is worth a comment on its own
 * @param finalZoneRp       a game that gains at least this much counts as "made the final zone"
 * @param maxPlausibleDelta larger jumps are season resets or API glitches, not games. Was 400 until a
 *                          real promotion game (+418, Gold 1 to Platinum 4) was dropped on Dec 3.
 */
public record EngineConfig(
        Duration idleClose,
        Duration maxSession,
        Duration unrankedGrace,
        Duration finalZoneAt,
        List<Duration> checkpoints,
        Duration lobbyGap,
        int bigSwingRp,
        int finalZoneRp,
        int maxPlausibleDelta) {

    public EngineConfig {
        checkpoints = List.copyOf(checkpoints);
        if (checkpoints.stream().anyMatch(c -> c.compareTo(finalZoneAt) >= 0)) {
            throw new IllegalArgumentException("checkpoints must come before finalZoneAt");
        }
    }

    public static EngineConfig defaults() {
        return new EngineConfig(
                Duration.ofMinutes(30),
                Duration.ofHours(6),
                Duration.ofMinutes(4),
                Duration.ofMinutes(17),
                List.of(Duration.ofMinutes(5), Duration.ofMinutes(10), Duration.ofMinutes(14)),
                Duration.ofSeconds(90),
                75,
                75,
                1000);
    }
}
