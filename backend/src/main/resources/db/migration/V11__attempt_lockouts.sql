CREATE TABLE attempt_lockouts (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	scope VARCHAR(40) NOT NULL,
	subject_key VARCHAR(128) NOT NULL,
	failed_count INT NOT NULL DEFAULT 0,
	locked_until TIMESTAMPTZ,
	updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT uk_attempt_lockouts_scope_subject_key UNIQUE (scope, subject_key),
	CONSTRAINT chk_attempt_lockouts_failed_count_non_negative CHECK (failed_count >= 0),
	CONSTRAINT chk_attempt_lockouts_scope_not_blank CHECK (char_length(trim(scope)) > 0),
	CONSTRAINT chk_attempt_lockouts_subject_key_not_blank CHECK (char_length(trim(subject_key)) > 0)
);
