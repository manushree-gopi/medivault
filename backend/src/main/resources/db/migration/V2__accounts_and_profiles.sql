CREATE TABLE accounts (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	mobile VARCHAR(10) NOT NULL,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	last_login_at TIMESTAMPTZ,
	CONSTRAINT uk_accounts_mobile UNIQUE (mobile),
	CONSTRAINT chk_accounts_mobile_10_digits CHECK (mobile ~ '^[0-9]{10}$')
);

CREATE TABLE profiles (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	mv_id VARCHAR(64) NOT NULL,
	full_name VARCHAR(255) NOT NULL,
	dob DATE NOT NULL,
	gender VARCHAR(10) NOT NULL,
	relation VARCHAR(50),
	contact_mobile VARCHAR(15) NOT NULL,
	status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
	aadhaar_last4 VARCHAR(4),
	aadhaar_hash VARCHAR(128),
	created_by_hospital_id UUID,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT uk_profiles_mv_id UNIQUE (mv_id),
	CONSTRAINT uk_profiles_aadhaar_hash UNIQUE (aadhaar_hash),
	CONSTRAINT chk_profiles_gender CHECK (gender IN ('MALE', 'FEMALE', 'OTHER')),
	CONSTRAINT chk_profiles_status CHECK (status IN ('UNCLAIMED', 'ACTIVE')),
	CONSTRAINT chk_profiles_aadhaar_last4_4_digits CHECK (aadhaar_last4 IS NULL OR aadhaar_last4 ~ '^[0-9]{4}$')
);

CREATE INDEX idx_profiles_contact_mobile ON profiles (contact_mobile);

CREATE TABLE profile_access (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	profile_id UUID NOT NULL,
	account_id UUID NOT NULL,
	role VARCHAR(20) NOT NULL,
	can_generate_qr BOOLEAN NOT NULL DEFAULT FALSE,
	status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
	granted_by_account_id UUID,
	granted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	revoked_at TIMESTAMPTZ,
	CONSTRAINT fk_profile_access_profile FOREIGN KEY (profile_id) REFERENCES profiles (id),
	CONSTRAINT fk_profile_access_account FOREIGN KEY (account_id) REFERENCES accounts (id),
	CONSTRAINT fk_profile_access_granted_by_account FOREIGN KEY (granted_by_account_id) REFERENCES accounts (id),
	CONSTRAINT chk_profile_access_role CHECK (role IN ('OWNER', 'GUARDIAN', 'FAMILY', 'VIEWER')),
	CONSTRAINT chk_profile_access_status CHECK (status IN ('ACTIVE', 'REVOKED'))
);

CREATE UNIQUE INDEX uq_profile_access_active_account_profile
	ON profile_access (profile_id, account_id)
	WHERE status = 'ACTIVE';

CREATE UNIQUE INDEX uq_profile_access_active_owner
	ON profile_access (profile_id)
	WHERE status = 'ACTIVE' AND role = 'OWNER';

CREATE INDEX idx_profile_access_profile_id ON profile_access (profile_id);
CREATE INDEX idx_profile_access_account_id ON profile_access (account_id);

CREATE TABLE otp_requests (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	mobile VARCHAR(15) NOT NULL,
	otp_hash VARCHAR(128) NOT NULL,
	expires_at TIMESTAMPTZ NOT NULL,
	attempts INTEGER NOT NULL DEFAULT 0,
	consumed_at TIMESTAMPTZ,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT chk_otp_requests_attempts_non_negative CHECK (attempts >= 0)
);

CREATE INDEX idx_otp_requests_mobile ON otp_requests (mobile);

CREATE TABLE refresh_tokens (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	account_id UUID NOT NULL,
	token_hash VARCHAR(128) NOT NULL,
	expires_at TIMESTAMPTZ NOT NULL,
	revoked_at TIMESTAMPTZ,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT fk_refresh_tokens_account FOREIGN KEY (account_id) REFERENCES accounts (id),
	CONSTRAINT uk_refresh_tokens_token_hash UNIQUE (token_hash)
);

CREATE INDEX idx_refresh_tokens_account_id ON refresh_tokens (account_id);
