package com.faultline.investigation;

import com.faultline.incident.*;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Plain Java that decides if a report can be trusted. An AI can invent a log line that looks real,
 * so every quote is looked up in the incident's own data.
 */
@Component
public class EvidenceChecker {
    /** Shorter quotes, like "ERROR", would match almost anything and prove nothing. */
    static final int MIN_QUOTE = 12;

    /** @return what is wrong with the report; empty means every quote is real */
    public List<String> problems(Report report, Incident incident) {
        List<String> problems = new ArrayList<>();
        if (report == null || report.cause() == null) return List.of("The answer has no cause.");
        if (report.cause() == Cause.NOT_SURE) return problems;
        if (isBlank(report.explanation()) || isBlank(report.fix())) problems.add("The explanation or the fix is missing.");

        if (namesAChange(report) && incident.changes().stream().noneMatch(c -> c.id().equals(report.changeId()))) {
            problems.add("There is no change with the id " + report.changeId() + ".");
        }
        List<Report.Evidence> evidence = report.evidence() == null ? List.of() : report.evidence();
        if (evidence.isEmpty()) problems.add("The answer has no evidence.");
        for (Report.Evidence e : evidence) {
            if (!exists(e.quote(), incident)) problems.add("This quote is not in the data, or is too short: " + e.quote());
        }
        return problems;
    }

    public static boolean namesAChange(Report report) {
        return !isBlank(report.changeId()) && !report.changeId().equalsIgnoreCase("NONE");
    }

    private boolean exists(String text, Incident incident) {
        String quote = text == null ? "" : simplify(text);
        return quote.length() >= MIN_QUOTE
                && (simplify(String.join("\n", incident.log())).contains(quote)
                || incident.changes().stream().anyMatch(c -> simplify(c.id() + " " + c.title() + "\n" + c.diff()).contains(quote))
                || simplify(new IncidentTools(incident, (call, result) -> {}).getMetrics()).contains(quote));
    }

    /** Spacing and line breaks may differ. Letters, numbers and symbols may not. */
    private static String simplify(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
