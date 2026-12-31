ALTER TABLE hospital_staff
	ADD COLUMN specialization VARCHAR(100),
	ADD CONSTRAINT chk_hospital_staff_specialization_not_blank
		CHECK (specialization IS NULL OR char_length(trim(specialization)) > 0),
	ADD CONSTRAINT chk_hospital_staff_specialization_doctor_only
		CHECK (specialization IS NULL OR role = 'DOCTOR');
