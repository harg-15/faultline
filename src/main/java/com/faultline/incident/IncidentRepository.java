package com.faultline.incident;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class IncidentRepository {
    /** The right answer for a recorded incident. Kept apart from Incident so it can't slip into a prompt. */
    public record Answer(Cause cause, String changeId) {}

    private final JdbcClient db;
    private final ObjectMapper json;

    IncidentRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public void save(Incident i, Answer answer) {
        db.sql("""
                INSERT INTO incidents (id, title, symptom, starts_at_second, metrics, changes, log, answer_cause, answer_change_id, from_visitor)
                VALUES (:id, :title, :symptom, :starts, :metrics::jsonb, :changes::jsonb, :log::jsonb, :cause, :change, :visitor)
                ON CONFLICT (id) DO UPDATE SET title = excluded.title, symptom = excluded.symptom,
                    starts_at_second = excluded.starts_at_second, metrics = excluded.metrics, changes = excluded.changes,
                    log = excluded.log, answer_cause = excluded.answer_cause, answer_change_id = excluded.answer_change_id""")
                .param("id", i.id()).param("title", i.title()).param("symptom", i.symptom()).param("starts", i.startsAtSecond())
                .param("metrics", json.writeValueAsString(i.metrics())).param("changes", json.writeValueAsString(i.changes()))
                .param("log", json.writeValueAsString(i.log()))
                .param("cause", answer == null ? null : answer.cause().name()).param("change", answer == null ? null : answer.changeId())
                .param("visitor", i.fromVisitor()).update();
    }

    public Optional<Incident> find(String id) {
        return db.sql("SELECT * FROM incidents WHERE id = ?").param(id).query(this::read).optional();
    }

    /** The recorded incidents. Ones added by visitors are only reachable through their own link. */
    public List<Incident> recorded() {
        return db.sql("SELECT * FROM incidents WHERE NOT from_visitor ORDER BY title").query(this::read).list();
    }

    public Optional<Answer> answer(String id) {
        return db.sql("SELECT answer_cause, answer_change_id FROM incidents WHERE id = ? AND answer_cause IS NOT NULL").param(id)
                .query((rs, n) -> new Answer(Cause.valueOf(rs.getString(1)), rs.getString(2))).optional();
    }

    public int deleteVisitorIncidentsOlderThanADay() {
        return db.sql("DELETE FROM incidents WHERE from_visitor AND created_at < now() - interval '1 day'").update();
    }

    private Incident read(ResultSet rs, int row) throws SQLException {
        return new Incident(rs.getString("id"), rs.getString("title"), rs.getString("symptom"), (Integer) rs.getObject("starts_at_second"),
                json.readValue(rs.getString("metrics"), new TypeReference<Map<String, List<Double[]>>>() {}),
                json.readValue(rs.getString("changes"), new TypeReference<List<Change>>() {}),
                json.readValue(rs.getString("log"), new TypeReference<List<String>>() {}),
                rs.getBoolean("from_visitor"));
    }
}
