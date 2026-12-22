package com.faultline.investigation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Investigation(UUID id, String incidentId, Status status, String model, List<Step> steps, Report report,
                            String problem, Instant createdAt, Instant finishedAt) {
    /** REJECTED: the AI answered, but its evidence is not real. FAILED: there is no answer; it can be run again. */
    public enum Status { RUNNING, DONE, REJECTED, FAILED }

    public enum Kind { PAST_INCIDENTS, TOOL, ANSWER, CHECK }

    /** One thing that happened, so a person can follow how the answer was found. */
    public record Step(Kind kind, String title, String detail, long atMillis) {}
}
