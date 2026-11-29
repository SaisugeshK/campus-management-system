package com.college.shared.security;

import com.college.shared.error.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory sliding-window limiter for unauthenticated endpoints (login, password reset, public forms).
 * Single-node only; a shared store (database/Redis) is needed when running several instances.
 */
@Component
public class RateLimiter {

    private final Map<String, Deque<Long>> windows = new ConcurrentHashMap<>();

    /** Records a hit for the key and throws 429 when more than {@code max} hits occurred in the window. */
    public void hit(String key, int max, Duration window) {
        long now = System.currentTimeMillis();
        long cutoff = now - window.toMillis();
        Deque<Long> q = windows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
            if (q.size() >= max) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                        "Too many attempts. Please wait a few minutes and try again.");
            }
            q.addLast(now);
        }
        if (windows.size() > 50_000) windows.clear(); // crude memory bound under attack
    }

    public void reset(String key) {
        windows.remove(key);
    }
}
