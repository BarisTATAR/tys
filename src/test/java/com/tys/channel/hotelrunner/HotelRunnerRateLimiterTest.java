package com.tys.channel.hotelrunner;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HotelRunnerRateLimiterTest {

    /** Elle ilerletilen saat. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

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

    @Test
    void perMinuteLimitIsPerPropertyAndSlides() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-28T09:00:00Z"));
        HotelRunnerRateLimiter limiter = new HotelRunnerRateLimiter(5, 250, 75, clock);

        for (int i = 0; i < 5; i++) {
            limiter.acquire("A");
        }
        assertThatThrownBy(() -> limiter.acquire("A")).isInstanceOf(HotelRunnerException.RateLimited.class);
        limiter.acquire("B");

        clock.advance(Duration.ofSeconds(61));
        limiter.acquire("A");
        assertThat(limiter.usedToday("A")).isEqualTo(6);
    }

    @Test
    void dailyLimitResetsOnIstanbulDay() {
        // 20:59 UTC = 23:59 İstanbul
        MutableClock clock = new MutableClock(Instant.parse("2026-11-28T20:59:00Z"));
        HotelRunnerRateLimiter limiter = new HotelRunnerRateLimiter(100, 3, 100, clock);
        limiter.acquire("A");
        limiter.acquire("A");
        limiter.acquire("A");
        assertThatThrownBy(() -> limiter.acquire("A"))
                .isInstanceOf(HotelRunnerException.RateLimited.class)
                .hasMessageContaining("günlük");

        clock.advance(Duration.ofMinutes(2));
        limiter.acquire("A");
        assertThat(limiter.usedToday("A")).isEqualTo(1);
    }

    @Test
    void appWideLimitAppliesAcrossProperties() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-28T09:00:00Z"));
        HotelRunnerRateLimiter limiter = new HotelRunnerRateLimiter(5, 250, 3, clock);
        limiter.acquire("A");
        limiter.acquire("B");
        limiter.acquire("C");

        assertThatThrownBy(() -> limiter.acquire("D")).isInstanceOf(HotelRunnerException.RateLimited.class);
    }
}
