package com.kevinpalaquibay.rankedtracker.domain;

import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Evidence;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.ForecastKind;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.MatchStarted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RankChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RpAdjusted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a stream of snapshots into sessions, games and guesses. Pure logic: no clock, no I/O,
 * no Spring. Feed it the same snapshots and it emits the same events, which is what makes
 * replay-after-restart and rebuild-from-raw-files safe.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li><b>Match start:</b> the realtime block says the player is in a match. The start time is the
 *       API's {@code currentStateSinceTimestamp} when it is plausible, else the snapshot time.</li>
 *   <li><b>Game result:</b> RP differs from the baseline (RP after the last game) and has held the
 *       same value for two out-of-match readings in a row. Waiting for a stable value ignores
 *       entry-cost dips during a match and half-applied updates.</li>
 *   <li><b>Non-ranked game:</b> out of the match for {@code unrankedGrace} with RP unchanged.</li>
 *   <li><b>No realtime data:</b> games are detected from RP changes alone, and the match clock is
 *       estimated as time since the last game minus {@code lobbyGap}.</li>
 *   <li><b>Session end:</b> {@code idleClose} without a match or an RP change, or longer than
 *       {@code maxSession}.</li>
 * </ul>
 */
public final class TrackerEngine {

    private static final Duration MAX_STATE_AGE = Duration.ofMinutes(30);

    private final EngineConfig config;
    private final Forecaster forecaster;
    private final Map<String, PlayerState> players = new HashMap<>();

    public TrackerEngine(EngineConfig config, Forecaster forecaster) {
        this.config = config;
        this.forecaster = forecaster;
    }

    public Forecaster forecaster() {
        return forecaster;
    }

    public synchronized List<TrackerEvent> onSnapshot(Snapshot s) {
        List<TrackerEvent> out = new ArrayList<>();
        if (s.rp() == null) {
            return out;
        }
        PlayerState p = players.computeIfAbsent(s.player(), k -> new PlayerState());
        Snapshot prev = p.last;
        if (prev != null && !s.at().isAfter(prev.at())) {
            return out;
        }
        if (s.isInMatch()) {
            p.realtimeTrusted = true;
        }
        if (prev == null) {
            p.last = s;
            p.baseline = s.rp();
            p.lastAtBaseline = s.at();
            p.rank = s.rankName() == null ? null : s.rankLabel();
            if (s.isInMatch()) {
                Instant start = matchStart(s, null);
                openSession(p, s.player(), start, out);
                openGame(p, s, start, out);
                p.session.lastActivity = s.at();
            }
            return out;
        }

        maybeCloseSession(p, s, out);
        rankChange(p, s, out);
        if (s.rp() == p.baseline) {
            p.lastAtBaseline = s.at();
        }

        if (s.isInMatch()) {
            if (p.game != null && p.game.leftAt != null) {
                resolveBeforeRequeue(p, s, prev, out);
            }
            if (p.game == null) {
                Instant start = matchStart(s, prev);
                openSession(p, s.player(), start, out);
                openGame(p, s, start, out);
            }
            p.session.lastActivity = s.at();
            emitForecasts(s.player(), s.at(), p.game, Duration.between(p.game.startedAt, s.at()), out);
        } else {
            if (p.game != null && p.game.leftAt == null) {
                p.game.leftAt = s.at();
                if (p.session != null) {
                    p.session.lastActivity = s.at();
                }
            }
            virtualForecasts(p, s, out);
            resolve(p, s, prev, out);
        }
        p.last = s;
        return out;
    }

    // ---- sessions -------------------------------------------------------------------------

    private void openSession(PlayerState p, String player, Instant at, List<TrackerEvent> out) {
        if (p.session != null) {
            return;
        }
        SessionState ss = new SessionState();
        ss.key = "s:" + player + ":" + at.getEpochSecond();
        ss.startedAt = at;
        ss.startRp = p.baseline;
        ss.currentRp = p.baseline;
        ss.peakRp = p.baseline;
        ss.lowRp = p.baseline;
        ss.lastActivity = at;
        p.session = ss;
        out.add(sessionEvent(player, at, ss, SessionStatus.OPENED, null));
    }

    private void maybeCloseSession(PlayerState p, Snapshot s, List<TrackerEvent> out) {
        SessionState ss = p.session;
        if (ss == null) {
            return;
        }
        boolean midMatch = p.game != null && p.game.leftAt == null;
        boolean idle = !midMatch && Duration.between(ss.lastActivity, s.at()).compareTo(config.idleClose()) >= 0;
        boolean tooLong = p.game == null && Duration.between(ss.startedAt, s.at()).compareTo(config.maxSession()) >= 0;
        if (!idle && !tooLong) {
            return;
        }
        if (p.game != null) {
            closeAsUnranked(p, s.player(), s.at(), out);
        }
        Instant endedAt = idle ? ss.lastActivity : s.at();
        out.add(sessionEvent(s.player(), endedAt, ss, SessionStatus.CLOSED, endedAt));
        p.session = null;
        p.virtual = null;
        p.lastGameEnd = null;
    }

    private static SessionChanged sessionEvent(String player, Instant at, SessionState ss, SessionStatus status, Instant endedAt) {
        return new SessionChanged(player, at, ss.key, status, ss.startedAt, endedAt, ss.startRp, ss.currentRp,
                ss.peakRp, ss.lowRp, ss.rankedGames, ss.unrankedGames);
    }

    // ---- matches --------------------------------------------------------------------------

    private Instant matchStart(Snapshot s, Snapshot prev) {
        Instant since = s.stateSince();
        if (since == null || since.isAfter(s.at()) || Duration.between(since, s.at()).compareTo(MAX_STATE_AGE) > 0) {
            return s.at();
        }
        if (prev != null && since.isBefore(prev.at())) {
            return prev.at();
        }
        return since;
    }

    private void openGame(PlayerState p, Snapshot s, Instant start, List<TrackerEvent> out) {
        GameState g = new GameState();
        g.key = "rt:" + s.player() + ":" + start.getEpochSecond();
        g.startedAt = start;
        g.realtime = true;
        p.game = g;
        p.virtual = null;
        out.add(new MatchStarted(s.player(), s.at(), g.key, start));
    }

    private void emitForecasts(String player, Instant at, GameState g, Duration elapsed, List<TrackerEvent> out) {
        Evidence evidence = g.realtime ? Evidence.REALTIME : Evidence.RP_ONLY;
        if (elapsed.compareTo(config.finalZoneAt()) >= 0) {
            config.checkpoints().forEach(cp -> g.checkpointsDone.add(cp.toSeconds()));
            if (!g.claimed) {
                g.claimed = true;
                out.add(new Forecast(player, at, g.key, ForecastKind.FINAL_ZONE_CLAIM, config.finalZoneAt(),
                        forecaster.finalZoneClaimConfidence(), evidence));
            }
            return;
        }
        Duration latest = null;
        for (Duration cp : config.checkpoints()) {
            if (elapsed.compareTo(cp) >= 0 && g.checkpointsDone.add(cp.toSeconds())) {
                latest = cp;
            }
        }
        if (latest != null) {
            out.add(new Forecast(player, at, g.key, ForecastKind.CHECKPOINT, latest,
                    forecaster.reachFinalZone(latest), evidence));
        }
    }

    /** Without trustworthy realtime data, estimate the match clock from the time since the last game. */
    private void virtualForecasts(PlayerState p, Snapshot s, List<TrackerEvent> out) {
        if (p.realtimeTrusted || p.session == null || p.game != null) {
            return;
        }
        Instant anchor = anchor(p);
        if (p.virtual == null || !p.virtual.anchor.equals(anchor)) {
            GameState v = new GameState();
            v.key = rpOnlyKey(s.player(), anchor);
            v.anchor = anchor;
            v.startedAt = anchor.plus(config.lobbyGap());
            v.realtime = false;
            p.virtual = v;
        }
        Duration elapsed = Duration.between(p.virtual.startedAt, s.at());
        if (!elapsed.isNegative()) {
            emitForecasts(s.player(), s.at(), p.virtual, elapsed, out);
        }
    }

    // ---- results --------------------------------------------------------------------------

    private void resolve(PlayerState p, Snapshot s, Snapshot prev, List<TrackerEvent> out) {
        int rp = s.rp();
        boolean stableChange = rp != p.baseline && prev.rp() != null && rp == prev.rp() && !prev.isInMatch();
        if (stableChange) {
            int delta = rp - p.baseline;
            if (Math.abs(delta) > config.maxPlausibleDelta()) {
                out.add(new RpAdjusted(s.player(), s.at(), p.baseline, rp));
                if (p.game != null) {
                    closeAsUnranked(p, s.player(), s.at(), out);
                }
                p.baseline = rp;
                if (p.session != null) {
                    p.session.currentRp = rp;
                }
                return;
            }
            resolveRanked(p, s.player(), s.at(), prev.at(), rp, out);
        } else if (p.game != null && p.game.leftAt != null && rp == p.baseline
                && Duration.between(p.game.leftAt, s.at()).compareTo(config.unrankedGrace()) >= 0) {
            closeAsUnranked(p, s.player(), s.at(), out);
        }
    }

    private void resolveBeforeRequeue(PlayerState p, Snapshot s, Snapshot prev, List<TrackerEvent> out) {
        if (prev.rp() != null && prev.rp() != p.baseline && Math.abs(prev.rp() - p.baseline) <= config.maxPlausibleDelta()) {
            resolveRanked(p, s.player(), s.at(), prev.at(), prev.rp(), out);
        } else {
            closeAsUnranked(p, s.player(), s.at(), out);
        }
    }

    private void resolveRanked(PlayerState p, String player, Instant at, Instant firstSeen, int rpAfter, List<TrackerEvent> out) {
        String key;
        Instant startedAt;
        Instant endedAt;
        Duration inMatch;
        Evidence evidence;
        if (p.game != null) {
            GameState g = p.game;
            key = g.key;
            startedAt = g.startedAt;
            endedAt = g.leftAt != null ? g.leftAt : firstSeen;
            inMatch = Duration.between(startedAt, endedAt);
            evidence = Evidence.REALTIME;
        } else {
            openSession(p, player, rpOnlySessionStart(p, firstSeen), out);
            key = rpOnlyKey(player, anchor(p));
            startedAt = null;
            endedAt = firstSeen;
            inMatch = null;
            evidence = Evidence.RP_ONLY;
        }
        openSession(p, player, startedAt != null ? startedAt : firstSeen, out);
        SessionState ss = p.session;
        GameResolved resolved = new GameResolved(player, at, key, ss.key, startedAt, endedAt, p.baseline, rpAfter,
                true, inMatch, evidence);
        out.add(resolved);
        forecaster.observe(key, inMatch, resolved.delta() >= config.finalZoneRp());

        ss.currentRp = rpAfter;
        ss.peakRp = Math.max(ss.peakRp, rpAfter);
        ss.lowRp = Math.min(ss.lowRp, rpAfter);
        ss.rankedGames++;
        ss.lastActivity = at;
        out.add(sessionEvent(player, at, ss, SessionStatus.UPDATED, null));

        p.baseline = rpAfter;
        p.game = null;
        p.virtual = null;
        p.lastGameEnd = endedAt;
    }

    private void closeAsUnranked(PlayerState p, String player, Instant at, List<TrackerEvent> out) {
        GameState g = p.game;
        Instant endedAt = g.leftAt != null ? g.leftAt : at;
        String sessionKey = p.session == null ? null : p.session.key;
        out.add(new GameResolved(player, at, g.key, sessionKey, g.startedAt, endedAt, p.baseline, p.baseline, false,
                Duration.between(g.startedAt, endedAt), Evidence.REALTIME));
        if (p.session != null) {
            p.session.unrankedGames++;
            out.add(sessionEvent(player, at, p.session, SessionStatus.UPDATED, null));
        }
        p.game = null;
        p.lastGameEnd = endedAt;
    }

    private void rankChange(PlayerState p, Snapshot s, List<TrackerEvent> out) {
        if (s.rankName() == null) {
            return;
        }
        String now = s.rankLabel();
        if (p.rank != null && !p.rank.equals(now)) {
            boolean promoted = p.last.rp() != null && s.rp() > p.last.rp();
            out.add(new RankChanged(s.player(), s.at(), p.rank, now, promoted));
        }
        p.rank = now;
    }

    /**
     * A session opened by an RP change starts at the last reading still showing the old RP, not at
     * the first reading showing the new one. The first game is keyed by the session start and the
     * next game by the first game's end; if both were the same instant, the two games would share a
     * key and the second would overwrite the first.
     */
    private static Instant rpOnlySessionStart(PlayerState p, Instant firstSeen) {
        if (p.lastAtBaseline != null && p.lastAtBaseline.isBefore(firstSeen)) {
            return p.lastAtBaseline;
        }
        return firstSeen.minusSeconds(1);
    }

    private static Instant anchor(PlayerState p) {
        if (p.lastGameEnd != null) {
            return p.lastGameEnd;
        }
        return p.session.startedAt;
    }

    private static String rpOnlyKey(String player, Instant anchor) {
        return "rp:" + player + ":" + anchor.getEpochSecond();
    }

    // ---- state ----------------------------------------------------------------------------

    private static final class PlayerState {
        Snapshot last;
        int baseline;
        Instant lastAtBaseline;
        String rank;
        boolean realtimeTrusted;
        GameState game;
        GameState virtual;
        SessionState session;
        Instant lastGameEnd;
    }

    private static final class GameState {
        String key;
        Instant anchor;
        Instant startedAt;
        Instant leftAt;
        boolean realtime;
        boolean claimed;
        final Set<Long> checkpointsDone = new HashSet<>();
    }

    private static final class SessionState {
        String key;
        Instant startedAt;
        Instant lastActivity;
        int startRp;
        int currentRp;
        int peakRp;
        int lowRp;
        int rankedGames;
        int unrankedGames;
    }
}
