ALTER TABLE document ADD COLUMN process_token VARCHAR(36) NULL COMMENT 'Fences stale queued and running processing attempts';
