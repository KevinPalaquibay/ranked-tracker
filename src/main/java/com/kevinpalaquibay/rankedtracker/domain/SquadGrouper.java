package com.kevinpalaquibay.rankedtracker.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The squad queues as a trio, so one match shows up as an RP change for each player at about the
 * same time. Games from different players that end within {@code window} of each other are
 * grouped into one squad game.
 */
public final class SquadGrouper {

    public record Member(String player, String gameKey, Instant endedAt, int delta, boolean ranked) {}

    public record SquadGame(Instant endedAt, List<Member> members) {

        public int totalDelta() {
            return members.stream().mapToInt(Member::delta).sum();
        }

        public boolean isFullSquad(int squadSize) {
            return members.size() == squadSize;
        }

        /** Placement points are shared by the squad; kills are not. The smallest gain is the closest to the shared part. */
        public int sharedDelta() {
            return members.stream().mapToInt(Member::delta).min().orElse(0);
        }
    }

    private SquadGrouper() {}

    public static List<SquadGame> group(List<Member> games, Duration window) {
        List<Member> sorted = new ArrayList<>(games);
        sorted.sort(Comparator.comparing(Member::endedAt));
        List<SquadGame> out = new ArrayList<>();
        List<Member> current = new ArrayList<>();
        Set<String> players = new HashSet<>();
        Instant groupStart = null;
        for (Member g : sorted) {
            boolean fits = groupStart != null
                    && Duration.between(groupStart, g.endedAt()).compareTo(window) <= 0
                    && !players.contains(g.player());
            if (!fits && !current.isEmpty()) {
                out.add(new SquadGame(groupStart, List.copyOf(current)));
                current.clear();
                players.clear();
            }
            if (current.isEmpty()) {
                groupStart = g.endedAt();
            }
            current.add(g);
            players.add(g.player());
        }
        if (!current.isEmpty()) {
            out.add(new SquadGame(groupStart, List.copyOf(current)));
        }
        return out;
    }
}
