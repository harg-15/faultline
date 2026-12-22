package com.faultline;

import com.faultline.incident.*;
import com.faultline.investigation.*;
import com.faultline.investigation.Investigation.*;
import com.faultline.past.PastIncident;
import com.faultline.past.PastIncidents;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The whole app against a real PostgreSQL with pgvector. Only the AI service is fake. */
@SpringBootTest(properties = {"faultline.limit.per-visitor-per-hour=3", "faultline.limit.per-day=1000", "spring.ai.openai.max-retries=0",
        "spring.ai.openai.chat.max-retries=0"})
@AutoConfigureMockMvc
class FaultlineTest {
    static final FakeAi AI = new FakeAi();
    static final PostgreSQLContainer DB = new PostgreSQLContainer(DockerImageName.parse("docker.io/pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        DB.start();
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.ai.openai.base-url", AI::url);
    }

    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired IncidentRepository incidents;
    @Autowired InvestigationRepository investigations;
    @Autowired PastIncidents past;
    private static int visitor = 1;

    @BeforeEach
    void newVisitor() {
        AI.reset();
        visitor++;
    }

    private static String report(String cause, String change, String logQuote) {
        return """
                {"cause":"%s","changeId":"%s","explanation":"The pool is too small.","fix":"Put it back.",
                 "evidence":[{"quote":"%s","proves":"Requests waited."}]}""".formatted(cause, change, logQuote);
    }

    private ResultActions investigate(String incident) throws Exception {
        return web.perform(post("/api/incidents/" + incident + "/investigations").with(r -> { r.setRemoteAddr("10.0.0." + visitor); return r; }));
    }

    private Investigation finished(ResultActions started) throws Exception {
        UUID id = UUID.fromString(json.readTree(started.andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).get("id").asString());
        for (int i = 0; i < 200; i++) {
            Investigation v = investigations.find(id).orElseThrow();
            if (v.status() != Status.RUNNING) return v;
            Thread.sleep(50);
        }
        throw new AssertionError("The investigation did not finish");
    }

    private String aRealLogLine(String incident) {
        return incidents.find(incident).orElseThrow().log().stream().filter(l -> l.contains("ERROR")).findFirst().orElseThrow().substring(20).replace("\"", "\\\"");
    }

    @Test
    void investigatesWithToolsPastIncidentsAndCheckedEvidence() throws Exception {
        IncidentRepository.Answer answer = incidents.answer("leak").orElseThrow();
        AI.reports.add(report(answer.cause().name(), answer.changeId(), aRealLogLine("leak")));

        Investigation v = finished(investigate("leak"));

        assertThat(v.status()).isEqualTo(Status.DONE);
        assertThat(v.steps()).extracting(Step::kind).containsExactly(Kind.TOOL, Kind.TOOL, Kind.TOOL, Kind.PAST_INCIDENTS, Kind.ANSWER, Kind.CHECK);
        String question = AI.requests.getLast();
        assertThat(question).contains("Connection is not available", "db_connections_active", answer.changeId(), "Similar past incidents", "json_schema");
        web.perform(get("/api/incidents")).andExpect(jsonPath("$[?(@.id=='leak')].right").value(true));
        web.perform(get("/api/incidents/leak")).andExpect(jsonPath("$.investigation.report.cause").value(answer.cause().name()));
    }

    @Test
    void refusesInventedEvidenceAfterOneMoreTry() throws Exception {
        AI.reports.add(report("DB_POOL_EXHAUSTED", "NONE", "ERROR this line was made up by the AI"));
        AI.reports.add(report("DB_POOL_EXHAUSTED", "NONE", "ERROR this one was made up as well"));
        Investigation v = finished(investigate("schema"));
        assertThat(v.status()).isEqualTo(Status.REJECTED);
        assertThat(v.problem()).contains("this one was made up as well");
        assertThat(AI.requests.getLast()).contains("Your last answer was refused", "this line was made up by the AI");
    }

    @Test
    void acceptsACorrectedAnswer() throws Exception {
        AI.reports.add(report("DB_DEADLOCK", "NONE", "ERROR this line was made up by the AI"));
        AI.reports.add(report("DB_DEADLOCK", "NONE", aRealLogLine("deadlock")));
        assertThat(finished(investigate("deadlock")).status()).isEqualTo(Status.DONE);
    }

    @Test
    void failsClearlyWhenTheAiIsDownAndCanRunAgain() throws Exception {
        AI.failWith = 503;
        Investigation down = finished(investigate("disk"));
        assertThat(down.status()).isEqualTo(Status.FAILED);
        assertThat(down.problem()).isEqualTo("The AI service is busy or its free limit is used up. Try again in a few minutes.");
        AI.failWith = 429;
        assertThat(finished(investigate("disk")).problem()).contains("free limit");
        AI.failWith = 0;
        AI.reports.add(report("DISK_FULL", "NONE", aRealLogLine("disk")));
        assertThat(finished(investigate("disk")).status()).isEqualTo(Status.DONE);
    }

    @Test
    void stopsAnAiThatNeverStopsUsingTools() throws Exception {
        AI.neverStopsUsingTools = true;
        AI.reports.add(report("NOT_SURE", "NONE", ""));
        Investigation v = finished(investigate("threads"));
        assertThat(v.status()).isEqualTo(Status.DONE);
        assertThat(v.steps().stream().filter(s -> s.kind() == Kind.TOOL).count()).isLessThanOrEqualTo(8);
    }

    @Test
    void runsAnIncidentOnlyOnceAtATimeAndLimitsEachVisitor() throws Exception {
        AI.hold = new CountDownLatch(1);
        AI.reports.add(report("NOT_SURE", "NONE", ""));
        ResultActions first = investigate("memory");
        investigate("memory").andExpect(status().isConflict()).andExpect(jsonPath("$.detail").exists());
        AI.hold.countDown();
        finished(first);
        AI.reports.add(report("NOT_SURE", "NONE", ""));
        finished(investigate("memory"));
        investigate("memory").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("3 tries")));
    }

    @Test
    void visitorsCanAddTheirOwnIncident() throws Exception {
        String body = json.writeValueAsString(Map.of("title", "Login fails", "symptom", "Nobody can log in", "log", "10:00:01 INFO user asha@example.com\n10:00:02 ERROR login failed, token=abc123xyz\njava.lang.NullPointerException: no session",
                "changes", List.of(Map.of("title", "New session code", "diff", "- a\n+ b"))));
        String id = json.readTree(web.perform(post("/api/incidents").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asString();
        Incident saved = incidents.find(id).orElseThrow();
        assertThat(saved.log()).containsExactly("10:00:01 INFO user [email]", "10:00:02 ERROR login failed, token=[hidden]", "java.lang.NullPointerException: no session");
        assertThat(saved.changes().getFirst().id()).isEqualTo("CHANGE-1");
        web.perform(get("/api/incidents")).andExpect(jsonPath("$[?(@.id=='" + id + "')]").isEmpty());

        AI.reports.add(report("CODE_BUG", "CHANGE-1", "java.lang.NullPointerException: no session"));
        assertThat(finished(investigate(id)).status()).isEqualTo(Status.DONE);
        assertThat(incidents.deleteVisitorIncidentsOlderThanADay()).isZero();
    }

    @Test
    void refusesBadInput() throws Exception {
        for (String body : List.of("{}", "not json", "{\"title\":\"t\",\"symptom\":\"s\",\"log\":\"" + "x".repeat(60_001) + "\"}", "{\"title\":\"t\",\"symptom\":\"s\",\"log\":\"l\",\"changes\":[null]}")) {
            web.perform(post("/api/incidents").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").exists());
        }
        web.perform(get("/api/incidents/unknown")).andExpect(status().isNotFound());
        web.perform(get("/api/investigations/not-an-id")).andExpect(status().isBadRequest());
        investigate("unknown").andExpect(status().isNotFound());
    }

    @Test
    void neverShowsTheAiTheKnownAnswer() throws Exception {
        AI.reports.add(report("NOT_SURE", "NONE", ""));
        finished(investigate("recursion"));
        for (String request : AI.requests) assertThat(request).doesNotContain("answer_cause", "answerCause", "expected", "knownCause");
    }

    @Test
    void findsPastIncidentsByMeaning() {
        assertThat(past.similarTo("Writing files failed: No space left on device", 2)).extracting(PastIncident::id).contains("P-16");
        assertThat(past.similarTo("Writing files failed: No space left on device", 2)).hasSize(2);
    }

    @Test
    void hasTwentyRecordedIncidentsWithUsableAnswers() {
        List<Incident> all = incidents.recorded();
        assertThat(all).hasSize(20);
        for (Incident i : all) {
            IncidentRepository.Answer answer = incidents.answer(i.id()).orElseThrow();
            assertThat(answer.cause()).as(i.id()).isNotEqualTo(Cause.NOT_SURE);
            if (answer.changeId() != null) assertThat(i.changes()).as(i.id()).extracting(Change::id).contains(answer.changeId());
            assertThat(i.metrics()).as(i.id()).hasSize(12);
        }
    }

    /** An answer can only be judged if the recording holds a clue. This caught recordings where the real error had been cut out. */
    @Test
    void everyRecordingContainsItsRealCause() {
        Map<String, String> clues = new HashMap<>(Map.of("leak", "Connection is not available", "slow-query", "Slow query took", "deadlock", "deadlock detected",
                "schema", "column \"gift_note\"", "db-password", "password authentication failed", "memory", "OutOfMemoryError", "payment-slow", "request timed out",
                "payment-down", "answered 503", "payment-url", "ConnectException"));
        clues.putAll(Map.of("payment-key", "key_expired", "client-format", "expected field 'payment_id'", "provider-format", "expected field 'paymentId'", "null-coupon", "NullPointerException",
                "recursion", "StackOverflowError", "divide", "/ by zero", "disk", "No space left on device", "duplicate-number", "duplicate key value", "pool-size", "(total=2, active=2"));
        clues.forEach((id, clue) -> assertThat(String.join("\n", incidents.find(id).orElseThrow().log())).as(id).contains(clue));
        assertThat(new IncidentTools(incidents.find("threads").orElseThrow(), (c, r) -> {}).getMetrics()).contains("web_threads_busy: ", "-> 2 (2)");
        assertThat(incidents.find("traffic").orElseThrow().metrics().get("open_requests").getLast()[1]).isGreaterThan(200);
    }

    @Test
    void marksInterruptedInvestigationsAsFailed() {
        UUID id = investigations.start("traffic", "fake");
        assertThat(investigations.failInterrupted()).isEqualTo(1);
        assertThat(investigations.find(id).orElseThrow().status()).isEqualTo(Status.FAILED);
    }

    @Test
    void sendsSecurityHeaders() throws Exception {
        web.perform(get("/api/incidents")).andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("default-src 'self'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        web.perform(get("/actuator/env")).andExpect(status().isNotFound());
    }
}
