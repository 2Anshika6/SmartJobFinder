ALTER TABLE pipeline_run ADD COLUMN heartbeat_at timestamptz;
UPDATE pipeline_run SET heartbeat_at = started_at;
ALTER TABLE pipeline_run ALTER COLUMN heartbeat_at SET DEFAULT now();
ALTER TABLE pipeline_run ALTER COLUMN heartbeat_at SET NOT NULL;
