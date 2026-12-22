package com.faultline.web;

import com.faultline.investigation.InvestigationService.LimitReached;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A few tries per visitor per hour. In memory, which is enough because one server runs the site. */
@Component
class VisitorLimit {
    private final int perHour;
    private final Map<String, Deque<Instant>> recent = new ConcurrentHashMap<>();

    VisitorLimit(@Value("${faultline.limit.per-visitor-per-hour}") int perHour) {
        this.perHour = perHour;
    }

    void check(String visitor, String action) {
        Instant hourAgo = Instant.now().minus(Duration.ofHours(1));
        if (recent.size() > 5000) recent.values().removeIf(times -> { synchronized (times) { return times.isEmpty() || times.getLast().isBefore(hourAgo); } });
        Deque<Instant> times = recent.computeIfAbsent(action + "|" + visitor, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.getFirst().isBefore(hourAgo)) times.removeFirst();
            if (times.size() >= perHour) throw new LimitReached("You have used your " + perHour + " tries for this hour. You can still read every finished report.");
            times.addLast(Instant.now());
        }
    }
}
