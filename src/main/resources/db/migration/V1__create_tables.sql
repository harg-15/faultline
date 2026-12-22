CREATE EXTENSION IF NOT EXISTS vector;

-- One production problem: what people noticed, plus the logs, metrics and changes around it.
CREATE TABLE incidents (
    id               text PRIMARY KEY,
    title            text NOT NULL,
    symptom          text NOT NULL,
    starts_at_second int,
    metrics          jsonb NOT NULL,
    changes          jsonb NOT NULL,
    log              jsonb NOT NULL,
    -- Known only for the recorded incidents. Used to score answers, never shown to the AI.
    answer_cause     text,
    answer_change_id text,
    from_visitor     boolean NOT NULL DEFAULT false,
    created_at       timestamptz NOT NULL DEFAULT now()
);

-- One attempt to explain an incident.
CREATE TABLE investigations (
    id           uuid PRIMARY KEY,
    incident_id  text NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    status       text NOT NULL,
    model        text NOT NULL,
    steps        jsonb NOT NULL DEFAULT '[]',
    report       jsonb,
    problem      text,
    created_at   timestamptz NOT NULL DEFAULT now(),
    finished_at  timestamptz
);
CREATE INDEX investigations_by_incident ON investigations (incident_id, created_at DESC);
CREATE INDEX investigations_by_time ON investigations (created_at);
-- The same incident can't be investigated twice at the same moment.
CREATE UNIQUE INDEX one_running_per_incident ON investigations (incident_id) WHERE status = 'RUNNING';

-- Past incidents with their embeddings. The columns are the ones Spring AI's PgVectorStore expects.
CREATE TABLE vector_store (
    id        uuid PRIMARY KEY,
    content   text,
    metadata  json,
    embedding vector(768)
);
CREATE INDEX vector_store_nearest ON vector_store USING hnsw (embedding vector_cosine_ops);
