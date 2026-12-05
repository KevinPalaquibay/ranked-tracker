package com.kevinpalaquibay.rankedtracker.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * What the engine concluded from a snapshot. Events are facts, not commands: the projector
 * writes them to Postgres, the live feed streams them and the commentary planner reacts to them.
 *
 * <p>Every event carries a deterministic key (session key, game key), so applying the same event
 * twice (for example while replaying snapshots after a restart) updates rows instead of
 * duplicating them.
 */
public sealed interface TrackerEvent {

    String player();

    Instant at();

    enum SessionStatus { OPENED, UPDATED, CLOSED }

    /** How a game was detected. */
    enum Evidence {
        /** The API reported the match start and end (realtime block). */
        REALTIME,
        /** Only an RP change was seen; start time is unknown. */
        RP_ONLY
    }

    enum ForecastKind {
        /** "P(reaching final zone)" at a checkpoint during the match. */
        CHECKPOINT,
        /** The "probably in final zone" claim made when the match clock passes finalZoneAt. */
        FINAL_ZONE_CLAIM
    }

    record SessionChanged(
            String player,
            Instant at,
            String sessionKey,
            SessionStatus status,
            Instant startedAt,
            Instant endedAt,
            int startRp,
            int currentRp,
            int peakRp,
            int lowRp,
            int rankedGames,
            int unrankedGames) implements TrackerEvent {

        public int delta() {
            return currentRp - startRp;
        }
    }

    record MatchStarted(String player, Instant at, String gameKey, Instant startedAt) implements TrackerEvent {}

    record GameResolved(
            String player,
            Instant at,
            String gameKey,
            String sessionKey,
            Instant startedAt,
            Instant endedAt,
            int rpBefore,
            int rpAfter,
            boolean ranked,
            Duration inMatch,
            Evidence evidence) implements TrackerEvent {

        public int delta() {
            return rpAfter - rpBefore;
        }
    }

    record Forecast(
            String player,
            Instant at,
            String gameKey,
            ForecastKind kind,
            Duration elapsed,
            double probability,
            Evidence evidence) implements TrackerEvent {}

    record RankChanged(
            String player, Instant at, String from, String to, boolean promoted) implements TrackerEvent {}

    /** A jump too large to be a game (season reset, API glitch). Recorded, never scored. */
    record RpAdjusted(String player, Instant at, int from, int to) implements TrackerEvent {}
}
