package com.faultline.investigation;

import com.faultline.incident.*;
import com.faultline.investigation.Report.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EvidenceCheckerTest {
    private final EvidenceChecker checker = new EvidenceChecker();
    private final Incident incident = new Incident("x", "t", "s", 10,
            Map.of("db_connections_max", List.of(new Double[]{6d, 10d}, new Double[]{18d, 2d})),
            List.of(new Change("PR-7", "Smaller pool", "Asha", "- pool-size=10\n+ pool-size=2")),
            List.of("10:00:01 ERROR [exec-1] Connection is not available, request timed out after 500ms"), false);

    private List<String> check(Cause cause, String change, Evidence... evidence) {
        return checker.problems(new Report(cause, change, "Because.", List.of(evidence), "Fix it."), incident);
    }

    private static Evidence quote(String text) {
        return new Evidence(text, "proof");
    }

    @Test
    void acceptsRealQuotesFromAllThreeSources() {
        assertThat(check(Cause.DB_POOL_EXHAUSTED, "PR-7", quote("Connection is not   available, request timed out"),
                quote("+ pool-size=2"), quote("db_connections_max: 10 -> 2 (2)"))).isEmpty();
    }

    @Test
    void refusesAnInventedLogLine() {
        assertThat(check(Cause.DB_POOL_EXHAUSTED, "PR-7", quote("Connection is not available, request timed out after 900ms"))).hasSize(1);
    }

    @Test
    void refusesAQuoteGluedTogetherFromTwoPlaces() {
        assertThat(check(Cause.DB_POOL_EXHAUSTED, "PR-7", quote("request timed out after 500ms + pool-size=2"))).hasSize(1);
    }

    @Test
    void refusesQuotesTooShortToProveAnything() {
        assertThat(check(Cause.DB_POOL_EXHAUSTED, "PR-7", quote("ERROR"))).hasSize(1);
    }

    @Test
    void refusesAChangeThatDoesNotExistAndAnswersWithoutEvidence() {
        assertThat(check(Cause.DB_POOL_EXHAUSTED, "PR-8")).hasSize(2);
    }

    @Test
    void allowsNoChangeAndNotSure() {
        assertThat(check(Cause.DOWNSTREAM_ERROR, "NONE", quote("Connection is not available"))).isEmpty();
        assertThat(check(Cause.NOT_SURE, "NONE")).isEmpty();
    }

    @Test
    void refusesIncompleteAnswers() {
        assertThat(checker.problems(null, incident)).hasSize(1);
        assertThat(checker.problems(new Report(Cause.CODE_BUG, null, " ", null, null), incident)).hasSize(2);
    }
}
