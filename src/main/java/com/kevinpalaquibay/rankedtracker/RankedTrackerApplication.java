package com.kevinpalaquibay.rankedtracker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Ranked-Tracker: tracks a squad's Apex Legends ranked points live, detects sessions and games,
 * guesses how far each match is going, comments in the owner's voice, and exposes it all to
 * Grafana, a live web page, Discord and AI assistants (MCP).
 *
 * <p>One codebase, three roles (property {@code rt.role}):
 * <ul>
 *   <li>{@code all} (local default): everything in one process.</li>
 *   <li>{@code poller}: the single writer. Polls the API, runs the engine, writes commentary.</li>
 *   <li>{@code api}: stateless reads. REST, live page, MCP. Safe to run many copies.</li>
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class RankedTrackerApplication {

    public static void main(String[] args) {
        SpringApplication.run(RankedTrackerApplication.class, args);
    }
}
