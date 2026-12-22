package com.faultline.incident;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The three things the AI may do. All of them only read, and only this one incident,
 * so even a misled AI can't change or leak anything.
 */
public class IncidentTools {
    static final int MAX_GROUPS = 8;
    /** Lines that belong to the entry above them: stack frames, causes, and the exception's own line. */
    private static final Pattern CONTINUES = Pattern.compile("^(\\s+|Caused by|\\.\\.\\. |[\\w.$]+(Exception|Error)\\b).*");
    private static final Pattern VARYING = Pattern.compile("\\[[^\\]]*]|@[0-9a-f]+|\\d+");

    private final Incident incident;
    private final BiConsumer<String, String> onUse;

    /** @param onUse is told about every tool use: what was asked, and what came back */
    public IncidentTools(Incident incident, BiConsumer<String, String> onUse) {
        this.incident = incident;
        this.onUse = onUse;
    }

    @Tool(description = "Search the application log. Returns matching entries, with similar ones grouped and counted. "
            + "Search for ERROR first, then WARN, then a word from what you found.")
    public String searchLogs(@ToolParam(description = "A word or phrase, such as ERROR or timeout") String text) {
        String wanted = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String entry : entries()) {
            if (entry.toLowerCase(Locale.ROOT).contains(wanted)) {
                groups.computeIfAbsent(kindOf(entry), k -> new ArrayList<>()).add(entry);
            }
        }
        StringBuilder out = new StringBuilder();
        groups.values().stream().sorted(Comparator.comparingInt((List<String> g) -> -g.size())).limit(MAX_GROUPS).forEach(g ->
                out.append("(").append(g.size()).append(g.size() == 1 ? " time) " : " times) ").append(shorten(g.getFirst())).append("\n"));
        if (groups.isEmpty()) out.append("No log entry contains \"").append(text).append("\".");
        else if (groups.size() > MAX_GROUPS) out.append("... and ").append(groups.size() - MAX_GROUPS).append(" more kinds of entries. Search for something more exact.");
        return used("searchLogs(\"" + text + "\")", out.toString().strip());
    }

    @Tool(description = "Compare the app's metrics before and after the problem started: finished and open requests, errors, response time, "
            + "memory, database connections, web threads and CPU.")
    public String getMetrics() {
        if (incident.metrics().isEmpty()) return used("getMetrics()", "No metrics were recorded for this incident.");
        StringBuilder out = new StringBuilder("metric: average before -> average after (highest after)\n");
        int start = incident.startsAtSecond() == null ? 0 : incident.startsAtSecond();
        incident.metrics().forEach((name, points) -> {
            double[] before = points.stream().filter(p -> p[1] != null && p[0] <= start && p[0] > 3).mapToDouble(p -> p[1]).toArray();
            double[] after = points.stream().filter(p -> p[1] != null && p[0] > start + 5).mapToDouble(p -> p[1]).toArray();
            out.append(name).append(": ").append(average(before)).append(" -> ").append(average(after))
                    .append(" (").append(after.length == 0 ? "no data" : round(Arrays.stream(after).max().getAsDouble())).append(")\n");
        });
        return used("getMetrics()", out.toString().strip());
    }

    @Tool(description = "List what was released shortly before the problem, with the changed lines of each change. "
            + "Most changes are harmless.")
    public String getRecentChanges() {
        if (incident.changes().isEmpty()) return used("getRecentChanges()", "No changes were recorded for this incident.");
        StringBuilder out = new StringBuilder();
        for (Change c : incident.changes()) {
            out.append(c.id()).append(" ").append(c.title()).append("\n").append(c.diff()).append("\n\n");
        }
        return used("getRecentChanges()", out.toString().strip());
    }

    /** A log entry is its first line plus the stack trace lines under it. */
    private List<String> entries() {
        List<String> entries = new ArrayList<>();
        for (String line : incident.log()) {
            if (entries.isEmpty() || !CONTINUES.matcher(line).matches()) entries.add(line);
            else entries.set(entries.size() - 1, entries.getLast() + "\n" + line);
        }
        return entries;
    }

    /**
     * Two entries are the same kind if they differ only in time, thread and numbers. The exceptions count too:
     * "GET /orders failed" can have two different reasons, and both must be seen.
     */
    private static String kindOf(String entry) {
        String withoutFrames = entry.lines().filter(l -> !l.isEmpty() && !Character.isWhitespace(l.charAt(0))).collect(Collectors.joining("\n"));
        return VARYING.matcher(withoutFrames.replaceFirst("^\\S+\\s+", "")).replaceAll("#");
    }

    /** Keeps the first line, the first frames, and every "Caused by", which usually names the real problem. */
    private static String shorten(String entry) {
        List<String> lines = entry.lines().toList(), kept = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            boolean cause = lines.get(i).startsWith("Caused by") || (i > 0 && lines.get(i - 1).startsWith("Caused by"));
            if (i < 4 || (cause && kept.size() < 9)) kept.add(lines.get(i).length() > 300 ? lines.get(i).substring(0, 300) : lines.get(i));
        }
        return String.join("\n", kept);
    }

    private String used(String call, String result) {
        onUse.accept(call, result);
        return result;
    }

    private static String average(double[] values) {
        return values.length == 0 ? "no data" : round(Arrays.stream(values).average().getAsDouble());
    }

    private static String round(double value) {
        return value == Math.rint(value) || value >= 100 ? String.valueOf(Math.round(value)) : String.format(Locale.ROOT, "%.1f", value);
    }
}
