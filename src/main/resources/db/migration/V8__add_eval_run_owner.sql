-- Historical runs have no trustworthy execution identity.
ALTER TABLE eval_run ADD COLUMN user_id BIGINT NULL;
