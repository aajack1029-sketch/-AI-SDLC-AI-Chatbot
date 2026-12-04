package com.example.demo.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLimiterTests {

    @Test
    void blocksTheRequestAfterTheLimitAndReleasesItWhenTheWindowPasses() {
        Tick clock = new Tick();
        RequestLimiter limiter = new RequestLimiter(3, 2000, 5000, clock);

        assertThat(limiter.tryAcquire("u1")).isTrue();
        assertThat(limiter.tryAcquire("u1")).isTrue();
        assertThat(limiter.tryAcquire("u1")).isTrue();
        assertThat(limiter.tryAcquire("u1")).isFalse();
        assertThat(limiter.tryAcquire("u2")).isTrue();

        clock.advance(Duration.ofSeconds(61));
        assertThat(limiter.tryAcquire("u1")).isTrue();
    }

    @Test
    void zeroDisablesTheRateLimit() {
        RequestLimiter limiter = new RequestLimiter(0, 2000, 5000, new Tick());
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.tryAcquire("u1")).isTrue();
        }
    }

    @Test
    void checksMessageAndReportLength() {
        RequestLimiter limiter = new RequestLimiter(20, 10, 20, new Tick());

        assertThat(limiter.messageTooLong("1234567890")).isFalse();
        assertThat(limiter.messageTooLong("12345678901")).isTrue();
        assertThat(limiter.messageTooLong(null)).isFalse();
        assertThat(limiter.reportTooLong("x".repeat(21))).isTrue();
        assertThat(limiter.reportTooLong("x".repeat(20))).isFalse();
    }

    private static final class Tick extends Clock {
        private Instant now = Instant.parse("2026-12-05T02:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
