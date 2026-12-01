CREATE TABLE IF NOT EXISTS quiz (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    title      TEXT NOT NULL,
    created_at TEXT DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS question (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    quiz_id        INTEGER NOT NULL REFERENCES quiz(id) ON DELETE CASCADE,
    position       INTEGER NOT NULL,
    type           TEXT NOT NULL CHECK (type IN ('MCQ','TF','FIB')),
    text           TEXT NOT NULL,
    points         INTEGER NOT NULL,
    time_limit     INTEGER NOT NULL,
    correct_answer TEXT,
    allow_typos    INTEGER DEFAULT 0
);

CREATE TABLE IF NOT EXISTS choice (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    question_id INTEGER NOT NULL REFERENCES question(id) ON DELETE CASCADE,
    position    INTEGER NOT NULL,
    text        TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS accepted_answer (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    question_id INTEGER NOT NULL REFERENCES question(id) ON DELETE CASCADE,
    answer      TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS game_session (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    quiz_id    INTEGER REFERENCES quiz(id) ON DELETE SET NULL,
    quiz_title TEXT,
    pin        TEXT,
    played_at  TEXT DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS player_result (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id  INTEGER NOT NULL REFERENCES game_session(id) ON DELETE CASCADE,
    nickname    TEXT NOT NULL,
    final_score INTEGER NOT NULL,
    rank        INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS player_answer (
    id                INTEGER PRIMARY KEY AUTOINCREMENT,
    result_id         INTEGER NOT NULL REFERENCES player_result(id) ON DELETE CASCADE,
    question_position INTEGER NOT NULL,
    question_text     TEXT,
    given_answer      TEXT,
    is_correct        INTEGER NOT NULL,
    points            INTEGER NOT NULL
);
