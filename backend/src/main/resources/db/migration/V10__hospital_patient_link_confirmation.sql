ALTER TABLE hospital_patient_links
	ADD COLUMN hospital_patient_id VARCHAR(64),
	ADD COLUMN desk_name VARCHAR(255),
	ADD COLUMN confirmed_at TIMESTAMPTZ;

UPDATE hospital_patient_links
SET confirmed_at = linked_at;

CREATE UNIQUE INDEX uq_hospital_patient_links_hospital_patient_id
	ON hospital_patient_links (hospital_patient_id)
	WHERE hospital_patient_id IS NOT NULL;
