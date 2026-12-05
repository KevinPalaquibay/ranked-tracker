package com.kevinpalaquibay.rankedtracker.commentary;

import com.kevinpalaquibay.rankedtracker.commentary.CommentaryPlanner.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Deterministic fallback. Used when no model is configured, when the model call fails, when the
 * reply was cut off, or when the grounding check rejects it. Never wrong, just less fun.
 */
public final class TemplateVoice {

    private TemplateVoice() {}

    public static String render(Kind kind, Facts facts) {
        return switch (kind) {
            case FINAL_ZONE_GUESS -> facts.get("match_minutes") + " minutes in and still going: "
                    + facts.get("hedge_word") + " in the final zone (" + facts.get("confidence_percent") + "%).";
            case SQUAD_GAME -> squadGame(facts);
            case RANK_CHANGE -> facts.get("player") + ": " + facts.get("from") + " → " + facts.get("to")
                    + ("rank up".equals(facts.get("event")) ? ". Let's go." : ". It happens.");
            case SESSION_SUMMARY -> "Session over (" + facts.get("session_length") + "). "
                    + String.join(", ", perPlayer(facts, "_rp_change"))
                    + (facts.get("squad_rp_change") != null ? ". Squad " + facts.get("squad_rp_change") + " RP." : ".");
        };
    }

    private static String squadGame(Facts facts) {
        StringBuilder sb = new StringBuilder("Game done: ").append(String.join(", ", perPlayer(facts, "_rp_change")));
        if (facts.get("squad_rp_change") != null) {
            sb.append(" (squad ").append(facts.get("squad_rp_change")).append(")");
        }
        sb.append('.');
        if (facts.get("guess_was") != null) {
            sb.append(" Final-zone guess was ").append(facts.get("guess_was")).append('.');
        }
        return sb.toString();
    }

    private static List<String> perPlayer(Facts facts, String suffix) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, String> e : facts.asMap().entrySet()) {
            if (e.getKey().endsWith(suffix) && !e.getKey().startsWith("squad_")) {
                parts.add(e.getKey().substring(0, e.getKey().length() - suffix.length()) + " " + e.getValue());
            }
        }
        return parts;
    }
}
