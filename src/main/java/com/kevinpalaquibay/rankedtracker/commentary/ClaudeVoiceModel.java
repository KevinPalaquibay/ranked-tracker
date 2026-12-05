package com.kevinpalaquibay.rankedtracker.commentary;

import java.util.Locale;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Claude through Spring AI's {@link ChatClient}. Only used when a chat provider is configured
 * (RT_CHAT_PROVIDER=anthropic plus ANTHROPIC_API_KEY in .env).
 *
 * <p>Asking whether the model is available never throws. With {@code spring.ai.model.chat=none}
 * Spring AI creates no chat model but still registers its {@code chatClientBuilder}, so
 * {@code getIfAvailable()} would try to build it and fail. That killed the commentary job before
 * the template fallback could run (found on the first real run, Dec 3).
 */
@Component
public class ClaudeVoiceModel implements VoiceModel {

    private final ObjectProvider<ChatClient.Builder> builder;
    private final String provider;
    private volatile ChatClient client;

    public ClaudeVoiceModel(ObjectProvider<ChatClient.Builder> builder,
                            @Value("${spring.ai.model.chat:none}") String provider) {
        this.builder = builder;
        this.provider = provider == null ? "none" : provider.trim();
    }

    @Override
    public boolean available() {
        if (provider.isEmpty() || "none".equalsIgnoreCase(provider)) {
            return false;
        }
        try {
            return builder.getIfAvailable() != null;
        } catch (RuntimeException e) {
            return false;
        }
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
