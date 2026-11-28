package com.tys.channel.hotelrunner;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * HotelRunner istek sınırları (https://developers.hotelrunner.com): tesis başına dakikada 5 ve günde 250 istek,
 * uygulama genelinde dakikada 75 istek. Sınır dolunca istek gönderilmez; iş sonraki eşitlemeye kalır.
 * Günlük sayaç İstanbul gününe göredir. Sayaçlar bellektedir (tek sunucu).
 */
@Component
public class HotelRunnerRateLimiter {

    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Europe/Istanbul");

    private final int perMinute;
    private final int perDay;
    private final int appPerMinute;
    private final Clock clock;

    private final Map<String, Deque<Instant>> minuteWindows = new HashMap<>();
    private final Map<String, DailyCount> dailyCounts = new HashMap<>();
    private final Deque<Instant> appWindow = new ArrayDeque<>();

    @Autowired
    public HotelRunnerRateLimiter(
            @Value("${hotelrunner.rate.per-minute:5}") int perMinute,
            @Value("${hotelrunner.rate.per-day:240}") int perDay,
            @Value("${hotelrunner.rate.app-per-minute:75}") int appPerMinute) {
        this(perMinute, perDay, appPerMinute, Clock.systemUTC());
    }

    HotelRunnerRateLimiter(int perMinute, int perDay, int appPerMinute, Clock clock) {
        this.perMinute = perMinute;
        this.perDay = perDay;
        this.appPerMinute = appPerMinute;
        this.clock = clock;
    }

    /** İstek hakkı ayırır; sınır doluysa {@link HotelRunnerException.RateLimited} fırlatır. */
    public synchronized void acquire(String hrId) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, BUSINESS_ZONE);
        Deque<Instant> window = minuteWindows.computeIfAbsent(hrId, key -> new ArrayDeque<>());
        prune(window, now);
        prune(appWindow, now);
        DailyCount daily = dailyCounts.get(hrId);
        if (daily == null || !daily.day.equals(today)) {
            daily = new DailyCount(today);
            dailyCounts.put(hrId, daily);
        }
        if (daily.count >= perDay) {
            throw new HotelRunnerException.RateLimited(
                    "HotelRunner günlük istek sınırı doldu (" + perDay + "). Eşitleme yarın devam eder.");
        }
        if (window.size() >= perMinute || appWindow.size() >= appPerMinute) {
            throw new HotelRunnerException.RateLimited(
                    "HotelRunner dakikalık istek sınırı doldu. Kalan işlemler bir dakika içinde yapılır.");
        }
        window.addLast(now);
        appWindow.addLast(now);
        daily.count++;
    }

    /** Bugün bu tesis için kullanılan istek sayısı. */
    public synchronized int usedToday(String hrId) {
        DailyCount daily = dailyCounts.get(hrId);
        LocalDate today = LocalDate.ofInstant(clock.instant(), BUSINESS_ZONE);
        return daily == null || !daily.day.equals(today) ? 0 : daily.count;
    }

    public int dailyLimit() {
        return perDay;
    }

    private static void prune(Deque<Instant> window, Instant now) {
        while (!window.isEmpty() && !window.peekFirst().isAfter(now.minus(MINUTE))) {
            window.pollFirst();
        }
    }

    private static final class DailyCount {
        private final LocalDate day;
        private int count;

        private DailyCount(LocalDate day) {
            this.day = day;
        }
    }
}
