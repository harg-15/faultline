package com.faultline.incident;

import com.faultline.investigation.Investigation;
import com.faultline.investigation.InvestigationRepository;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** Loads the 20 recorded incidents, and the reports from the last evaluation, at startup. */
@Configuration
class RecordedIncidents {
    record Recording(String id, String title, String symptom, int failureStartsAtSecond, List<Change> changes,
                     Map<String, List<Double[]>> metrics, List<String> log, ExpectedAnswer answer) {}

    record ExpectedAnswer(Cause category, String changeId) {}

    @Bean
    @Order(1)
    ApplicationRunner loadRecordedIncidents(IncidentRepository incidents, InvestigationRepository investigations, ObjectMapper json) {
        return args -> {
            var files = new PathMatchingResourcePatternResolver();
            for (Resource file : files.getResources("classpath*:incidents/*.json")) {
                try (InputStream in = file.getInputStream()) {
                    Recording r = json.readValue(in, Recording.class);
                    incidents.save(new Incident(r.id(), r.title(), r.symptom(), r.failureStartsAtSecond(), r.metrics(), r.changes(), r.log(), false),
                            new IncidentRepository.Answer(r.answer().category(), r.answer().changeId()));
                }
            }
            for (Resource file : files.getResources("classpath*:reports.json")) {
                try (InputStream in = file.getInputStream()) {
                    json.readValue(in, new TypeReference<List<Investigation>>() {}).forEach(investigations::restore);
                }
            }
        };
    }
}
