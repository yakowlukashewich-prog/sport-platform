ALTER TABLE competitions ADD COLUMN submission_token UUID;
ALTER TABLE competitions ADD CONSTRAINT competition_submission_unique UNIQUE (organization_id, submission_token);
