package com.kevinpalaquibay.rankedtracker.commentary;

import java.util.Locale;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Claude through Spring AI's {@link ChatClient}. Spring AI only creates the client when a chat
 * model is configured (RT_CHAT_PROVIDER=anthropic plus ANTHROPIC_API_KEY in .env); without one,
 * {@link #available()} is false and every line comes from the template fallback.
 */
@Component
public class ClaudeVoiceModel implements VoiceModel {

    private final ObjectProvider<ChatClient.Builder> builder;
    private volatile ChatClient client;

    public ClaudeVoiceModel(ObjectProvider<ChatClient.Builder> builder) {
        this.builder = builder;
    }

    @Override
    public boolean available() {
        return builder.getIfAvailable() != null;
    }

    @Override
    public Reply speak(String system, String user) {
        ChatResponse response = client().prompt().system(system).user(user).call().chatResponse();
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return new Reply(null, null, false);
        }
        Generation generation = response.getResult();
        String finish = generation.getMetadata() == null ? null : generation.getMetadata().getFinishReason();
        boolean truncated = finish != null && finish.toLowerCase(Locale.ROOT).contains("max");
        String model = response.getMetadata() == null ? null : response.getMetadata().getModel();
        String text = generation.getOutput().getText();
        return new Reply(text == null ? null : text.trim(), model, truncated);
    }

    private ChatClient client() {
        ChatClient c = client;
        if (c == null) {
            synchronized (this) {
                if (client == null) {
                    client = builder.getObject().build();
                }
                c = client;
            }
        }
        return c;
    }
}
