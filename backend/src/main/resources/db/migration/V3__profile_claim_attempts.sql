ALTER TABLE profiles
	ADD COLUMN claim_attempts INT NOT NULL DEFAULT 0,
	ADD CONSTRAINT chk_profiles_claim_attempts_non_negative CHECK (claim_attempts >= 0);
