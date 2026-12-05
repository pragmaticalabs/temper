-- Design 11.1 names the tables and, for records and blobs, their columns. Every column marked GUESS is not named by the design:
-- it is derived from the controller core's types (v2/temper-controller) and is S3's to confirm.

-- GUESS (all columns): the Submission fields (immutable since submit, VR1), last_seq and the TicketState; state holds the
-- state name (WAITING, OFFERED, RUNNING, SEALED, INGESTED), state_detail the variant's fields as JSON.
CREATE TABLE tickets (
    id TEXT PRIMARY KEY,
    spec JSONB NOT NULL,
    priority INTEGER NOT NULL,
    submitted_at TIMESTAMPTZ NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    budget BIGINT NOT NULL,
    pin TEXT,
    source TEXT NOT NULL,
    dedup_key TEXT,
    last_seq BIGINT NOT NULL,
    state TEXT NOT NULL,
    state_detail JSONB
);

-- Named by the design (id, hash, jsonb): insert-only. The column named jsonb is called body here: GUESS (a column named after its type).
CREATE TABLE records (
    id TEXT PRIMARY KEY,
    hash TEXT NOT NULL,
    body JSONB NOT NULL
);

-- GUESS (all columns): the Host fields (v2/temper-controller Host): state, hNominal, epoch, last_poll, tunnel, report.
CREATE TABLE hosts (
    name TEXT PRIMARY KEY,
    state TEXT NOT NULL,
    h_nominal BIGINT NOT NULL,
    epoch BIGINT,
    last_poll TIMESTAMPTZ,
    tunnel JSONB,
    report JSONB
);

-- GUESS (all columns): design 11.1 gives the routes (POST and GET /api/v1/accepts, query pr and sha), not the row.
CREATE TABLE accepts (
    id BIGSERIAL PRIMARY KEY,
    pr BIGINT NOT NULL,
    sha TEXT NOT NULL,
    accepted_at TIMESTAMPTZ NOT NULL,
    detail JSONB
);

-- GUESS (all columns): POST /api/v1/lanes/{l}/prio sets a lane's priority class.
CREATE TABLE lane_prio (
    lane TEXT PRIMARY KEY,
    priority INTEGER NOT NULL
);

-- Named by the design: sha256, bytea, size, last_ref_at. The column named bytea is called content here: GUESS.
CREATE TABLE blobs (
    sha256 TEXT PRIMARY KEY,
    content BYTEA NOT NULL,
    size BIGINT NOT NULL,
    last_ref_at TIMESTAMPTZ NOT NULL
);

-- Insert-only; the fields are AdminAct's (v2/temper-protocol): at, verb, target, key, cause. GUESS: the surrogate id, the column
-- types and the names acted_at and key_name (at and key are SQL keywords).
CREATE TABLE admin_acts (
    id BIGSERIAL PRIMARY KEY,
    acted_at TIMESTAMPTZ NOT NULL,
    verb TEXT NOT NULL,
    target TEXT NOT NULL,
    key_name TEXT NOT NULL,
    cause TEXT NOT NULL
);
