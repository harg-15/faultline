package com.faultline.incident;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class IncidentToolsTest {
    private final List<String> used = new ArrayList<>();

    private IncidentTools tools(Integer start, Map<String, List<Double[]>> metrics, String... log) {
        return new IncidentTools(new Incident("x", "t", "s", start, metrics, List.of(), List.of(log), false), (call, result) -> used.add(call));
    }

    @Test
    void groupsEntriesThatDifferOnlyInNumbersAndThread() {
        String found = tools(0, Map.of(), "10:00:01 ERROR [exec-1] Order 41 failed", "10:00:02 INFO  [exec-1] Order 42 placed", "10:00:03 ERROR [exec-2] Order 43 failed").searchLogs("error");
        assertThat(found).isEqualTo("(2 times) 10:00:01 ERROR [exec-1] Order 41 failed");
        assertThat(used).containsExactly("searchLogs(\"error\")");
    }

    @Test
    void keepsTheStackTraceWithItsEntryAndShowsTheDeepestCause() {
        String found = tools(0, Map.of(), "10:00:01 ERROR failed", "java.lang.IllegalStateException: outer", "\tat a.A.a(A.java:1)", "\tat a.B.b(B.java:2)", "\tat a.C.c(C.java:3)",
                "\tat a.D.d(D.java:4)", "Caused by: java.io.IOException: No space left on device", "\tat a.E.e(E.java:5)").searchLogs("ERROR");
        assertThat(found).contains("(1 time)", "outer", "Caused by: java.io.IOException: No space left on device").doesNotContain("D.java");
    }

    @Test
    void showsBothReasonsWhenTheSameRequestFailsInTwoWays() {
        String found = tools(0, Map.of(), "10:00:01 ERROR GET /a failed", "java.sql.SQLException: timed out after 500ms", "10:00:02 ERROR GET /a failed", "java.sql.SQLException: timed out after 501ms",
                "10:00:03 ERROR GET /a failed", "java.lang.StackOverflowError").searchLogs("ERROR");
        assertThat(found).contains("(2 times)", "timed out", "(1 time)", "StackOverflowError");
    }

    @Test
    void groupsEntriesThatDifferOnlyInAnObjectCode() {
        assertThat(tools(0, Map.of(), "10:00:01 WARN Conn@753d2b48 broken", "10:00:02 WARN Conn@1ca756e5 broken").searchLogs("WARN")).isEqualTo("(2 times) 10:00:01 WARN Conn@753d2b48 broken");
    }

    @Test
    void understandsLogsInOtherFormats() {
        String found = tools(0, Map.of(), "[app] ERROR first thing", "[app] INFO hello", "2026-12-22T10:00:00Z ERROR second thing").searchLogs("ERROR");
        assertThat(found).contains("first thing", "second thing").doesNotContain("hello");
    }

    @Test
    void saysSoWhenNothingMatches() {
        assertThat(tools(0, Map.of(), "10:00:01 INFO fine").searchLogs("ERROR")).isEqualTo("No log entry contains \"ERROR\".");
        assertThat(tools(0, Map.of(), "10:00:01 INFO fine").searchLogs(null)).contains("fine");
    }

    @Test
    void comparesMetricsBeforeAndAfterAndSkipsGaps() {
        Map<String, List<Double[]>> metrics = Map.of("error_rate_percent", List.of(new Double[]{6d, 0d}, new Double[]{9d, 1d}, new Double[]{12d, null}, new Double[]{18d, 50d}, new Double[]{21d, 100d}));
        assertThat(tools(10, metrics).getMetrics()).endsWith("error_rate_percent: 0.5 -> 75 (100)");
        assertThat(tools(null, Map.of()).getMetrics()).startsWith("No metrics");
    }
}
