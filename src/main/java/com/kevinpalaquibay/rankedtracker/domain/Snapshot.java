package com.kevinpalaquibay.rankedtracker.domain;

import java.time.Instant;

/**
 * One reading of one player from the Apex Legends Status API.
 *
 * <p>Snapshots are the raw truth of the system: every session, game and guess is derived from
 * them, so the whole history can be rebuilt by replaying snapshots in time order.
 *
 * @param player     gamer tag
 * @param at         when the reading was taken (the poll tick)
 * @param rp         ranked points, or null if the reading failed
 * @param rankName   e.g. "Gold"
 * @param rankDiv    1..4
 * @param online     realtime.isOnline, or null when the API sent no realtime block
 * @param inMatch    realtime.isInGame (or a currentState that says "match"), or null when unknown
 * @param state      realtime.currentState as sent, e.g. "inLobby"
 * @param stateSince realtime.currentStateSinceTimestamp, or null when the API sent -1
 */
public record Snapshot(
        String player,
        Instant at,
        Integer rp,
        String rankName,
        Integer rankDiv,
        Boolean online,
        Boolean inMatch,
        String state,
        Instant stateSince) {

    /** True when the API told us anything about match state for this reading. */
    public boolean hasRealtime() {
        return inMatch != null;
    }

    public boolean isInMatch() {
        return Boolean.TRUE.equals(inMatch);
    }

    public String rankLabel() {
        if (rankName == null) {
            return "unknown";
        }
        return rankDiv == null ? rankName : rankName + " " + rankDiv;
    }

    /** Convenience for tests and the importer: a reading with RP only and no realtime block. */
    public static Snapshot rpOnly(String player, Instant at, int rp) {
        return new Snapshot(player, at, rp, null, null, null, null, null, null);
    }
}
