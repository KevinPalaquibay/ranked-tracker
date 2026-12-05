package com.kevinpalaquibay.rankedtracker.commentary;

/**
 * One interface, many models. Path A is Claude through Spring AI ({@link ClaudeVoiceModel});
 * the AI/ML variant adds a fine-tuned local model behind the same interface, switched by config.
 */
public interface VoiceModel {

    record Reply(String text, String model, boolean truncated) {}

    boolean available();

    Reply speak(String system, String user);
}
