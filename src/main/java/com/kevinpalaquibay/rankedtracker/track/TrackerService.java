package com.kevinpalaquibay.rankedtracker.track;

import com.kevinpalaquibay.rankedtracker.apex.ApexClient;
import com.kevinpalaquibay.rankedtracker.apex.ApexParser;
import com.kevinpalaquibay.rankedtracker.commentary.CommentaryService;
import com.kevinpalaquibay.rankedtracker.config.Roles;
import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import com.kevinpalaquibay.rankedtracker.config.RtProperties.PlayerRef;
import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEngine;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent;
import com.kevinpalaquibay.rankedtracker.live.LiveBus;
import com.kevinpalaquibay.rankedtracker.live.LiveEvents;
import com.kevinpalaquibay.rankedtracker.metrics.TrackerMetrics;
import com.kevinpalaquibay.rankedtracker.store.PlayerRepository;
import com.kevinpalaquibay.rankedtracker.store.SnapshotRepository;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

/**
 * The poller: the only writer of derived data, so it runs as exactly one replica.
 *
 * <p>Each tick: for every tracked player, fetch, store the raw reading (idempotently), feed the
 * engine, write the resulting events, and fan them out to metrics, the live feed and commentary.
 * Polls run at a fixed rate aligned to the clock and each reading is stamped with its slot
 * ({@link PollSchedule}), which makes {@code (player, slot)} a natural idempotency key: a retried
 * or doubled poll can't duplicate, and no slot is skipped.
 */
@Service
@ConditionalOnExpression(Roles.POLLER)
public class TrackerService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TrackerService.class);
    /** Polls start this long after each slot boundary, so a poll never straddles two slots. */
    private static final java.time.Duration SLOT_OFFSET = java.time.Duration.ofSeconds(2);

    private final RtProperties props;
    private final ObjectProvider<ApexClient> client;
    private final ApexParser parser;
    private final PlayerRepository players;
    private final SnapshotRepository snapshots;
    private final Projector projector;
    private final ReplayService replay;
    private final TrackerMetrics metrics;
    private final LiveBus liveBus;
    private final CommentaryService commentary;

    private volatile TrackerEngine engine;
    private volatile boolean running;
    private ScheduledExecutorService scheduler;

    public TrackerService(RtProperties props, ObjectProvider<ApexClient> client, ApexParser parser,
                          PlayerRepository players, SnapshotRepository snapshots, Projector projector,
                          ReplayService replay, TrackerMetrics metrics, LiveBus liveBus, CommentaryService commentary) {
        this.props = props;
        this.client = client;
        this.parser = parser;
        this.players = players;
        this.snapshots = snapshots;
        this.projector = projector;
        this.replay = replay;
        this.metrics = metrics;
        this.liveBus = liveBus;
        this.commentary = commentary;
    }

    @Override
    public void start() {
        for (PlayerRef p : props.playerRefs()) {
            players.upsert(p.name(), p.platform());
        }
        engine = replay.rehydrate();
        running = true;
        ApexClient apex = client.getIfAvailable();
        if (!props.poll().enabled() || apex == null) {
            log.info("polling disabled (rt.poll.enabled=false); tracker will only process ingested readings");
            return;
        }
        long periodMs = props.poll().interval().toMillis();
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "rt-poller");
            t.setDaemon(true);
            return t;
        });
        long firstMs = PollSchedule.initialDelay(Instant.now(), props.poll().interval(), SLOT_OFFSET,
                props.poll().initialDelay()).toMillis();
        scheduler.scheduleAtFixedRate(this::pollOnceSafely, firstMs, periodMs, TimeUnit.MILLISECONDS);
        log.info("polling {} every {}", props.playerRefs().stream().map(PlayerRef::name).toList(), props.poll().interval());
    }

    @Override
    public void stop() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void pollOnceSafely() {
        try {
            pollOnce();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            // Anything escaping here would cancel the fixed-rate schedule without a word.
            log.error("poll cycle failed", e);
        }
    }

    void pollOnce() throws InterruptedException {
        ApexClient apex = client.getObject();
        Instant tick = PollSchedule.slot(Instant.now(), props.poll().interval());
        for (PlayerRef p : props.playerRefs()) {
            String body = null;
            try {
                ApexClient.Result result = apex.fetchPlayer(p.name(), p.platform());
                body = result.body();
                ingest(parser.parse(p.name(), tick, body), body, "poll");
            } catch (ApexClient.ApexException e) {
                log.warn("{} (status {})", e.getMessage(), e.status());
            } catch (ApexParser.ParseException e) {
                metrics.parseError();
                log.warn("could not parse reading: {}", e.getMessage());
                long pid = players.upsert(p.name(), p.platform());
                snapshots.insert(pid, new Snapshot(p.name(), tick, null, null, null, null, null, null, null),
                        body != null && body.trim().startsWith("{") ? body : null, "poll");
            }
        }
        commentary.flush(Instant.now());
    }

    /** Store a reading and run it through the engine. Public so tests and tools can feed readings directly. */
    public synchronized List<TrackerEvent> ingest(Snapshot s, String rawJson, String source) {
        long pid = players.upsert(s.player(), platformOf(s.player()));
        boolean isNew = snapshots.insert(pid, s, rawJson, source);
        metrics.reading(s.player(), s.rp(), s.isInMatch());
        if (!isNew) {
            return List.of();
        }
        List<TrackerEvent> events = engine.onSnapshot(s);
        projector.apply(events);
        liveBus.publish(LiveEvents.reading(s));
        for (TrackerEvent e : events) {
            metrics.onEvent(e);
            liveBus.publish(LiveEvents.of(e));
        }
        commentary.onEvents(events);
        return events;
    }

    private String platformOf(String player) {
        return props.playerRefs().stream()
                .filter(p -> p.name().equals(player))
                .map(PlayerRef::platform)
                .findFirst()
                .orElse("PS4");
    }
}
