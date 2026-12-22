package com.faultline.investigation;

import com.faultline.investigation.Investigation.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class InvestigationRepository {
    private final JdbcClient db;
    private final ObjectMapper json;

    InvestigationRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    /** @throws org.springframework.dao.DuplicateKeyException if this incident is already being investigated */
    public UUID start(String incidentId, String model) {
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO investigations (id, incident_id, status, model) VALUES (?, ?, 'RUNNING', ?)").params(id, incidentId, model).update();
        return id;
    }

    public void addStep(UUID id, Step step) {
        db.sql("UPDATE investigations SET steps = steps || ?::jsonb WHERE id = ?").params(json.writeValueAsString(List.of(step)), id).update();
    }

    public void finish(UUID id, Status status, Report report, String problem) {
        db.sql("UPDATE investigations SET status = ?, report = ?::jsonb, problem = ?, finished_at = now() WHERE id = ? AND status = 'RUNNING'")
                .params(status.name(), report == null ? null : json.writeValueAsString(report), problem, id).update();
    }

    /** A restart kills whatever was running. Without this, those would look busy forever. */
    public int failInterrupted() {
        return db.sql("UPDATE investigations SET status = 'FAILED', problem = 'The server restarted while this was running. Run it again.', finished_at = now() WHERE status = 'RUNNING'").update();
    }

    public Optional<Investigation> find(UUID id) {
        return db.sql("SELECT * FROM investigations WHERE id = ?").param(id).query(this::read).optional();
    }

    public Optional<Investigation> latest(String incidentId) {
        return db.sql("SELECT * FROM investigations WHERE incident_id = ? ORDER BY created_at DESC LIMIT 1").param(incidentId).query(this::read).optional();
    }

    /** The latest finished attempt of every recorded incident. */
    public List<Investigation> latestFinished() {
        return db.sql("""
                SELECT DISTINCT ON (v.incident_id) v.* FROM investigations v JOIN incidents i ON i.id = v.incident_id
                WHERE NOT i.from_visitor AND v.status IN ('DONE', 'REJECTED') ORDER BY v.incident_id, v.created_at DESC""").query(this::read).list();
    }

    public int startedInLastDay() {
        return db.sql("SELECT count(*) FROM investigations WHERE created_at > now() - interval '1 day'").query(Integer.class).single();
    }

    /** Adds a finished investigation that was run earlier, so a new site isn't empty. */
    public void restore(Investigation v) {
        db.sql("""
                INSERT INTO investigations (id, incident_id, status, model, steps, report, problem, created_at, finished_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?) ON CONFLICT (id) DO NOTHING""")
                .params(v.id(), v.incidentId(), v.status().name(), v.model(), json.writeValueAsString(v.steps()), json.writeValueAsString(v.report()),
                        v.problem(), v.createdAt().atOffset(java.time.ZoneOffset.UTC), v.finishedAt().atOffset(java.time.ZoneOffset.UTC)).update();
    }

    private Investigation read(ResultSet rs, int row) throws SQLException {
        String report = rs.getString("report");
        OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
        return new Investigation(rs.getObject("id", UUID.class), rs.getString("incident_id"), Status.valueOf(rs.getString("status")), rs.getString("model"),
                json.readValue(rs.getString("steps"), new TypeReference<List<Step>>() {}), report == null ? null : json.readValue(report, Report.class),
                rs.getString("problem"), rs.getObject("created_at", OffsetDateTime.class).toInstant(), finished == null ? null : finished.toInstant());
    }
}
