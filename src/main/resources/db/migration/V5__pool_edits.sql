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

-- Pool editing (ADR-0022): each user's own layer of edits over the merged pool rows.

-- Rows added by hand: private, never matched by a source, values kept in the row itself.
ALTER TABLE repeater ADD COLUMN manual BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE simplex_channel ADD COLUMN manual BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE repeater ADD CHECK (NOT manual OR owner_id IS NOT NULL);
ALTER TABLE simplex_channel ADD CHECK (NOT manual OR owner_id IS NOT NULL);

-- fields: field name to edited value as text; a JSON null clears the field.
CREATE TABLE repeater_edit (
    account_id  BIGINT      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    repeater_id BIGINT      NOT NULL REFERENCES repeater (id) ON DELETE CASCADE,
    fields      JSONB       NOT NULL DEFAULT '{}',
    hidden      BOOLEAN     NOT NULL DEFAULT FALSE,
    -- The user's own talkgroup plan (repeater_plan_edit) replaces the sources' plan.
    plan_edited BOOLEAN     NOT NULL DEFAULT FALSE,
    updated_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, repeater_id)
);
CREATE INDEX repeater_edit_by_repeater ON repeater_edit (repeater_id);

CREATE TABLE repeater_plan_edit (
    account_id   BIGINT   NOT NULL,
    repeater_id  BIGINT   NOT NULL,
    talkgroup_id BIGINT   NOT NULL REFERENCES talkgroup (id) ON DELETE CASCADE,
    timeslot     SMALLINT NOT NULL CHECK (timeslot IN (1, 2)),
    PRIMARY KEY (account_id, repeater_id, talkgroup_id, timeslot),
    FOREIGN KEY (account_id, repeater_id) REFERENCES repeater_edit (account_id, repeater_id) ON DELETE CASCADE
);

CREATE TABLE simplex_edit (
    account_id         BIGINT      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    simplex_channel_id BIGINT      NOT NULL REFERENCES simplex_channel (id) ON DELETE CASCADE,
    fields             JSONB       NOT NULL DEFAULT '{}',
    hidden             BOOLEAN     NOT NULL DEFAULT FALSE,
    updated_at         TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, simplex_channel_id)
);
CREATE INDEX simplex_edit_by_channel ON simplex_edit (simplex_channel_id);
