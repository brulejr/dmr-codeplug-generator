-- Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
--
-- Permission is hereby granted, free of charge, to any person obtaining a copy
-- of this software and associated documentation files (the "Software"), to deal
-- in the Software without restriction, including without limitation the rights
-- to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
-- copies of the Software, and to permit persons to whom the Software is
-- furnished to do so, subject to the following conditions:
--
-- The above copyright notice and this permission notice shall be included in all
-- copies or substantial portions of the Software.
--
-- THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
-- IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
-- FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
-- AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
-- LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
-- OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
-- SOFTWARE.

-- Step 1b: sources and their runs, and the pool (PLAN.md §6.1, ADR-0008, ADR-0012, ADR-0019).
-- A null owner_id means shared. Frequencies are the radio's, in hertz.

CREATE TABLE source (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    plugin_id  VARCHAR(100) NOT NULL,
    name       VARCHAR(100) NOT NULL,
    owner_id   BIGINT REFERENCES account (id) ON DELETE CASCADE,
    params     JSONB        NOT NULL DEFAULT '{}',
    schedule   VARCHAR(100),
    -- Field conflicts between sources go to the higher priority.
    priority   INTEGER      NOT NULL DEFAULT 0,
    enabled    BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ  NOT NULL
);
CREATE UNIQUE INDEX source_name_shared ON source (lower(name)) WHERE owner_id IS NULL;
CREATE UNIQUE INDEX source_name_owned ON source (owner_id, lower(name)) WHERE owner_id IS NOT NULL;

CREATE TABLE source_run (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_id   BIGINT      NOT NULL REFERENCES source (id) ON DELETE CASCADE,
    trigger     VARCHAR(10) NOT NULL CHECK (trigger IN ('SCHEDULE', 'MANUAL', 'UPLOAD')),
    status      VARCHAR(10) NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    started_by  BIGINT      REFERENCES account (id) ON DELETE SET NULL,
    started_at  TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ,
    counts      JSONB       NOT NULL DEFAULT '{}',
    warnings    JSONB       NOT NULL DEFAULT '[]',
    error       VARCHAR(2000),
    upload_name VARCHAR(255),
    upload_path VARCHAR(500)
);
CREATE INDEX source_run_by_source ON source_run (source_id, id DESC);

CREATE TABLE repeater (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id   BIGINT REFERENCES account (id) ON DELETE CASCADE,
    callsign   VARCHAR(20)  NOT NULL,
    name       VARCHAR(200) NOT NULL,
    rx_hz      BIGINT       NOT NULL CHECK (rx_hz > 0),
    tx_hz      BIGINT       NOT NULL CHECK (tx_hz > 0),
    mode       VARCHAR(5)   NOT NULL CHECK (mode IN ('DMR', 'FM', 'MIXED')),
    color_code SMALLINT CHECK (color_code BETWEEN 0 AND 15),
    rx_tone    VARCHAR(5) CHECK (rx_tone ~ '^(C[0-9]{3,4}|D[0-7]{3}[NI])$'),
    tx_tone    VARCHAR(5) CHECK (tx_tone ~ '^(C[0-9]{3,4}|D[0-7]{3}[NI])$'),
    lat        DOUBLE PRECISION CHECK (lat BETWEEN -90 AND 90),
    lon        DOUBLE PRECISION CHECK (lon BETWEEN -180 AND 180),
    city       VARCHAR(200),
    region     VARCHAR(200),
    country    CHAR(2),
    network    VARCHAR(100),
    status     VARCHAR(10)  NOT NULL CHECK (status IN ('ON_AIR', 'OFF_AIR', 'TESTING', 'UNKNOWN')),
    retired_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ  NOT NULL,
    CHECK ((lat IS NULL) = (lon IS NULL))
);
CREATE INDEX repeater_by_frequency ON repeater (rx_hz, tx_hz);

-- One source's own normalized values for a repeater; the repeater row holds the merged ones.
-- retired_at: the source stopped reporting it; the repeater is retired when every source has.
CREATE TABLE repeater_provenance (
    source_id    BIGINT       NOT NULL REFERENCES source (id) ON DELETE CASCADE,
    native_key   VARCHAR(200) NOT NULL,
    repeater_id  BIGINT       NOT NULL REFERENCES repeater (id) ON DELETE CASCADE,
    last_run_id  BIGINT       NOT NULL REFERENCES source_run (id) ON DELETE CASCADE,
    fields       JSONB        NOT NULL,
    last_seen_at TIMESTAMPTZ  NOT NULL,
    missed_runs  INTEGER      NOT NULL DEFAULT 0,
    retired_at   TIMESTAMPTZ,
    PRIMARY KEY (source_id, native_key)
);
CREATE INDEX repeater_provenance_by_repeater ON repeater_provenance (repeater_id);

CREATE TABLE talkgroup (
    id       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id BIGINT REFERENCES account (id) ON DELETE CASCADE,
    network  VARCHAR(100) NOT NULL,
    number   INTEGER      NOT NULL CHECK (number BETWEEN 1 AND 16777215),
    name     VARCHAR(200),
    category VARCHAR(100)
);
CREATE UNIQUE INDEX talkgroup_shared ON talkgroup (lower(network), number) WHERE owner_id IS NULL;
CREATE UNIQUE INDEX talkgroup_owned ON talkgroup (owner_id, lower(network), number) WHERE owner_id IS NOT NULL;

-- Each source's own talkgroup plan per repeater; a run replaces it for every repeater it reports.
CREATE TABLE talkgroup_assignment (
    repeater_id  BIGINT     NOT NULL REFERENCES repeater (id) ON DELETE CASCADE,
    talkgroup_id BIGINT     NOT NULL REFERENCES talkgroup (id) ON DELETE CASCADE,
    timeslot     SMALLINT   NOT NULL CHECK (timeslot IN (1, 2)),
    source_id    BIGINT     NOT NULL REFERENCES source (id) ON DELETE CASCADE,
    kind         VARCHAR(7) NOT NULL CHECK (kind IN ('STATIC', 'DYNAMIC')),
    last_run_id  BIGINT     NOT NULL REFERENCES source_run (id) ON DELETE CASCADE,
    PRIMARY KEY (repeater_id, talkgroup_id, timeslot, source_id)
);
CREATE INDEX talkgroup_assignment_by_source ON talkgroup_assignment (source_id, repeater_id);

CREATE TABLE simplex_channel (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id   BIGINT REFERENCES account (id) ON DELETE CASCADE,
    name       VARCHAR(200) NOT NULL,
    freq_hz    BIGINT       NOT NULL CHECK (freq_hz > 0),
    mode       VARCHAR(5)   NOT NULL CHECK (mode IN ('DMR', 'FM')),
    color_code SMALLINT CHECK (color_code BETWEEN 0 AND 15),
    rx_tone    VARCHAR(5) CHECK (rx_tone ~ '^(C[0-9]{3,4}|D[0-7]{3}[NI])$'),
    tx_tone    VARCHAR(5) CHECK (tx_tone ~ '^(C[0-9]{3,4}|D[0-7]{3}[NI])$'),
    retired_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ  NOT NULL
);
CREATE INDEX simplex_channel_by_frequency ON simplex_channel (freq_hz);

CREATE TABLE simplex_channel_provenance (
    source_id          BIGINT       NOT NULL REFERENCES source (id) ON DELETE CASCADE,
    native_key         VARCHAR(200) NOT NULL,
    simplex_channel_id BIGINT       NOT NULL REFERENCES simplex_channel (id) ON DELETE CASCADE,
    last_run_id        BIGINT       NOT NULL REFERENCES source_run (id) ON DELETE CASCADE,
    fields             JSONB        NOT NULL,
    last_seen_at       TIMESTAMPTZ  NOT NULL,
    missed_runs        INTEGER      NOT NULL DEFAULT 0,
    retired_at         TIMESTAMPTZ,
    PRIMARY KEY (source_id, native_key)
);
CREATE INDEX simplex_channel_provenance_by_channel ON simplex_channel_provenance (simplex_channel_id);
