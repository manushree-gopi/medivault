CREATE TABLE hospital_patient_links (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	hospital_id UUID NOT NULL,
	profile_id UUID NOT NULL,
	status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
	linked_by_staff_id UUID NOT NULL,
	linked_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	unlinked_at TIMESTAMPTZ,
	CONSTRAINT fk_hospital_patient_links_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals (id),
	CONSTRAINT fk_hospital_patient_links_profile FOREIGN KEY (profile_id) REFERENCES profiles (id),
	CONSTRAINT fk_hospital_patient_links_linked_by_staff FOREIGN KEY (linked_by_staff_id) REFERENCES hospital_staff (id),
	CONSTRAINT chk_hospital_patient_links_status CHECK (status IN ('ACTIVE', 'UNLINKED'))
);

CREATE UNIQUE INDEX uq_hospital_patient_links_active_hospital_profile
	ON hospital_patient_links (hospital_id, profile_id)
	WHERE status = 'ACTIVE';

CREATE INDEX idx_hospital_patient_links_hospital_id ON hospital_patient_links (hospital_id);
CREATE INDEX idx_hospital_patient_links_profile_id ON hospital_patient_links (profile_id);

CREATE TABLE audit_logs (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	actor_account_id UUID,
	hospital_id UUID,
	profile_id UUID,
	action TEXT NOT NULL,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT fk_audit_logs_actor_account FOREIGN KEY (actor_account_id) REFERENCES accounts (id)
);

CREATE INDEX idx_audit_logs_actor_account_id ON audit_logs (actor_account_id);
CREATE INDEX idx_audit_logs_hospital_id ON audit_logs (hospital_id);
CREATE INDEX idx_audit_logs_profile_id ON audit_logs (profile_id);
CREATE INDEX idx_audit_logs_created_at ON audit_logs (created_at);

CREATE OR REPLACE FUNCTION prevent_audit_logs_mutation()
RETURNS TRIGGER AS $$
BEGIN
	RAISE EXCEPTION 'audit_logs is append-only; % is not allowed', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_logs_append_only
	BEFORE UPDATE OR DELETE ON audit_logs
	FOR EACH STATEMENT
	EXECUTE FUNCTION prevent_audit_logs_mutation();
