package com.kevinpalaquibay.rankedtracker.config;

import com.kevinpalaquibay.rankedtracker.domain.EngineConfig;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything under {@code rt.*} in application.yml. Defaults live in the YAML file; Kubernetes and
 * your .env override them with environment variables (RT_PLAYERS, APEX_API_KEY, ...).
 */
@ConfigurationProperties(prefix = "rt")
public record RtProperties(
        String role,
        String mode,
        List<String> players,
        String importDir,
        String badRelease,
        String adminToken,
        Apex apex,
        Poll poll,
        Engine engine,
        Commentary commentary,
        Discord discord) {

    /** A tracked player, from "GamerTag:PLATFORM". */
    public record PlayerRef(String name, String platform) {}

    public record Apex(String baseUrl, String apiKey, double requestsPerSecond, int maxRetries, Duration backoff) {}

    public record Poll(boolean enabled, Duration interval, Duration initialDelay) {}

    public record Engine(
            Duration idleClose,
            Duration maxSession,
            Duration unrankedGrace,
            Duration finalZoneAt,
            List<Duration> checkpoints,
            Duration lobbyGap,
            int bigSwingRp,
            int finalZoneRp,
            int maxPlausibleDelta,
            Duration squadWindow,
            Duration replayWindow) {

        public EngineConfig toEngineConfig() {
            return new EngineConfig(idleClose, maxSession, unrankedGrace, finalZoneAt, checkpoints, lobbyGap,
                    bigSwingRp, finalZoneRp, maxPlausibleDelta);
        }
    }

    public record Commentary(boolean enabled, int maxChars, String styleVersion, String voiceDir) {}

    public record Discord(String token, String channelId) {

        public boolean configured() {
            return token != null && !token.isBlank() && channelId != null && !channelId.isBlank();
        }
    }

    public List<PlayerRef> playerRefs() {
        return players.stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> {
                    int i = s.lastIndexOf(':');
                    if (i <= 0 || i == s.length() - 1) {
                        throw new IllegalArgumentException("RT_PLAYERS entries must look like GamerTag:PS4, got " + s);
                    }
                    return new PlayerRef(s.substring(0, i), s.substring(i + 1).toUpperCase(Locale.ROOT));
                })
                .toList();
    }

    public boolean isBadRelease(String name) {
        return name.equals(badRelease);
    }
}
