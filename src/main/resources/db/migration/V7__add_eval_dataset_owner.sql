-- Old HTTP endpoints did not record a trustworthy creator. Do not infer ownership from KB links.
ALTER TABLE eval_dataset
    ADD COLUMN user_id BIGINT NULL COMMENT 'Authenticated owner; NULL historical rows require manual audit',
    ADD INDEX idx_eval_dataset_user_id (user_id);
