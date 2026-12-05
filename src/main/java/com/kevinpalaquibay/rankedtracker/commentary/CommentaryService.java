package com.kevinpalaquibay.rankedtracker.commentary;

import com.kevinpalaquibay.rankedtracker.commentary.CommentaryPlanner.Request;
import com.kevinpalaquibay.rankedtracker.config.Roles;
import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import com.kevinpalaquibay.rankedtracker.domain.TrackerEvent;
import com.kevinpalaquibay.rankedtracker.live.LiveBus;
import com.kevinpalaquibay.rankedtracker.live.LiveEvents;
import com.kevinpalaquibay.rankedtracker.metrics.TrackerMetrics;
import com.kevinpalaquibay.rankedtracker.store.ProjectionRepository;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

/**
 * Turns planner requests into published lines. Same guardrails as PatchDay's rollback summaries:
 * <ol>
 *   <li>The model only sees facts the app built.</li>
 *   <li>A cut-off reply (finish reason max_tokens) is never published.</li>
 *   <li>The grounding check rejects invented numbers, mass pings and overlong replies.</li>
 *   <li>Any failure falls back to a deterministic template, so a line always goes out.</li>
 *   <li>Every line is stored under a dedupe key first and only published if the insert was new,
 *       so a restart or replay never posts the same line twice.</li>
 * </ol>
 * Model calls run on their own thread so a slow API never delays polling.
 */
@Service
@ConditionalOnExpression(Roles.POLLER)
public class CommentaryService {

    private static final Logger log = LoggerFactory.getLogger(CommentaryService.class);

    private final RtProperties props;
    private final CommentaryPlanner planner;
    private final VoiceStyle style;
    private final VoiceModel model;
    private final GroundingCheck grounding;
    private final ProjectionRepository projections;
    private final LiveBus liveBus;
    private final DiscordPublisher discord;
    private final TrackerMetrics metrics;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rt-commentary");
        t.setDaemon(true);
        return t;
    });

    public CommentaryService(RtProperties props, VoiceStyle style, VoiceModel model, ProjectionRepository projections,
                             LiveBus liveBus, DiscordPublisher discord, TrackerMetrics metrics) {
        this.props = props;
        this.planner = new CommentaryPlanner(props.playerRefs().size(), props.engine().squadWindow(),
                props.engine().finalZoneRp());
        this.style = style;
        this.model = model;
        this.grounding = new GroundingCheck(props.commentary().maxChars());
        this.projections = projections;
        this.liveBus = liveBus;
        this.discord = discord;
        this.metrics = metrics;
    }

    public void onEvents(List<TrackerEvent> events) {
        for (TrackerEvent e : events) {
            planner.onEvent(e).forEach(this::submit);
        }
    }

    public void flush(Instant now) {
        planner.flush(now).forEach(this::submit);
    }

    private void submit(Request request) {
        worker.submit(() -> {
            try {
                handle(request);
            } catch (RuntimeException e) {
                log.warn("commentary for {} failed: {}", request.dedupeKey(), e.getMessage());
            }
        });
    }

    void handle(Request r) {
        if (projections.commentaryExists(r.dedupeKey())) {
            return;
        }
        String text = null;
        String source = "template";
        String modelName = null;
        String rejected = null;
        if (props.commentary().enabled() && model.available()) {
            try {
                VoiceModel.Reply reply = model.speak(style.systemPrompt(), style.userPrompt(r.kind(), r.facts()));
                if (reply.truncated()) {
                    rejected = "reply was cut off";
                } else {
                    GroundingCheck.Verdict verdict = grounding.check(reply.text(), r.facts());
                    if (verdict.ok()) {
                        text = reply.text();
                        source = "model";
                        modelName = reply.model();
                    } else {
                        rejected = verdict.reason();
                    }
                }
            } catch (RuntimeException e) {
                rejected = "model error: " + e.getClass().getSimpleName();
            }
            if (rejected != null) {
                log.info("model line rejected for {} ({}); using template", r.dedupeKey(), rejected);
            }
        }
        if (text == null) {
            text = TemplateVoice.render(r.kind(), r.facts());
        }
        boolean isNew = projections.insertCommentary(r.dedupeKey(), r.kind().name(), r.sessionKey(), r.gameKey(), source,
                modelName, props.commentary().styleVersion(), rejected, r.facts().render(), text);
        if (!isNew) {
            return;
        }
        metrics.commentary(source);
        liveBus.publish(LiveEvents.commentary(r.kind().name(), text, source, Instant.now().toString()));
        discord.post(text);
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }
}
