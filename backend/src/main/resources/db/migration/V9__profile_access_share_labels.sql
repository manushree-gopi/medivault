ALTER TABLE profile_access
	ADD COLUMN shared_name VARCHAR(100),
	ADD COLUMN shared_relation VARCHAR(20),
	ADD CONSTRAINT chk_profile_access_shared_name
		CHECK (shared_name IS NULL OR (char_length(trim(shared_name)) > 0 AND char_length(shared_name) <= 100)),
	ADD CONSTRAINT chk_profile_access_shared_relation
		CHECK (shared_relation IS NULL OR shared_relation IN ('FATHER', 'MOTHER', 'SPOUSE', 'SON', 'DAUGHTER', 'BROTHER', 'SISTER', 'OTHER'));
