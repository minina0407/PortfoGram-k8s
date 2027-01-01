package com.api.localportfogram;

import io.prometheus.metrics.tracer.agent.OpenTelemetryAgentSpanContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PrometheusConfiguration {
    @Bean
    public OpenTelemetryAgentSpanContext openTelemetryAgentSpanContext() {
        return new OpenTelemetryAgentSpanContext();
    }
}
