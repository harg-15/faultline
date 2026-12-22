package com.faultline.investigation;

import com.faultline.incident.Incident;
import com.faultline.incident.IncidentRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.*;

/** Runs investigations in the background, because one takes longer than a web request should. */
@Service
public class InvestigationService {
    private static final Logger log = LoggerFactory.getLogger(InvestigationService.class);
    private final InvestigationRepository investigations;
    private final IncidentRepository incidents;
    private final Investigator investigator;
    private final String model;
    private final int perDay;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(10));

    InvestigationService(InvestigationRepository investigations, IncidentRepository incidents, Investigator investigator,
                         @Value("${spring.ai.openai.chat.model}") String model, @Value("${faultline.limit.per-day}") int perDay) {
        this.investigations = investigations;
        this.incidents = incidents;
        this.investigator = investigator;
        this.model = model;
        this.perDay = perDay;
    }

    public static class LimitReached extends RuntimeException {
        public LimitReached(String message) { super(message); }
    }

    public UUID start(Incident incident) {
        if (investigations.startedInLastDay() >= perDay) {
            throw new LimitReached("Today's free AI limit is used up. You can still read the finished reports. Try again tomorrow.");
        }
        UUID id = investigations.start(incident.id(), model);
        try {
            workers.execute(() -> run(id, incident));
        } catch (RejectedExecutionException e) {
            investigations.finish(id, Investigation.Status.FAILED, null, "Too many investigations are waiting. Try again in a minute.");
        }
        return id;
    }

    private void run(UUID id, Incident incident) {
        try {
            Investigator.Result result = investigator.investigate(incident, true, step -> investigations.addStep(id, step));
            boolean ok = result.problems().isEmpty();
            investigations.finish(id, ok ? Investigation.Status.DONE : Investigation.Status.REJECTED, result.report(),
                    ok ? null : String.join("\n", result.problems()));
        } catch (Exception e) {
            log.warn("Investigation {} of {} failed", id, incident.id(), e);
            investigations.finish(id, Investigation.Status.FAILED, null, explain(e));
        }
    }

    /** What a visitor should read. Details stay in the server log. */
    static String explain(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String name = t.getClass().getSimpleName();
            if (name.equals("RateLimitException") || name.equals("TooManyRequests") || name.equals("InternalServerException") || name.equals("ServiceUnavailable")) return "The AI service is busy or its free limit is used up. Try again in a few minutes.";
            if (name.equals("OpenAIIoException") || t instanceof java.io.IOException) return "The AI service did not answer. Try again in a few minutes.";
        }
        return "The AI service returned an error. Try again in a few minutes.";
    }

    @EventListener(ApplicationReadyEvent.class)
    void cleanUpAfterRestart() {
        int interrupted = investigations.failInterrupted();
        if (interrupted > 0) log.info("Marked {} interrupted investigations as failed", interrupted);
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    void deleteOldVisitorIncidents() {
        incidents.deleteVisitorIncidentsOlderThanADay();
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }
}
