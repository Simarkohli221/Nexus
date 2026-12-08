package com.nexus.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.common.exception.ApiException;
import com.nexus.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class LoginRateLimiterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"));
    private final LoginRateLimiter limiter = new LoginRateLimiter(
            new AuthProperties("x".repeat(32), Duration.ofDays(1),
                    new AuthProperties.LoginRateLimit(3, 5, Duration.ofMinutes(15))),
            clock);

    @Test
    void blocksAccountAfterMaxFailuresWithinWindow() {
        for (int i = 0; i < 3; i++) {
            limiter.checkAllowed("10.0.0.1", "a@x.edu");
            limiter.recordFailure("10.0.0.1", "a@x.edu");
        }
        assertBlocked("10.0.0.1", "a@x.edu");
        assertThatCode(() -> limiter.checkAllowed("10.0.0.2", "a@x.edu")).as("other client").doesNotThrowAnyException();
    }

    @Test
    void failuresExpireAfterWindow() {
        for (int i = 0; i < 3; i++) {
            limiter.recordFailure("10.0.0.1", "a@x.edu");
        }
        assertBlocked("10.0.0.1", "a@x.edu");
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThatCode(() -> limiter.checkAllowed("10.0.0.1", "a@x.edu")).doesNotThrowAnyException();
    }

    @Test
    void successClearsAccountFailures() {
        limiter.recordFailure("10.0.0.1", "a@x.edu");
        limiter.recordFailure("10.0.0.1", "a@x.edu");
        limiter.recordSuccess("10.0.0.1", "a@x.edu");
        limiter.recordFailure("10.0.0.1", "a@x.edu");
        assertThatCode(() -> limiter.checkAllowed("10.0.0.1", "a@x.edu")).doesNotThrowAnyException();
    }

    @Test
    void blocksClientTryingManyAccounts() {
        for (int i = 0; i < 5; i++) {
            limiter.recordFailure("10.0.0.9", "user" + i + "@x.edu");
        }
        assertBlocked("10.0.0.9", "fresh@x.edu");
    }

    private void assertBlocked(String ip, String email) {
        assertThatThrownBy(() -> limiter.checkAllowed(ip, email))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> org.assertj.core.api.Assertions.assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }
}
