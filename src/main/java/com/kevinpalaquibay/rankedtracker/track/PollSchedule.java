package com.kevinpalaquibay.rankedtracker.track;

import java.time.Duration;
import java.time.Instant;

/**
 * Poll timing, kept pure so it can be tested. Polls run at a fixed rate aligned to the clock
 * (:00 and :30 for a 30 s interval, plus a small offset), and each reading is stamped with the
 * slot it belongs to.
 *
 * <p>Why: with fixed-delay scheduling each cycle took the poll time (about 6 s for 3 players at
 * 1 request per 2 s) plus 30 s, so the start time drifted and rounding down to the 30 s slot
 * skipped one slot every few minutes (seen on Dec 3: no 23:08:00 or 23:12:00 readings).
 */
public final class PollSchedule {

    private PollSchedule() {}

    /** Delay until the first poll: the next slot boundary plus {@code offset}, at least {@code minimum}. */
    public static Duration initialDelay(Instant now, Duration interval, Duration offset, Duration minimum) {
        long intervalMs = interval.toMillis();
        long nowMs = now.toEpochMilli();
        long nextSlot = (nowMs / intervalMs + 1) * intervalMs;
        long delay = nextSlot + offset.toMillis() - nowMs;
        while (delay < minimum.toMillis()) {
            delay += intervalMs;
        }
        return Duration.ofMillis(delay);
    }

    /** The slot a poll starting at {@code now} belongs to. */
    public static Instant slot(Instant now, Duration interval) {
        long intervalMs = interval.toMillis();
        return Instant.ofEpochMilli(now.toEpochMilli() / intervalMs * intervalMs);
    }
}
