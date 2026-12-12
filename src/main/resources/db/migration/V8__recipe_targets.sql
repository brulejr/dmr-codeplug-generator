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

-- Step 3f (ADR-0028): a recipe has one or more targets, each a target plugin with one of its
-- device profiles, in the owner's order; every generation run records the one it wrote for.

CREATE TABLE recipe_target (
    recipe_id         BIGINT       NOT NULL REFERENCES recipe (id) ON DELETE CASCADE,
    position          INTEGER      NOT NULL,
    target_plugin_id  VARCHAR(100) NOT NULL,
    device_profile_id VARCHAR(100) NOT NULL,
    PRIMARY KEY (recipe_id, position),
    CONSTRAINT recipe_target_once UNIQUE (recipe_id, target_plugin_id, device_profile_id)
);

INSERT INTO recipe_target (recipe_id, position, target_plugin_id, device_profile_id)
SELECT id, 0, target_plugin_id, device_profile_id FROM recipe;

ALTER TABLE recipe DROP COLUMN target_plugin_id, DROP COLUMN device_profile_id;

-- Existing runs take their target from the recipe they snapshotted.
ALTER TABLE generation_run ADD COLUMN target_plugin_id VARCHAR(100), ADD COLUMN device_profile_id VARCHAR(100);
UPDATE generation_run
SET target_plugin_id  = COALESCE(recipe_snapshot ->> 'targetPluginId', 'unknown'),
    device_profile_id = COALESCE(recipe_snapshot ->> 'deviceProfileId', 'unknown');
ALTER TABLE generation_run ALTER COLUMN target_plugin_id SET NOT NULL, ALTER COLUMN device_profile_id SET NOT NULL;
