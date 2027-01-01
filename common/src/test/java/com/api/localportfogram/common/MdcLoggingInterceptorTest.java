package com.api.localportfogram.common;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MdcLoggingInterceptorTest {
    @Test
    void preservesAgentTraceAndOnlyRemovesHandler() throws Exception {
        var interceptor = new MdcLoggingInterceptor();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var handler = new HandlerMethod(this, getClass().getDeclaredMethod("endpoint"));
        Map<String, String> trace = Map.of(
                "trace_id", "0123456789abcdef0123456789abcdef",
                "span_id", "0123456789abcdef", "trace_flags", "01");
        var previous = MDC.getCopyOfContextMap();
        try {
            MDC.setContextMap(trace);
            assertThat(interceptor.preHandle(request, response, handler)).isTrue();
            assertThat(MDC.getCopyOfContextMap()).containsAllEntriesOf(trace)
                    .containsEntry("handler", "MdcLoggingInterceptorTest.endpoint").hasSize(4);
            interceptor.afterCompletion(request, response, handler, null);
            assertThat(MDC.getCopyOfContextMap()).isEqualTo(trace);

            interceptor.preHandle(request, response, handler);
            interceptor.afterConcurrentHandlingStarted(request, response, handler);
            assertThat(MDC.getCopyOfContextMap()).isEqualTo(trace);
        } finally {
            MDC.setContextMap(previous);
        }
    }

    public void endpoint() {
    }
}
