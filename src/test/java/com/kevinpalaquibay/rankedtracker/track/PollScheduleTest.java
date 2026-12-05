package com.kevinpalaquibay.rankedtracker.track;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PollScheduleTest {

    private static final Duration INTERVAL = Duration.ofSeconds(30);
    private static final Duration OFFSET = Duration.ofSeconds(2);
    private static final Instant HOUR = Instant.parse("2026-12-04T04:00:00Z");

    @Test
    void firstPollLandsJustAfterTheNextSlotBoundary() {
        Instant now = Instant.parse("2026-12-04T04:08:11.400Z");
        Duration d = PollSchedule.initialDelay(now, INTERVAL, OFFSET, Duration.ofSeconds(5));
        assertEquals(Instant.parse("2026-12-04T04:08:32Z"), now.plus(d));
    }

    @Test
    void aBoundaryTooCloseIsSkippedToRespectTheMinimumDelay() {
        Instant now = Instant.parse("2026-12-04T04:08:28Z");
        Duration d = PollSchedule.initialDelay(now, INTERVAL, OFFSET, Duration.ofSeconds(5));
        assertEquals(Instant.parse("2026-12-04T04:09:02Z"), now.plus(d));
    }

    @Test
    void fixedRatePollsFillEverySlotEvenWithJitter() {
        Set<Instant> slots = new HashSet<>();
        for (int i = 0; i < 120; i++) {
            Instant pollStart = HOUR.plus(OFFSET).plus(INTERVAL.multipliedBy(i)).plusMillis(i % 7 * 100);
            slots.add(PollSchedule.slot(pollStart, INTERVAL));
        }
        assertEquals(120, slots.size(), "one hour of polls: every slot filled exactly once");
    }

    @Test
    void theOldFixedDelayScheduleLeftGaps() {
        Instant t = HOUR.plus(OFFSET);
        for (int i = 0; i < 100; i++) {
            t = t.plus(INTERVAL).plusSeconds(6);
        }
        long slotsElapsed = Duration.between(HOUR, t).toSeconds() / INTERVAL.toSeconds();
        assertTrue(slotsElapsed >= 120, "100 polls of 30 s + 6 s work spanned 120 slots: 1 in 6 had no reading (Dec 3)");
    }
}
