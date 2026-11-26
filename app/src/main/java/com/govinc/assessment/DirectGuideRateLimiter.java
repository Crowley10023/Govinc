package com.govinc.assessment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window limiter for the anonymous AI guide calls of the assessment direct link
 * (key = direct-link token + client address). Keeps the AI quota safe from abuse.
 */
@Component
public class DirectGuideRateLimiter {

    private static final int PRUNE_THRESHOLD = 5000;

    private final int maxCalls;
    private final long windowMillis;
    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();

    public DirectGuideRateLimiter(
            @Value("${govinc.direct-guide.rate-limit.max-calls:30}") int maxCalls,
            @Value("${govinc.direct-guide.rate-limit.window-seconds:600}") long windowSeconds) {
        this.maxCalls = Math.max(1, maxCalls);
        this.windowMillis = Math.max(1, windowSeconds) * 1000L;
    }

    /** Records a call and returns false when the key already used up its budget in the window. */
    public boolean tryAcquire(String key) {
        return tryAcquire(key, System.currentTimeMillis());
    }

    boolean tryAcquire(String key, long now) {
        if (calls.size() > PRUNE_THRESHOLD) {
            prune(now);
        }
        Deque<Long> window = calls.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() >= windowMillis) {
                window.pollFirst();
            }
            if (window.size() >= maxCalls) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    private void prune(long now) {
        Iterator<Map.Entry<String, Deque<Long>>> it = calls.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> window = it.next().getValue();
            synchronized (window) {
                Long last = window.peekLast();
                if (last == null || now - last >= windowMillis) {
                    it.remove();
                }
            }
        }
    }
}
