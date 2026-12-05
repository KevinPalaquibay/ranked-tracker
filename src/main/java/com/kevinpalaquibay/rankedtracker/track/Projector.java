package com.kevinpalaquibay.rankedtracker.track;

import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.Forecast;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.GameResolved;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.MatchStarted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RankChanged;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.RpAdjusted;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent.SessionChanged;
import com.kevinpalaquibay.rankedtracker.store.PlayerRepository;
import com.kevinpalaquibay.rankedtracker.store.ProjectionRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Applies engine events to Postgres. Database writes only; live side effects live in TrackerService. */
@Component
public class Projector {

    private static final Logger log = LoggerFactory.getLogger(Projector.class);

    private final PlayerRepository players;
    private final ProjectionRepository projections;
    private final int finalZoneRp;

    public Projector(PlayerRepository players, ProjectionRepository projections, RtProperties props) {
        this.players = players;
        this.projections = projections;
        this.finalZoneRp = props.engine().finalZoneRp();
    }

    public void apply(List<TrackerEvent> events) {
        events.forEach(this::apply);
    }

    public void apply(TrackerEvent event) {
        Long pid = players.idOf(event.player());
        if (pid == null) {
            log.warn("event for unknown player {} ignored", event.player());
            return;
        }
        switch (event) {
            case SessionChanged s -> projections.upsertSession(pid, s);
            case MatchStarted m -> projections.upsertMatchStarted(pid, m);
            case GameResolved g -> projections.upsertGameResolved(pid, g, finalZoneRp);
            case Forecast f -> projections.insertPrediction(pid, f);
            case RankChanged r -> log.info("{}: {} -> {}", r.player(), r.from(), r.to());
            case RpAdjusted a -> log.info("{}: RP jumped {} -> {} (not counted as a game)", a.player(), a.from(), a.to());
        }
    }
}
