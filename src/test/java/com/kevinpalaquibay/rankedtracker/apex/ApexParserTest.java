package com.kevinpalaquibay.rankedtracker.apex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ApexParserTest {

    private final ApexParser parser = new ApexParser(JsonMapper.builder().build());
    private final Instant at = Instant.parse("2026-12-05T01:00:00Z");

    private static String fixture() throws IOException {
        try (InputStream in = ApexParserTest.class.getResourceAsStream("/fixtures/bridge_stabbedzombie.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void parsesTheRealSavedResponse() throws Exception {
        Snapshot s = parser.parse("StabbedZombie", at, fixture());
        assertEquals(8404, s.rp());
        assertEquals("Gold", s.rankName());
        assertEquals(1, s.rankDiv());
        assertFalse(s.hasRealtime(), "offline players: match state counts as unknown");
        assertFalse(s.isInMatch());
        assertFalse(s.online());
        assertEquals("offline", s.state());
        assertNull(s.stateSince(), "-1 means unknown");
    }

    @Test
    void readsInMatchFromEitherField() throws Exception {
        String body = """
                {"global":{"name":"x","rank":{"rankScore":9000,"rankName":"Platinum","rankDiv":4}},
                 "realtime":{"isOnline":1,"isInGame":0,"currentState":"inMatch","currentStateSinceTimestamp":1796000000}}""";
        Snapshot s = parser.parse("x", at, body);
        assertTrue(s.isInMatch());
        assertEquals(Instant.ofEpochSecond(1796000000L), s.stateSince());
    }

    @Test
    void inMatchWhileOfflineIsUnknownNotInMatch() throws Exception {
        String ps4 = """
                {"global":{"name":"x","rank":{"rankScore":8364,"rankName":"Gold","rankDiv":1}},
                 "realtime":{"isOnline":0,"isInGame":1,"currentState":"inMatch","currentStateSinceTimestamp":1796351500}}""";
        Snapshot s = parser.parse("x", at, ps4);
        assertFalse(s.hasRealtime(), "every PS4 reading on Dec 3 said inMatch + offline, even in the lobby");
        assertNull(s.inMatch());
        assertEquals(8364, s.rp());
    }

    @Test
    void missingRealtimeMeansUnknownNotFalse() throws Exception {
        Snapshot s = parser.parse("x", at, "{\"global\":{\"rank\":{\"rankScore\":100}}}");
        assertFalse(s.hasRealtime());
    }

    @Test
    void errorBodiesWithStatus200AreRejected() {
        assertThrows(ApexParser.ParseException.class, () -> parser.parse("x", at, "{\"Error\":\"Player not found\"}"));
        assertThrows(ApexParser.ParseException.class, () -> parser.parse("x", at, "<html>oops</html>"));
    }
}
