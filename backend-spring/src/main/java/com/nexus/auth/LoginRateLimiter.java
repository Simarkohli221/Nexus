package com.nexus.auth;

import com.nexus.common.exception.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory throttling of failed logins (single instance).
 *
 * <p>Within a sliding window, at most {@code maxFailuresPerAccount} failures are allowed per
 * (client IP, email) pair and {@code maxFailuresPerClient} per client IP. Once a limit is
 * reached, further attempts get HTTP 429 until old failures leave the window, even with the
 * correct password. A successful login clears the pair's failures.
 */
@Component
public class LoginRateLimiter {

    static final String MESSAGE = "Too many login attempts. Please try again later.";
    private static final int PRUNE_THRESHOLD = 10_000;

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final int maxPerAccount;
    private final int maxPerClient;
    private final Duration window;
    private final Clock clock;

    public LoginRateLimiter(AuthProperties properties, Clock clock) {
        this.maxPerAccount = properties.loginRateLimit().maxFailuresPerAccount();
        this.maxPerClient = properties.loginRateLimit().maxFailuresPerClient();
        this.window = properties.loginRateLimit().window();
        this.clock = clock;
    }

    public void checkAllowed(String clientIp, String email) {
        Instant now = clock.instant();
        if (count(accountKey(clientIp, email), now) >= maxPerAccount
                || count(clientKey(clientIp), now) >= maxPerClient) {
            throw ApiException.tooManyRequests(MESSAGE);
        }
    }

    public void recordFailure(String clientIp, String email) {
        Instant now = clock.instant();
        add(accountKey(clientIp, email), now);
        add(clientKey(clientIp), now);
        if (failures.size() > PRUNE_THRESHOLD) {
            failures.keySet().forEach(key -> count(key, now));
        }
    }

    public void recordSuccess(String clientIp, String email) {
        failures.remove(accountKey(clientIp, email));
    }

    /** Forgets all failures (tests and operational resets). */
    public void clear() {
        failures.clear();
    }

    private void add(String key, Instant now) {
        Deque<Instant> deque = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(now);
        }
    }

    private int count(String key, Instant now) {
        Deque<Instant> deque = failures.get(key);
        if (deque == null) {
            return 0;
        }
        synchronized (deque) {
            Instant cutoff = now.minus(window);
            while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
                deque.pollFirst();
            }
            if (deque.isEmpty()) {
                failures.remove(key, deque);
                return 0;
            }
            return deque.size();
        }
    }

    private static String accountKey(String clientIp, String email) {
        return "a|" + clientIp + "|" + email;
    }

    private static String clientKey(String clientIp) {
        return "c|" + clientIp;
    }
}
