package com.kevinpalaquibay.rankedtracker.live;

import com.kevinpalaquibay.rankedtracker.config.Roles;
import java.sql.Connection;
import java.sql.Statement;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Holds one dedicated connection that {@code LISTEN}s on the live channel and forwards each
 * notification to the browsers connected to this pod. Reconnects with backoff if Postgres
 * restarts.
 */
@Component
@ConditionalOnExpression(Roles.SERVES_LIVE)
public class PgListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PgListener.class);

    private final DataSource dataSource;
    private final SseHub hub;
    private volatile boolean running;
    private Thread thread;

    public PgListener(DataSource dataSource, SseHub hub) {
        this.dataSource = dataSource;
        this.hub = hub;
    }

    @Override
    public void start() {
        running = true;
        thread = new Thread(this::loop, "rt-pg-listen");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        long backoffMs = 1000;
        while (running) {
            try (Connection conn = dataSource.getConnection()) {
                PGConnection pg = conn.unwrap(PGConnection.class);
                try (Statement st = conn.createStatement()) {
                    st.execute("LISTEN " + LiveBus.CHANNEL);
                }
                log.info("listening for live events on {}", LiveBus.CHANNEL);
                backoffMs = 1000;
                while (running) {
                    PGNotification[] notifications = pg.getNotifications(5000);
                    if (notifications == null) {
                        continue;
                    }
                    for (PGNotification n : notifications) {
                        hub.broadcast(n.getParameter());
                    }
                }
            } catch (Exception e) {
                if (!running) {
                    return;
                }
                log.warn("live listener lost its connection ({}); retrying in {} ms", e.getMessage(), backoffMs);
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    return;
                }
                backoffMs = Math.min(backoffMs * 2, 30_000);
            }
        }
    }
}
