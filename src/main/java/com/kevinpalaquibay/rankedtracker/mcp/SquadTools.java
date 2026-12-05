package com.kevinpalaquibay.rankedtracker.mcp;

import com.kevinpalaquibay.rankedtracker.api.SquadQueries;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.GameView;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.PlayerComparison;
import com.kevinpalaquibay.rankedtracker.store.QueryRepository.SessionView;
import java.util.List;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * The squad MCP server's tools. Read-only on purpose, the same guardrail as PatchDay's MCP server:
 * an assistant can look at everything and change nothing. Labelling games stays a human action
 * through the REST API.
 */
@Component
public class SquadTools {

    private final SquadQueries queries;

    public SquadTools(SquadQueries queries) {
        this.queries = queries;
    }

    @Tool(name = "get_live_status", description = "Live state of every tracked player: current RP and rank, whether they are in a match and for how long, "
            + "the open session's RP change, the latest final-zone guess, guess accuracy so far and the latest commentary lines.")
    public SquadQueries.Status liveStatus() {
        return queries.status();
    }

    @Tool(name = "compare_squad", description = "Compare the squad over the last N hours: RP change, ranked games, gains and losses, average and best/worst game, hours played and RP per hour for each player.")
    public List<PlayerComparison> compareSquad(@ToolParam(description = "How many hours back to look, e.g. 6 for tonight or 168 for a week") int hours) {
        return queries.compare(hours);
    }

    @Tool(name = "session_recap", description = "Each player's most recent session: start and end, RP at start and now, peak and low, ranked and unranked games.")
    public List<SessionView> sessionRecap() {
        return queries.recap();
    }

    @Tool(name = "recent_games", description = "The most recent resolved games, newest first, with RP before and after, time in match, how the game was detected and any placement/kills label.")
    public List<GameView> recentGames(@ToolParam(description = "How many games to return (1-100)") int limit) {
        return queries.games(Math.min(limit, 100));
    }

    @Tool(name = "guess_accuracy", description = "How good the tracker's final-zone guesses have been: accuracy, Brier score and the Brier score of always guessing the base rate.")
    public SquadQueries.Accuracy guessAccuracy() {
        return queries.accuracy();
    }

    @Tool(name = "explain_bad_night", description = "Facts about one player's recent games (losses, early exits, worst game, average match length) "
            + "so you can explain a rough stretch. Only state what these facts support.")
    public SquadQueries.BadNight explainBadNight(
            @ToolParam(description = "Gamer tag exactly as tracked") String player,
            @ToolParam(description = "How many hours back to look (1-72)") int hours) {
        return queries.badNight(player, hours);
    }
}
