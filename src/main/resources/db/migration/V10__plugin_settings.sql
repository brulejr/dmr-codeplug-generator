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

-- Plugins switched on and off at runtime by an admin (ADR-0035, ADR-0037). No row means on.
CREATE TABLE plugin_setting (
    plugin_id  VARCHAR(100) PRIMARY KEY,
    enabled    BOOLEAN      NOT NULL,
    changed_by BIGINT       REFERENCES account (id) ON DELETE SET NULL,
    changed_at TIMESTAMPTZ  NOT NULL
);

-- A scheduled run of a source whose plugin is switched off is recorded as skipped.
ALTER TABLE source_run DROP CONSTRAINT source_run_status_check;
ALTER TABLE source_run ADD CONSTRAINT source_run_status_check CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED'));
