package com.kevinpalaquibay.rankedtracker.live;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes live events with Postgres {@code NOTIFY}. The poller and the API pods never talk to
 * each other directly: the poller notifies, every API pod that is {@code LISTEN}ing pushes the
 * event to its browsers. No broker to run, and Postgres is already there.
 *
 * <p>Trade-off: NOTIFY is fire-and-forget (a pod that is restarting misses events; the page
 * reloads state from REST on reconnect). The Kafka variant replaces this class with a topic.
 */
@Component
public class LiveBus {

    public static final String CHANNEL = "rt_live";
    private static final Logger log = LoggerFactory.getLogger(LiveBus.class);

    private final JdbcClient jdbc;
    private final JsonMapper mapper;

    public LiveBus(JdbcClient jdbc, JsonMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void publish(Map<String, Object> event) {
        try {
            String json = mapper.writeValueAsString(event);
            jdbc.sql("SELECT pg_notify(:channel, :payload)")
                    .param("channel", CHANNEL)
                    .param("payload", json)
                    .query()
                    .listOfRows();
        } catch (RuntimeException e) {
            log.warn("live event not published: {}", e.getMessage());
        }
    }
}
