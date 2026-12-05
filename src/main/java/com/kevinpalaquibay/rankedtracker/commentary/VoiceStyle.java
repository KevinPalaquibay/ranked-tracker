package com.kevinpalaquibay.rankedtracker.commentary;

import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Builds the prompt that makes the model sound like you. Two files, both plain text you edit:
 * <ul>
 *   <li>{@code style-guide.md}: how you talk (slang, length, what you never say).</li>
 *   <li>{@code lines.txt}: real lines you'd say about a session, one per line. These examples do
 *       most of the work; aim for 30 to 50. The same file becomes the training set if you later
 *       fine-tune an open model (the AI/ML variant).</li>
 * </ul>
 * Set {@code rt.commentary.voice-dir} to a folder outside the repo to keep your lines private;
 * otherwise the copies in {@code src/main/resources/voice} are used.
 */
@Component
public class VoiceStyle {

    private final RtProperties props;

    public VoiceStyle(RtProperties props) {
        this.props = props;
    }

    public String systemPrompt() {
        List<String> lines = read("lines.txt").lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .limit(60)
                .toList();
        StringBuilder sb = new StringBuilder();
        sb.append("You write short live commentary about an Apex Legends ranked session for a squad of friends, ")
                .append("in the voice described below. Your lines appear on a live page and in a Discord channel.\n\n")
                .append("## Style guide\n").append(read("style-guide.md").trim()).append("\n\n");
        if (!lines.isEmpty()) {
            sb.append("## Real lines in this voice (match the tone, never copy the facts)\n");
            lines.forEach(l -> sb.append("- ").append(l).append('\n'));
            sb.append('\n');
        }
        sb.append("""
                ## Rules
                - Use only the facts you are given. Never invent kills, placements, damage, numbers or events.
                - Every number you write must appear in the facts.
                - When the facts include hedge_word, use that word for the guess and never sound more certain than it.
                - One or two sentences, at most %d characters. No hashtags and no @mentions.
                - Reply with the line only, no quotes, no preamble.
                """.formatted(props.commentary().maxChars()));
        return sb.toString();
    }

    public String userPrompt(CommentaryPlanner.Kind kind, Facts facts) {
        return "Event type: " + kind + "\nFacts:\n" + facts.render();
    }

    private String read(String name) {
        String dir = props.commentary().voiceDir();
        try {
            if (dir != null && !dir.isBlank() && Files.exists(Path.of(dir, name))) {
                return Files.readString(Path.of(dir, name), StandardCharsets.UTF_8);
            }
            ClassPathResource resource = new ClassPathResource("voice/" + name);
            if (!resource.exists()) {
                return "";
            }
            try (InputStream in = resource.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            return "";
        }
    }
}
