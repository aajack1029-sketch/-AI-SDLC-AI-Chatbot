package com.example.demo.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每位使用者的請求頻率與內容長度上限 (Step 5g)，避免任何登入者大量呼叫 Gemini 燒額度。
 * 只在單一後端實例內計算 (滑動視窗、存在記憶體)；正式上線若有多個副本，需改成共用的計數器。
 * 設定：app.limits.requests-per-minute (預設 20，0 代表不限制)、app.limits.max-message-length (預設 2000)、
 * app.limits.max-report-length (預設 5000)。
 */
@Component
public class RequestLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int CLEANUP_THRESHOLD = 1000;

    private final int requestsPerMinute;
    private final int maxMessageLength;
    private final int maxReportLength;
    private final Clock clock;
    private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    @Autowired
    public RequestLimiter(
            @Value("${app.limits.requests-per-minute:20}") int requestsPerMinute,
            @Value("${app.limits.max-message-length:2000}") int maxMessageLength,
            @Value("${app.limits.max-report-length:5000}") int maxReportLength) {
        this(requestsPerMinute, maxMessageLength, maxReportLength, Clock.systemUTC());
    }

    RequestLimiter(int requestsPerMinute, int maxMessageLength, int maxReportLength, Clock clock) {
        this.requestsPerMinute = Math.max(0, requestsPerMinute);
        this.maxMessageLength = Math.max(1, maxMessageLength);
        this.maxReportLength = Math.max(1, maxReportLength);
        this.clock = clock;
    }

    public int maxMessageLength() {
        return maxMessageLength;
    }

    public int maxReportLength() {
        return maxReportLength;
    }

    public boolean messageTooLong(String message) {
        return message != null && message.length() > maxMessageLength;
    }

    public boolean reportTooLong(String rawText) {
        return rawText != null && rawText.length() > maxReportLength;
    }

    /** 這位使用者這一分鐘內還能不能再送一個請求；可以的話同時記下這一次。 */
    public boolean tryAcquire(String userId) {
        if (requestsPerMinute == 0 || userId == null) {
            return true;
        }
        Instant now = clock.instant();
        Instant cutoff = now.minus(WINDOW);
        if (hits.size() > CLEANUP_THRESHOLD) {
            hits.values().removeIf(queue -> {
                synchronized (queue) {
                    return queue.isEmpty() || queue.peekLast().isBefore(cutoff);
                }
            });
        }
        Deque<Instant> queue = hits.computeIfAbsent(userId, key -> new ArrayDeque<>());
        synchronized (queue) {
            while (!queue.isEmpty() && !queue.peekFirst().isAfter(cutoff)) {
                queue.pollFirst();
            }
            if (queue.size() >= requestsPerMinute) {
                return false;
            }
            queue.addLast(now);
            return true;
        }
    }
}
