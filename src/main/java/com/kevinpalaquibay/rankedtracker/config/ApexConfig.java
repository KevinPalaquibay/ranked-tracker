package com.kevinpalaquibay.rankedtracker.config;

import com.kevinpalaquibay.rankedtracker.apex.ApexClient;
import com.kevinpalaquibay.rankedtracker.apex.TokenBucket;
import com.kevinpalaquibay.rankedtracker.metrics.TrackerMetrics;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ApexConfig {

    @Bean
    @ConditionalOnExpression(Roles.POLLER + " and '${rt.poll.enabled:true}' == 'true'")
    ApexClient apexClient(RtProperties props, TrackerMetrics metrics) {
        RtProperties.Apex apex = props.apex();
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return new ApexClient(http, URI.create(apex.baseUrl()), apex.apiKey(),
                TokenBucket.perSecond(apex.requestsPerSecond()), apex.maxRetries(), apex.backoff(),
                metrics::apexResponse, d -> Thread.sleep(d));
    }
}
