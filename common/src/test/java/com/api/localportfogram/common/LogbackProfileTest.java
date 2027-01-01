package com.api.localportfogram.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class LogbackProfileTest {
    private static final String TRACE = "0123456789abcdef0123456789abcdef";

    @Test
    void productionEmitsOneJsonLineWithAgentAndHandlerFields(CapturedOutput output) throws IOException {
        log("prod");
        var lines = output.getOut().lines().filter(line -> line.contains("sample-event")).toList();
        assertThat(lines).hasSize(1);
        var event = new ObjectMapper().readTree(lines.get(0));
        assertThat(event.get("trace_id").asText()).isEqualTo(TRACE);
        assertThat(event.get("span_id").asText()).isEqualTo("0123456789abcdef");
        assertThat(event.get("trace_flags").asText()).isEqualTo("01");
        assertThat(event.get("handler").asText()).isEqualTo("Api.get");
        assertThat(event.get("message").asText()).isEqualTo("sample-event\nsecond line");
        assertThat(event.get("level").asText()).isEqualTo("INFO");
        assertThat(event.get("logger").asText()).isEqualTo(getClass().getName());
        assertThat(event.get("thread").asText()).isNotEmpty();
        assertThat(event.get("timestamp").asText()).isNotEmpty();
    }

    @Test
    void localUsesPlainText(CapturedOutput output) {
        log("local");
        assertThat(output.getOut()).contains(" - sample-event").doesNotContain("\"message\":\"sample-event");
    }

    private void log(String profile) {
        try (var context = new SpringApplicationBuilder(LoggingOnly.class)
                .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false).run("--spring.profiles.active=" + profile);
             var trace = MDC.putCloseable("trace_id", TRACE);
             var span = MDC.putCloseable("span_id", "0123456789abcdef");
             var flags = MDC.putCloseable("trace_flags", "01");
             var handler = MDC.putCloseable("handler", "Api.get")) {
            LoggerFactory.getLogger(getClass()).info("sample-event\nsecond line");
        }
    }

    static class LoggingOnly {
    }
}
