package com.faultline.investigation;

import com.faultline.incident.*;
import com.faultline.investigation.Investigation.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Measures how often the answers are right. Every recorded incident has a known cause, because we broke the shop ourselves.
 * Run with: java -jar faultline.jar --faultline.evaluate=OUTPUT_FOLDER
 */
@Component
@Order(2)
@ConditionalOnProperty("faultline.evaluate")
public class Evaluation implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(Evaluation.class);

    /** @param right the cause and the change are both right */
    public record Outcome(String incidentId, boolean usedPast, String status, Cause expected, Cause answered, String expectedChange,
                          String answeredChange, boolean causeRight, boolean right, boolean firstAnswerHadFakeQuotes, double seconds) {}

    public record Results(String model, String embeddingModel, String measuredOn, List<Outcome> outcomes) {}

    private final IncidentRepository incidents;
    private final Investigator investigator;
    private final ObjectMapper json;
    private final ConfigurableApplicationContext app;
    private final String model, embeddingModel;
    private final Path folder;
    private final int pauseSeconds;

    Evaluation(IncidentRepository incidents, Investigator investigator, ObjectMapper json, ConfigurableApplicationContext app,
               @Value("${spring.ai.openai.chat.model}") String model, @Value("${faultline.embedding-model}") String embeddingModel,
               @Value("${faultline.evaluate}") Path folder, @Value("${faultline.evaluate-pause-seconds:0}") int pauseSeconds) {
        this.incidents = incidents;
        this.investigator = investigator;
        this.json = json;
        this.app = app;
        this.model = model;
        this.embeddingModel = embeddingModel;
        this.folder = folder;
        this.pauseSeconds = pauseSeconds;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        List<Outcome> outcomes = new ArrayList<>();
        List<Investigation> reports = new ArrayList<>();
        Set<String> only = args.containsOption("only") ? Set.of(args.getOptionValues("only").getFirst().split(",")) : Set.of();
        for (Incident incident : incidents.recorded()) {
            if (!only.isEmpty() && !only.contains(incident.id())) continue;
            for (boolean usePast : new boolean[]{false, true}) {
                Outcome outcome = investigate(incident, usePast, reports);
                // An outage of the AI service says nothing about accuracy, so runs without an answer are repeated. Wrong answers never are.
                for (int again = 0; outcome.status().equals("FAILED") && again < 6; again++) {
                    Thread.sleep(30_000);
                    outcome = investigate(incident, usePast, reports);
                }
                outcomes.add(outcome);
                Thread.sleep(pauseSeconds * 1000L);
            }
            save(outcomes, reports); // after every incident, because a full run can take an hour
        }
        for (boolean usePast : new boolean[]{false, true}) {
            List<Outcome> group = outcomes.stream().filter(o -> o.usedPast() == usePast).toList();
            log.info("{} past incidents: cause right {}/{}, cause and change right {}/{}, trusted by the evidence check {}", usePast ? "WITH" : "WITHOUT",
                    group.stream().filter(Outcome::causeRight).count(), group.size(), group.stream().filter(Outcome::right).count(), group.size(),
                    group.stream().filter(o -> o.status().equals("DONE")).count());
        }
        app.close();
    }

    private void save(List<Outcome> outcomes, List<Investigation> reports) throws IOException {
        Files.createDirectories(folder);
        var writer = json.writer().with(SerializationFeature.INDENT_OUTPUT);
        writer.writeValue(folder.resolve("evaluation.json"), new Results(model, embeddingModel, LocalDate.now().toString(), outcomes));
        writer.writeValue(folder.resolve("reports.json"), reports);
    }

    private Outcome investigate(Incident incident, boolean usePast, List<Investigation> reports) {
        IncidentRepository.Answer expected = incidents.answer(incident.id()).orElseThrow();
        List<Step> steps = new ArrayList<>();
        Instant start = Instant.now();
        Report report = null;
        Status status;
        String problem = null;
        try {
            Investigator.Result result = investigator.investigate(incident, usePast, steps::add);
            report = result.report();
            status = result.problems().isEmpty() ? Status.DONE : Status.REJECTED;
            if (status == Status.REJECTED) problem = String.join("\n", result.problems());
        } catch (Exception e) {
            log.warn("{} failed", incident.id(), e);
            status = Status.FAILED;
        }
        Instant end = Instant.now();
        if (usePast && status != Status.FAILED) {
            reports.add(new Investigation(UUID.randomUUID(), incident.id(), status, model, steps, report, problem, start, end));
        }
        boolean causeRight = report != null && report.cause() == expected.cause();
        boolean fakeQuotes = steps.stream().filter(s -> s.kind() == Kind.CHECK).findFirst().map(s -> !s.detail().isEmpty()).orElse(false);
        Outcome o = new Outcome(incident.id(), usePast, status.name(), expected.cause(), report == null ? null : report.cause(), expected.changeId(),
                report == null ? null : report.changeId(), causeRight, causeRight && changeRight(report, expected.changeId()), fakeQuotes,
                Math.round((end.toEpochMilli() - start.toEpochMilli()) / 100.0) / 10.0);
        log.info("{} {} {}: said {} / {}, should be {} / {} ({} tool calls, {} s)", o.right() ? "RIGHT" : "WRONG", o.incidentId(), usePast ? "with past" : "alone",
                o.answered(), o.answeredChange(), o.expected(), o.expectedChange(), steps.stream().filter(s -> s.kind() == Kind.TOOL).count(), o.seconds());
        return o;
    }

    public static boolean changeRight(Report report, String expectedChange) {
        return EvidenceChecker.namesAChange(report) ? report.changeId().equals(expectedChange) : expectedChange == null;
    }
}
