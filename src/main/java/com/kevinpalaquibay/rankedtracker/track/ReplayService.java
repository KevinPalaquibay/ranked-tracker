package com.kevinpalaquibay.rankedtracker.track;

import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import com.kevinpalaquibay.rankedtracker.domain.EmpiricalForecaster;
import com.kevinpalaquibay.rankedtracker.domain.EngineConfig;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEngine;
import com.kevinpalaquibay.rankedtracker.store.ProjectionRepository;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository;
import com.kevinpalaquibay.rankedtracker.store.SnapshotRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Rebuilds engine state from stored snapshots. This is the payoff of keeping raw readings:
 * <ul>
 *   <li>{@link #rehydrate()} on every poller start: replay the recent window so a crash or a
 *       redeploy resumes the open session and match instead of starting blind.</li>
 *   <li>{@link #rebuildAll()} after an import or a rule change: wipe the projections and replay
 *       everything with the current rules. Labels and commentary are kept.</li>
 * </ul>
 * Projection writes are upserts keyed by deterministic keys, so replay never duplicates rows.
 */
@Service
public class ReplayService {

    private static final Logger log = LoggerFactory.getLogger(ReplayService.class);

    private final RtProperties props;
    private final SnapshotRepository snapshots;
    private final ProjectionRepository projections;
    private final QueryRepository queries;
    private final Projector projector;

    public ReplayService(RtProperties props, SnapshotRepository snapshots, ProjectionRepository projections,
                         QueryRepository queries, Projector projector) {
        this.props = props;
        this.snapshots = snapshots;
        this.projections = projections;
        this.queries = queries;
        this.projector = projector;
    }

    public TrackerEngine newEngine() {
        EngineConfig config = props.engine().toEngineConfig();
        return new TrackerEngine(config, EmpiricalForecaster.withDefaults(config.finalZoneAt()));
    }

    public TrackerEngine rehydrate() {
        TrackerEngine engine = newEngine();
        for (QueryRepository.ModelExample ex : queries.modelExamples(props.engine().finalZoneRp())) {
            Duration inMatch = ex.inMatchSeconds() == null ? null : Duration.ofSeconds(ex.inMatchSeconds());
            engine.forecaster().observe(ex.gameKey(), inMatch, ex.madeFinalZone());
        }
        int closed = projections.closeOpenSessions();
        Instant from = Instant.now().minus(props.engine().replayWindow());
        AtomicLong count = new AtomicLong();
        snapshots.forEachSince(from, s -> {
            projector.apply(engine.onSnapshot(s));
            count.incrementAndGet();
        });
        log.info("rehydrated from {} snapshots since {} ({} open sessions re-checked, model has {} games)",
                count.get(), from, closed, engine.forecaster().observations());
        return engine;
    }

    public long rebuildAll() {
        projections.clearDerived();
        TrackerEngine engine = newEngine();
        AtomicLong count = new AtomicLong();
        snapshots.forEachSince(Instant.EPOCH, s -> {
            projector.apply(engine.onSnapshot(s));
            count.incrementAndGet();
        });
        log.info("rebuilt sessions, games and predictions from {} snapshots", count.get());
        return count.get();
    }
}
