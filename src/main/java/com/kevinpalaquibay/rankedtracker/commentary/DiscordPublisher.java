package com.kevinpalaquibay.rankedtracker.commentary;

import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import jakarta.annotation.PreDestroy;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Posts commentary to one Discord channel with a bot (JDA). Optional: without DISCORD_BOT_TOKEN
 * and DISCORD_CHANNEL_ID it does nothing. Connects lazily on the first message so a Discord
 * outage can never stop the tracker from starting.
 */
@Component
public class DiscordPublisher {

    private static final Logger log = LoggerFactory.getLogger(DiscordPublisher.class);

    private final RtProperties.Discord config;
    private JDA jda;
    private boolean failed;

    public DiscordPublisher(RtProperties props) {
        this.config = props.discord();
    }

    public boolean enabled() {
        return config != null && config.configured() && !failed;
    }

    public synchronized void post(String text) {
        if (!enabled()) {
            return;
        }
        try {
            if (jda == null) {
                jda = JDABuilder.createLight(config.token()).build().awaitReady();
            }
            TextChannel channel = jda.getTextChannelById(config.channelId());
            if (channel == null) {
                log.warn("Discord channel {} not found or the bot can't see it; Discord posting disabled", config.channelId());
                failed = true;
                return;
            }
            channel.sendMessage(text).queue(ok -> { }, err -> log.warn("Discord post failed: {}", err.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Discord unavailable ({}); posting disabled until restart", e.getMessage());
            failed = true;
        }
    }

    @PreDestroy
    synchronized void shutdown() {
        if (jda != null) {
            jda.shutdown();
        }
    }
}
