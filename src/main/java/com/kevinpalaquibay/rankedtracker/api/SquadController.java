package com.kevinpalaquibay.rankedtracker.api;

import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import com.kevinpalaquibay.rankedtracker.live.SseHub;
import com.kevinpalaquibay.rankedtracker.store.PlayerRepository;
import com.kevinpalaquibay.rankedtracker.store.ProjectionRepository;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.GameView;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.PlayerComparison;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.PredictionView;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.SessionView;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
public class SquadController {

    /** A label from an end-of-match photo: placement 1..20, kills, optional note. */
    public record LabelRequest(String player, String gameKey, Integer placement, Integer kills, String note) {}

    private final SquadQueries queries;
    private final SseHub hub;
    private final PlayerRepository players;
    private final ProjectionRepository projections;
    private final RtProperties props;

    public SquadController(SquadQueries queries, SseHub hub, PlayerRepository players, ProjectionRepository projections,
                           RtProperties props) {
        this.queries = queries;
        this.hub = hub;
        this.players = players;
        this.projections = projections;
        this.props = props;
    }

    @GetMapping("/status")
    public SquadQueries.Status status() throws InterruptedException {
        if (props.isBadRelease("500-on-status")) {
            throw new IllegalStateException("staged bad release: 500-on-status");
        }
        if (props.isBadRelease("slow-status")) {
            Thread.sleep(800);
        }
        return queries.status();
    }

    @GetMapping("/recap")
    public List<SessionView> recap() {
        return queries.recap();
    }

    @GetMapping("/sessions")
    public List<SessionView> sessions(@RequestParam(defaultValue = "20") int limit) {
        return queries.sessions(limit);
    }

    @GetMapping("/games")
    public List<GameView> games(@RequestParam(defaultValue = "50") int limit) {
        return queries.games(limit);
    }

    @GetMapping("/guesses")
    public List<PredictionView> guesses(@RequestParam(defaultValue = "50") int limit) {
        return queries.guesses(limit);
    }

    @GetMapping("/accuracy")
    public SquadQueries.Accuracy accuracy() {
        return queries.accuracy();
    }

    @GetMapping("/compare")
    public List<PlayerComparison> compare(@RequestParam(defaultValue = "24") int hours) {
        return queries.compare(hours);
    }

    @GetMapping(path = "/live/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return hub.register();
    }

    /**
     * Attach ground truth from a photo to a game; guesses for that game are re-scored at once.
     * Requires the X-RT-Admin-Token header when RT_ADMIN_TOKEN is set.
     */
    @PostMapping("/games/label")
    public ResponseEntity<Map<String, Object>> label(@RequestBody LabelRequest body,
                                                     @RequestHeader(name = "X-RT-Admin-Token", required = false) String token) {
        String expected = props.adminToken();
        if (expected != null && !expected.isBlank() && !expected.equals(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "missing or wrong X-RT-Admin-Token");
        }
        if (body.player() == null || body.gameKey() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "player and gameKey are required");
        }
        if (body.placement() != null && (body.placement() < 1 || body.placement() > 20)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "placement must be 1..20");
        }
        Long pid = players.idOf(body.player());
        if (pid == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown player " + body.player());
        }
        projections.label(pid, body.gameKey(), body.placement(), body.kills(), body.note(), props.engine().finalZoneRp());
        return ResponseEntity.ok(Map.of("labeled", body.gameKey(), "accuracy", queries.accuracy()));
    }
}
