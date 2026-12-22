package com.faultline.investigation;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.faultline.incident.Cause;

import java.util.List;

/** The answer the AI must give. Spring AI turns this into a JSON schema and the reply back into this object. */
public record Report(
        @JsonPropertyDescription("The kind of root cause") Cause cause,
        @JsonPropertyDescription("The id of the change that caused it, such as PR-123, or NONE if no change did") String changeId,
        @JsonPropertyDescription("What went wrong and why, in two or three simple sentences") String explanation,
        @JsonPropertyDescription("Two or three pieces of proof, never more") List<Evidence> evidence,
        @JsonPropertyDescription("The first thing the team should do, in one or two sentences") String fix) {

    public record Evidence(
            @JsonPropertyDescription("One line from the log, the metrics or a change, copied exactly, character by character") String quote,
            @JsonPropertyDescription("What this proves, in one short sentence") String proves) {}
}
