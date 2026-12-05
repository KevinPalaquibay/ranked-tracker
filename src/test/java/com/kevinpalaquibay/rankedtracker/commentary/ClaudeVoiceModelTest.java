package com.kevinpalaquibay.rankedtracker.commentary;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;

/** Regression test for the first real run (Dec 3): "is the model available?" must never throw. */
class ClaudeVoiceModelTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChatClient.Builder> provider = mock(ObjectProvider.class);

    @Test
    void providerNoneMeansUnavailableWithoutTouchingSpringAi() {
        assertFalse(new ClaudeVoiceModel(provider, "none").available());
        verify(provider, never()).getIfAvailable();
    }

    @Test
    void aBuilderThatCannotBeCreatedMeansUnavailableNotACrash() {
        when(provider.getIfAvailable()).thenThrow(new IllegalStateException("No qualifying bean of type ChatModel"));
        assertFalse(new ClaudeVoiceModel(provider, "anthropic").available());
    }

    @Test
    void aConfiguredProviderWithABuilderIsAvailable() {
        when(provider.getIfAvailable()).thenReturn(mock(ChatClient.Builder.class));
        assertTrue(new ClaudeVoiceModel(provider, "anthropic").available());
    }
}
