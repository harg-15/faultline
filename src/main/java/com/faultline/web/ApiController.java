package com.faultline.web;

import com.faultline.incident.*;
import com.faultline.investigation.*;
import com.faultline.past.PastIncident;
import com.faultline.past.PastIncidents;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@RestController
@RequestMapping("/api")
class ApiController {
    private final IncidentRepository incidents;
    private final InvestigationRepository investigations;
    private final InvestigationService service;
    private final PastIncidents past;
    private final VisitorLimit limit;

    ApiController(IncidentRepository incidents, InvestigationRepository investigations, InvestigationService service, PastIncidents past, VisitorLimit limit) {
        this.incidents = incidents;
        this.investigations = investigations;
        this.service = service;
        this.past = past;
        this.limit = limit;
    }

    record Row(String id, String title, String symptom, Integer startsAtSecond, List<Double[]> responseTime, List<Double[]> errorRate,
               Investigation.Status status, Cause cause, Boolean right) {}

    record Details(Incident incident, Investigation investigation, Cause knownCause, String knownChange) {}

    record NewChange(@NotBlank @Size(max = 120) String title, @NotBlank @Size(max = 3000) String diff) {}

    record NewIncident(@NotBlank @Size(max = 120) String title, @NotBlank @Size(max = 500) String symptom,
                       @NotBlank @Size(max = 60_000) String log, @Size(max = 8) List<@Valid @NotNull NewChange> changes) {}

    @GetMapping("/incidents")
    List<Row> list() {
        Map<String, Investigation> latest = investigations.latestFinished().stream().collect(Collectors.toMap(Investigation::incidentId, v -> v));
        return incidents.recorded().stream().map(i -> {
            Investigation v = latest.get(i.id());
            Boolean right = v == null || v.report() == null ? null : isRight(v.report(), incidents.answer(i.id()).orElseThrow());
            return new Row(i.id(), i.title(), i.symptom(), i.startsAtSecond(), i.metrics().get("response_time_p95_ms"), i.metrics().get("error_rate_percent"),
                    v == null ? null : v.status(), v == null || v.report() == null ? null : v.report().cause(), right);
        }).toList();
    }

    @GetMapping("/incidents/{id}")
    Details details(@PathVariable String id) {
        Incident incident = find(id);
        Investigation latest = investigations.latest(id).orElse(null);
        Optional<IncidentRepository.Answer> answer = incidents.answer(id);
        return new Details(incident, latest, answer.map(IncidentRepository.Answer::cause).orElse(null), answer.map(IncidentRepository.Answer::changeId).orElse(null));
    }

    @PostMapping("/incidents")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> add(@Valid @RequestBody NewIncident n, HttpServletRequest request) {
        limit.check(request.getRemoteAddr(), "add");
        List<String> log = LogCleaner.clean(n.log()).lines().filter(l -> !l.isBlank()).map(l -> l.length() > 1000 ? l.substring(0, 1000) : l).limit(3000).toList();
        List<NewChange> changes = n.changes() == null ? List.of() : n.changes();
        Incident incident = new Incident(UUID.randomUUID().toString(), LogCleaner.clean(n.title().strip()), LogCleaner.clean(n.symptom().strip()), null, Map.of(),
                IntStream.range(0, changes.size()).mapToObj(i -> new Change("CHANGE-" + (i + 1), LogCleaner.clean(changes.get(i).title().strip()), null,
                        LogCleaner.clean(changes.get(i).diff()))).toList(), log, true);
        incidents.save(incident, null);
        return Map.of("id", incident.id());
    }

    @PostMapping("/incidents/{id}/investigations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, UUID> investigate(@PathVariable String id, HttpServletRequest request) {
        Incident incident = find(id);
        limit.check(request.getRemoteAddr(), "investigate");
        return Map.of("id", service.start(incident));
    }

    @GetMapping("/investigations/{id}")
    Investigation investigation(@PathVariable UUID id) {
        return investigations.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such investigation."));
    }

    @GetMapping("/past-incidents")
    Collection<PastIncident> pastIncidents() {
        return past.all();
    }

    /** The measured accuracy, written by Evaluation. */
    @GetMapping(value = "/evaluation", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClassPathResource> evaluation() {
        ClassPathResource file = new ClassPathResource("evaluation.json");
        return file.exists() ? ResponseEntity.ok(file) : ResponseEntity.notFound().build();
    }

    private Incident find(String id) {
        return incidents.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such incident. Incidents added by visitors are deleted after a day."));
    }

    private static boolean isRight(Report report, IncidentRepository.Answer answer) {
        return report.cause() == answer.cause() && Evaluation.changeRight(report, answer.changeId());
    }
}
