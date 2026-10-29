ALTER TABLE catalog_pending_items
    ADD COLUMN action TEXT NOT NULL DEFAULT 'create' CHECK (action IN ('create','update')),
    ADD COLUMN base_version TEXT;
ALTER TABLE catalog_pending_items ADD CONSTRAINT catalog_pending_action_version CHECK (
    (action='create' AND base_version IS NULL) OR
    (action='update' AND base_version IS NOT NULL AND base_version ~ '^[0-9]{1,10}$')
);
