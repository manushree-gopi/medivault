CREATE TABLE visits (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	hospital_id UUID NOT NULL,
	profile_id UUID NOT NULL,
	doctor_staff_id UUID NOT NULL,
	visit_date DATE NOT NULL,
	chief_complaint TEXT NOT NULL,
	diagnosis TEXT NOT NULL,
	advice TEXT,
	bp_systolic INTEGER,
	bp_diastolic INTEGER,
	pulse INTEGER,
	temperature_c NUMERIC(4,1),
	weight_kg NUMERIC(5,1),
	spo2 INTEGER,
	created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
	CONSTRAINT fk_visits_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals (id),
	CONSTRAINT fk_visits_profile FOREIGN KEY (profile_id) REFERENCES profiles (id),
	CONSTRAINT fk_visits_doctor_staff FOREIGN KEY (doctor_staff_id) REFERENCES hospital_staff (id),
	CONSTRAINT chk_visits_visit_date_not_future CHECK (visit_date <= CURRENT_DATE),
	CONSTRAINT chk_visits_chief_complaint_length CHECK (char_length(trim(chief_complaint)) > 0 AND char_length(chief_complaint) <= 500),
	CONSTRAINT chk_visits_diagnosis_length CHECK (char_length(trim(diagnosis)) > 0 AND char_length(diagnosis) <= 500),
	CONSTRAINT chk_visits_advice_length CHECK (advice IS NULL OR char_length(advice) <= 1000),
	CONSTRAINT chk_visits_bp_systolic_range CHECK (bp_systolic IS NULL OR (bp_systolic >= 50 AND bp_systolic <= 260)),
	CONSTRAINT chk_visits_bp_diastolic_range CHECK (bp_diastolic IS NULL OR (bp_diastolic >= 30 AND bp_diastolic <= 160)),
	CONSTRAINT chk_visits_pulse_range CHECK (pulse IS NULL OR (pulse >= 20 AND pulse <= 250)),
	CONSTRAINT chk_visits_temperature_c_range CHECK (temperature_c IS NULL OR (temperature_c >= 30.0 AND temperature_c <= 45.0)),
	CONSTRAINT chk_visits_weight_kg_range CHECK (weight_kg IS NULL OR (weight_kg >= 1.0 AND weight_kg <= 400.0)),
	CONSTRAINT chk_visits_spo2_range CHECK (spo2 IS NULL OR (spo2 >= 50 AND spo2 <= 100))
);

CREATE INDEX idx_visits_profile_id_visit_date_desc ON visits (profile_id, visit_date DESC);
CREATE INDEX idx_visits_hospital_id ON visits (hospital_id);

CREATE TABLE prescription_items (
	id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	visit_id UUID NOT NULL,
	medicine_name VARCHAR(120) NOT NULL,
	strength VARCHAR(40),
	morning NUMERIC(3,1) NOT NULL DEFAULT 0,
	afternoon NUMERIC(3,1) NOT NULL DEFAULT 0,
	night NUMERIC(3,1) NOT NULL DEFAULT 0,
	food_relation VARCHAR(20) NOT NULL DEFAULT 'ANY',
	duration_days INTEGER NOT NULL,
	notes VARCHAR(200),
	CONSTRAINT fk_prescription_items_visit FOREIGN KEY (visit_id) REFERENCES visits (id) ON DELETE CASCADE,
	CONSTRAINT chk_prescription_items_medicine_name_not_blank CHECK (char_length(trim(medicine_name)) > 0),
	CONSTRAINT chk_prescription_items_morning_range CHECK (morning >= 0 AND morning <= 4),
	CONSTRAINT chk_prescription_items_afternoon_range CHECK (afternoon >= 0 AND afternoon <= 4),
	CONSTRAINT chk_prescription_items_night_range CHECK (night >= 0 AND night <= 4),
	CONSTRAINT chk_prescription_items_food_relation CHECK (food_relation IN ('BEFORE_FOOD', 'AFTER_FOOD', 'ANY')),
	CONSTRAINT chk_prescription_items_duration_days_range CHECK (duration_days >= 1 AND duration_days <= 365)
);

CREATE INDEX idx_prescription_items_visit_id ON prescription_items (visit_id);
