CREATE TABLE hospitals (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	name VARCHAR(255) NOT NULL,
	registration_number TEXT NOT NULL,
	city VARCHAR(255) NOT NULL,
	status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
	created_by_account_id UUID NOT NULL,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	decided_at TIMESTAMPTZ,
	CONSTRAINT fk_hospitals_created_by_account FOREIGN KEY (created_by_account_id) REFERENCES accounts (id),
	CONSTRAINT chk_hospitals_status CHECK (status IN ('PENDING', 'ACTIVE', 'REJECTED'))
);

CREATE INDEX idx_hospitals_status ON hospitals (status);
CREATE INDEX idx_hospitals_created_by_account_id ON hospitals (created_by_account_id);

CREATE TABLE hospital_staff (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	hospital_id UUID NOT NULL,
	account_id UUID NOT NULL,
	full_name VARCHAR(255) NOT NULL,
	role VARCHAR(20) NOT NULL,
	status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	removed_at TIMESTAMPTZ,
	CONSTRAINT fk_hospital_staff_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals (id),
	CONSTRAINT fk_hospital_staff_account FOREIGN KEY (account_id) REFERENCES accounts (id),
	CONSTRAINT chk_hospital_staff_role CHECK (role IN ('HOSPITAL_ADMIN', 'DOCTOR', 'NURSE', 'LAB_TECH', 'FRONT_DESK')),
	CONSTRAINT chk_hospital_staff_status CHECK (status IN ('ACTIVE', 'REMOVED'))
);

CREATE UNIQUE INDEX uq_hospital_staff_active_hospital_account
	ON hospital_staff (hospital_id, account_id)
	WHERE status = 'ACTIVE';

CREATE INDEX idx_hospital_staff_hospital_id ON hospital_staff (hospital_id);
CREATE INDEX idx_hospital_staff_account_id ON hospital_staff (account_id);

ALTER TABLE profiles
	ADD CONSTRAINT fk_profiles_created_by_hospital
	FOREIGN KEY (created_by_hospital_id) REFERENCES hospitals (id);
