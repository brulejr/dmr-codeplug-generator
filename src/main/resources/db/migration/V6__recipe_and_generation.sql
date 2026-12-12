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

-- Step 1g: recipes and their generation runs (PLAN.md §5.7, §6.1, ADR-0009, ADR-0010, ADR-0024).

CREATE TABLE recipe (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id          BIGINT       NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    name              VARCHAR(100) NOT NULL,
    target_plugin_id  VARCHAR(100) NOT NULL,
    device_profile_id VARCHAR(100) NOT NULL,
    -- {selection, expansion, transforms}; old versions are migrated in code (ADR-0009).
    spec              JSONB        NOT NULL,
    spec_version      INTEGER      NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL
);
CREATE UNIQUE INDEX recipe_name_owned ON recipe (owner_id, lower(name));

CREATE TABLE generation_run (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Kept when the recipe is deleted: the snapshot says what the run used.
    recipe_id       BIGINT       REFERENCES recipe (id) ON DELETE SET NULL,
    owner_id        BIGINT       NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    recipe_name     VARCHAR(100) NOT NULL,
    status          VARCHAR(10)  NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'EXPIRED')),
    started_at      TIMESTAMPTZ  NOT NULL,
    finished_at     TIMESTAMPTZ,
    recipe_snapshot JSONB        NOT NULL,
    artifact_path   VARCHAR(500),
    report_counts   JSONB        NOT NULL DEFAULT '{}',
    error           VARCHAR(2000)
);
CREATE INDEX generation_run_by_owner ON generation_run (owner_id, id DESC);
CREATE INDEX generation_run_by_recipe ON generation_run (recipe_id, id DESC);
