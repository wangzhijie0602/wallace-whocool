ALTER TABLE background_tasks ADD COLUMN result_ref TEXT;

UPDATE background_tasks
SET result_ref = CASE WHEN kind = 'INVENTORY_DETAIL' THEN request #>> '{}' ELSE result #>> '{record,id}' END
WHERE status = 'SUCCEEDED' AND kind IN ('SALES', 'MARINADE', 'INVENTORY_DETAIL');

-- Older demand tasks stored the snapshot without the record ID. Only link unambiguous matches.
WITH candidates AS (
    SELECT task.id AS task_id, record.id AS record_id,
        count(*) OVER (PARTITION BY task.id) AS records_per_task,
        count(*) OVER (PARTITION BY record.id) AS tasks_per_record
    FROM background_tasks task
    JOIN demand_records record ON record.owner_id = task.owner_id AND record.account_id = task.account_id
        AND record.saved_at BETWEEN task.created_at AND task.finished_at AND record.snapshot = task.result
    WHERE task.kind = 'DEMAND_SUMMARY' AND task.status = 'SUCCEEDED'
)
UPDATE background_tasks task SET result_ref = candidates.record_id::text
FROM candidates
WHERE task.id = candidates.task_id AND candidates.records_per_task = 1 AND candidates.tasks_per_record = 1;

CREATE INDEX background_tasks_result_ref_idx
    ON background_tasks(owner_id, account_id, kind, result_ref, finished_at DESC)
    WHERE status = 'SUCCEEDED' AND result_ref IS NOT NULL;
