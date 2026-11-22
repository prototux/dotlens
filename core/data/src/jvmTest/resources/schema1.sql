-- The P4 database (schema 1), from the .sq files at commit 74ad0f6, for the migration test.
CREATE TABLE ai_session (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    backend TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    started_at_ms INTEGER NOT NULL,
    ended_at_ms INTEGER
);
CREATE TABLE ai_turn (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id INTEGER NOT NULL REFERENCES ai_session(id) ON DELETE CASCADE,
    turn_id INTEGER NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('ask', 'reply', 'skill', 'prompt')),
    text TEXT NOT NULL,
    skill_json TEXT,
    created_at_ms INTEGER NOT NULL
);
CREATE INDEX ai_turn_session ON ai_turn(session_id, id);
CREATE TABLE suggestion (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    text TEXT NOT NULL UNIQUE,
    pinned INTEGER NOT NULL DEFAULT 0,
    use_count INTEGER NOT NULL DEFAULT 0,
    last_used_ms INTEGER,
    created_at_ms INTEGER NOT NULL
);
CREATE TABLE health_sample (
    metric TEXT NOT NULL,
    start_ms INTEGER NOT NULL,
    period_ms INTEGER NOT NULL,
    avg REAL NOT NULL,
    max REAL,
    min REAL,
    PRIMARY KEY (metric, start_ms, period_ms)
);
CREATE TABLE unknown_frame (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    at_ms INTEGER NOT NULL,
    model TEXT NOT NULL,
    channel INTEGER NOT NULL,
    command INTEGER,
    firmware TEXT,
    raw BLOB NOT NULL
);
PRAGMA user_version = 1;
