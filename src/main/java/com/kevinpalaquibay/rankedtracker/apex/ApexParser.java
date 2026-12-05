package com.kevinpalaquibay.rankedtracker.apex;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import java.time.Instant;
import java.util.Locale;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a bridge response into a {@link Snapshot}. Only the fields the tracker needs are bound;
 * everything else is ignored, so new fields in the API never break parsing (the full response is
 * still stored raw for later).
 *
 * <p>The API sometimes answers HTTP 200 with {@code {"Error": "..."}}; that is a parse failure,
 * not a reading.
 */
@Component
public class ApexParser {

    public static final class ParseException extends Exception {
        public ParseException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Bridge(Global global, Realtime realtime, @JsonProperty("Error") String error) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Global(String name, String uid, String platform, Rank rank) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Rank(Integer rankScore, String rankName, Integer rankDiv) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Realtime(Integer isOnline, Integer isInGame, String currentState, Long currentStateSinceTimestamp,
                    String currentStateAsText, String selectedLegend, String lobbyState) {}

    private final JsonMapper mapper;

    public ApexParser(JsonMapper mapper) {
        this.mapper = mapper;
    }

    public Snapshot parse(String player, Instant at, String body) throws ParseException {
        Bridge bridge;
        try {
            bridge = mapper.readValue(body, Bridge.class);
        } catch (RuntimeException e) {
            throw new ParseException("unreadable response for " + player, e);
        }
        if (bridge.error() != null) {
            throw new ParseException("API error for " + player + ": " + bridge.error(), null);
        }
        if (bridge.global() == null || bridge.global().rank() == null || bridge.global().rank().rankScore() == null) {
            throw new ParseException("no rank data for " + player, null);
        }
        Rank rank = bridge.global().rank();
        Realtime rt = bridge.realtime();
        Boolean online = null;
        Boolean inMatch = null;
        String state = null;
        Instant since = null;
        if (rt != null) {
            online = rt.isOnline() != null && rt.isOnline() == 1;
            state = rt.currentState();
            boolean saysMatch = state != null && state.toLowerCase(Locale.ROOT).contains("match");
            inMatch = online ? ((rt.isInGame() != null && rt.isInGame() == 1) || saysMatch) : null;
            Long ts = rt.currentStateSinceTimestamp();
            since = ts != null && ts > 0 ? Instant.ofEpochSecond(ts) : null;
        }
        return new Snapshot(player, at, rank.rankScore(), rank.rankName(), rank.rankDiv(), online, inMatch, state, since);
    }
}
