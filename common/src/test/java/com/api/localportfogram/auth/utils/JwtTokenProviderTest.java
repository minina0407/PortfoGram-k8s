package com.api.localportfogram.auth.utils;

import com.api.localportfogram.exception.dto.BadRequestException;
import com.api.localportfogram.user.repository.UserRepository;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenProviderTest {

    private JwtTokenProvider provider;

    @BeforeEach
    void setUp() {
        provider = new JwtTokenProvider(Mockito.mock(UserRepository.class));
        String accessSecret = Base64.getEncoder().encodeToString(Keys.secretKeyFor(SignatureAlgorithm.HS512).getEncoded());
        String refreshSecret = Base64.getEncoder().encodeToString(Keys.secretKeyFor(SignatureAlgorithm.HS512).getEncoded());
        ReflectionTestUtils.setField(provider, "secret", accessSecret);
        ReflectionTestUtils.setField(provider, "refreshSecret", refreshSecret);
        ReflectionTestUtils.setField(provider, "accessTokenExpireTime", 30L);
        ReflectionTestUtils.setField(provider, "refreshTokenExpireTime", 10080L);
        provider.afterPropertiesSet();
    }

    @Test
    void createAndValidateAccessToken() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user@example.com", "pw", List.of(new SimpleGrantedAuthority("ROLE_USER"))
        );

        String token = provider.createAccessToken(auth, "ROLE_USER");

        assertThat(provider.validateAccessToken(token)).isTrue();
        assertThat(provider.validateRefreshToken(token)).isFalse();
        assertThat(provider.getAuthentication(token).getName()).isEqualTo("user@example.com");
    }

    @Test
    void createAndValidateRefreshToken() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user@example.com", "pw", List.of(new SimpleGrantedAuthority("ROLE_USER"))
        );

        String refreshToken = provider.createRefreshToken(auth, "ROLE_USER");

        assertThat(provider.validateRefreshToken(refreshToken)).isTrue();
        assertThat(provider.validateAccessToken(refreshToken)).isFalse();
    }

    @Test
    void rejectTamperedOrMalformedToken() {
        assertThat(provider.validateAccessToken("not.a.jwt")).isFalse();
        assertThatThrownBy(() -> provider.extractJwt("Basic abc123"))
                .isInstanceOf(BadRequestException.class);
        assertThat(provider.extractJwt("Bearer valid.token.value")).isEqualTo("valid.token.value");
    }
}
