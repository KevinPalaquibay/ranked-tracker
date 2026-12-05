-- Ranked-Tracker schema (Postgres).
-- rp_snapshots is the raw truth. sessions, games and predictions are projections rebuilt from it
-- by replaying snapshots through the engine; game_labels and commentary are never rebuilt.

CREATE TABLE players (
    id          BIGSERIAL PRIMARY KEY,
    name        TEXT        NOT NULL UNIQUE,
    platform    TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE rp_snapshots (
    id           BIGSERIAL PRIMARY KEY,
    player_id    BIGINT      NOT NULL REFERENCES players (id),
    captured_at  TIMESTAMPTZ NOT NULL,
    rp           INTEGER,
    rank_name    TEXT,
    rank_div     SMALLINT,
    online       BOOLEAN,
    in_match     BOOLEAN,
    state        TEXT,
    state_since  TIMESTAMPTZ,
    source       TEXT        NOT NULL DEFAULT 'poll',
    raw          JSONB,
    -- One reading per player per poll tick: retries and a second poller can't duplicate rows.
    CONSTRAINT uq_snapshot_tick UNIQUE (player_id, captured_at)
);
CREATE INDEX ix_snapshots_captured_at ON rp_snapshots (captured_at);

CREATE TABLE sessions (
    id              BIGSERIAL PRIMARY KEY,
    player_id       BIGINT      NOT NULL REFERENCES players (id),
    session_key     TEXT        NOT NULL,
    started_at      TIMESTAMPTZ NOT NULL,
    ended_at        TIMESTAMPTZ,
    start_rp        INTEGER     NOT NULL,
    current_rp      INTEGER     NOT NULL,
    peak_rp         INTEGER     NOT NULL,
    low_rp          INTEGER     NOT NULL,
    ranked_games    INTEGER     NOT NULL DEFAULT 0,
    unranked_games  INTEGER     NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_session_key UNIQUE (player_id, session_key)
);
-- At most one open session per player. A partial unique index: Postgres can do this, MySQL can't.
CREATE UNIQUE INDEX uq_one_open_session ON sessions (player_id) WHERE ended_at IS NULL;

CREATE TABLE games (
    id                BIGSERIAL PRIMARY KEY,
    player_id         BIGINT      NOT NULL REFERENCES players (id),
    game_key          TEXT        NOT NULL,
    session_key       TEXT,
    status            TEXT        NOT NULL CHECK (status IN ('in_match', 'resolved')),
    started_at        TIMESTAMPTZ,
    ended_at          TIMESTAMPTZ,
    rp_before         INTEGER,
    rp_after          INTEGER,
    delta             INTEGER,
    ranked            BOOLEAN,
    in_match_seconds  INTEGER,
    evidence          TEXT,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_game_key UNIQUE (player_id, game_key)
);
CREATE INDEX ix_games_ended_at ON games (ended_at);

-- Ground truth from end-of-match photos. Survives rebuilds because it is keyed by game_key.
CREATE TABLE game_labels (
    player_id   BIGINT      NOT NULL REFERENCES players (id),
    game_key    TEXT        NOT NULL,
    placement   SMALLINT    CHECK (placement BETWEEN 1 AND 20),
    kills       SMALLINT    CHECK (kills >= 0),
    note        TEXT,
    labeled_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (player_id, game_key)
);

CREATE TABLE predictions (
    id               BIGSERIAL PRIMARY KEY,
    player_id        BIGINT           NOT NULL REFERENCES players (id),
    game_key         TEXT             NOT NULL,
    kind             TEXT             NOT NULL CHECK (kind IN ('CHECKPOINT', 'FINAL_ZONE_CLAIM')),
    elapsed_seconds  INTEGER          NOT NULL,
    probability      DOUBLE PRECISION NOT NULL CHECK (probability BETWEEN 0 AND 1),
    evidence         TEXT             NOT NULL,
    made_at          TIMESTAMPTZ      NOT NULL,
    outcome          BOOLEAN,
    resolved_at      TIMESTAMPTZ,
    CONSTRAINT uq_prediction UNIQUE (player_id, game_key, kind, elapsed_seconds)
);

CREATE TABLE commentary (
    id               BIGSERIAL PRIMARY KEY,
    dedupe_key       TEXT        NOT NULL UNIQUE,
    kind             TEXT        NOT NULL,
    session_key      TEXT,
    game_key         TEXT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    source           TEXT        NOT NULL CHECK (source IN ('model', 'template')),
    model            TEXT,
    style_version    TEXT,
    rejected_reason  TEXT,
    facts            TEXT        NOT NULL,
    text             TEXT        NOT NULL
);
CREATE INDEX ix_commentary_created_at ON commentary (created_at);
