package com.api.localportfogram;

import com.api.localportfogram.auth.handler.JwtAccessDeniedHandler;
import com.api.localportfogram.auth.handler.JwtAuthenticationEntryPoint;
import com.api.localportfogram.auth.utils.JwtTokenProvider;
import com.api.localportfogram.auth.utils.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityConfigRuleTest {

    @Test
    void corsDropsWildcardAndAllowsOnlyExplicitOrigins() {
        SecurityConfig config = new SecurityConfig(
                Mockito.mock(JwtTokenProvider.class),
                Mockito.mock(JwtAuthenticationEntryPoint.class),
                Mockito.mock(JwtAccessDeniedHandler.class)
        );
        ReflectionTestUtils.setField(
                config,
                "allowedOrigins",
                List.of("*", "https://portfogram.com", " https://dev.portfogram.com ")
        );

        CorsConfigurationSource source = config.corsConfigurationSource();
        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/v1/portfolios"));

        assertThat(cors).isNotNull();
        assertThat(cors.getAllowCredentials()).isTrue();
        assertThat(cors.getAllowedOrigins()).containsExactly("https://portfogram.com", "https://dev.portfogram.com");
        assertThat(cors.getAllowedOriginPatterns()).isNullOrEmpty();
        assertThat(cors.getAllowedHeaders()).doesNotContain("*");
    }
}
