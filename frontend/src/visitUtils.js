export const VISITS_PAGE_SIZE = 10;
export const MAX_PRESCRIPTION_ITEMS = 20;

export const DOSE_OPTIONS = ['0', '0.5', '1', '1.5', '2', '3'];

export const FOOD_RELATION_OPTIONS = [
  { value: 'BEFORE_FOOD', label: 'Before food' },
  { value: 'AFTER_FOOD', label: 'After food' },
  { value: 'ANY', label: 'Any' },
];

const FOOD_RELATION_LABELS = {
  BEFORE_FOOD: 'Before food',
  AFTER_FOOD: 'After food',
  ANY: 'Any',
};

export const VITAL_FIELDS = [
  {
    key: 'bpSystolic',
    label: 'BP systolic',
    placeholder: '50-260',
    min: 50,
    max: 260,
    step: '1',
    integer: true,
    errorLabel: 'BP systolic must be a whole number between 50 and 260.',
  },
  {
    key: 'bpDiastolic',
    label: 'BP diastolic',
    placeholder: '30-160',
    min: 30,
    max: 160,
    step: '1',
    integer: true,
    errorLabel: 'BP diastolic must be a whole number between 30 and 160.',
  },
  {
    key: 'pulse',
    label: 'Pulse',
    placeholder: '20-250',
    min: 20,
    max: 250,
    step: '1',
    integer: true,
    errorLabel: 'Pulse must be a whole number between 20 and 250.',
  },
  {
    key: 'temperatureC',
    label: 'Temperature (°C)',
    placeholder: '30-45',
    min: 30,
    max: 45,
    step: '0.1',
    integer: false,
    errorLabel: 'Temperature must be between 30 and 45 °C.',
  },
  {
    key: 'weightKg',
    label: 'Weight (kg)',
    placeholder: '1-400',
    min: 1,
    max: 400,
    step: '0.1',
    integer: false,
    errorLabel: 'Weight must be between 1 and 400 kg.',
  },
  {
    key: 'spo2',
    label: 'SpO2 (%)',
    placeholder: '50-100',
    min: 50,
    max: 100,
    step: '1',
    integer: true,
    errorLabel: 'SpO2 must be a whole number between 50 and 100.',
  },
];

const ISO_DATE_REGEX = /^(\d{4})-(\d{2})-(\d{2})$/;

/**
 * Returns an empty prescription row with default dose and food relation values.
 */
export function createEmptyPrescriptionRow() {
  return {
    medicineName: '',
    strength: '',
    morning: '0',
    afternoon: '0',
    night: '0',
    foodRelation: 'ANY',
    durationDays: '',
    notes: '',
  };
}

/**
 * Returns initial state for the doctor visit creation form using today's date.
 */
export function createInitialVisitForm(todayIso) {
  return {
    visitDate: todayIso,
    chiefComplaint: '',
    diagnosis: '',
    advice: '',
    vitals: {
      bpSystolic: '',
      bpDiastolic: '',
      pulse: '',
      temperatureC: '',
      weightKg: '',
      spo2: '',
    },
    prescriptions: [],
  };
}

function parseOptionalNumber(rawValue, integerOnly) {
  const trimmed = typeof rawValue === 'string' ? rawValue.trim() : String(rawValue ?? '').trim();
  if (!trimmed) {
    return { empty: true, valid: true, value: null };
  }
  const num = Number(trimmed);
  if (!Number.isFinite(num)) {
    return { empty: false, valid: false, value: null };
  }
  if (integerOnly && !Number.isInteger(num)) {
    return { empty: false, valid: false, value: null };
  }
  return { empty: false, valid: true, value: num };
}

function isValidIsoDate(dateStr) {
  const match = ISO_DATE_REGEX.exec(typeof dateStr === 'string' ? dateStr.trim() : '');
  if (!match) {
    return false;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const check = new Date(Date.UTC(year, month - 1, day));
  return (
    check.getUTCFullYear() === year &&
    check.getUTCMonth() === month - 1 &&
    check.getUTCDate() === day
  );
}

/**
 * Validates visit details, vital ranges, and prescription rows against backend constraints.
 */
export function validateVisitForm(values, todayIso) {
  const errors = {};
  const vitalErrors = {};
  const prescriptionErrors = {};

  if (!values.visitDate || !isValidIsoDate(values.visitDate)) {
    errors.visitDate = 'Visit date is required.';
  } else if (values.visitDate > todayIso) {
    errors.visitDate = 'Visit date cannot be in the future.';
  }

  const complaint = values.chiefComplaint.trim();
  if (!complaint) {
    errors.chiefComplaint = 'Chief complaint is required.';
  } else if (complaint.length > 500) {
    errors.chiefComplaint = 'Chief complaint must be at most 500 characters.';
  }

  const diagnosis = values.diagnosis.trim();
  if (!diagnosis) {
    errors.diagnosis = 'Diagnosis is required.';
  } else if (diagnosis.length > 500) {
    errors.diagnosis = 'Diagnosis must be at most 500 characters.';
  }

  if (values.advice.trim().length > 1000) {
    errors.advice = 'Advice must be at most 1000 characters.';
  }

  for (const field of VITAL_FIELDS) {
    const parsed = parseOptionalNumber(values.vitals?.[field.key], field.integer);
    if (parsed.empty) {
      continue;
    }
    if (!parsed.valid || parsed.value < field.min || parsed.value > field.max) {
      vitalErrors[field.key] = field.errorLabel;
    }
  }

  const rows = Array.isArray(values.prescriptions) ? values.prescriptions : [];
  if (rows.length > MAX_PRESCRIPTION_ITEMS) {
    errors.prescriptions = `At most ${MAX_PRESCRIPTION_ITEMS} medicines can be added per visit.`;
  }

  rows.forEach((row, index) => {
    const rowErr = {};
    const medicineName = (row.medicineName || '').trim();
    if (!medicineName) {
      rowErr.medicineName = 'Medicine name is required.';
    } else if (medicineName.length > 120) {
      rowErr.medicineName = 'Medicine name must be at most 120 characters.';
    }

    if ((row.strength || '').trim().length > 40) {
      rowErr.strength = 'Strength must be at most 40 characters.';
    }

    for (const slot of ['morning', 'afternoon', 'night']) {
      if (!DOSE_OPTIONS.includes(String(row[slot] ?? '0'))) {
        rowErr[slot] = 'Select a valid dose.';
      }
    }

    if (!FOOD_RELATION_LABELS[row.foodRelation]) {
      rowErr.foodRelation = 'Select a valid food relation.';
    }

    const duration = parseOptionalNumber(row.durationDays, true);
    if (duration.empty || !duration.valid || duration.value < 1 || duration.value > 365) {
      rowErr.durationDays = 'Duration must be 1 to 365 days.';
    }

    if ((row.notes || '').trim().length > 200) {
      rowErr.notes = 'Notes must be at most 200 characters.';
    }

    if (Object.keys(rowErr).length > 0) {
      prescriptionErrors[index] = rowErr;
    }
  });

  if (Object.keys(vitalErrors).length > 0) {
    errors.vitals = vitalErrors;
  }
  if (Object.keys(prescriptionErrors).length > 0) {
    errors.prescriptionItems = prescriptionErrors;
  }

  return errors;
}

/**
 * Serializes validated form state into the exact CreateVisitRequest payload expected by the backend.
 */
export function buildCreateVisitPayload(values) {
  const vitalsPayload = {};
  let hasAnyVital = false;

  for (const field of VITAL_FIELDS) {
    const parsed = parseOptionalNumber(values.vitals?.[field.key], field.integer);
    if (!parsed.empty && parsed.valid) {
      vitalsPayload[field.key] = parsed.value;
      hasAnyVital = true;
    } else {
      vitalsPayload[field.key] = null;
    }
  }

  const prescriptions = (values.prescriptions || []).map((row) => ({
    medicineName: row.medicineName.trim(),
    strength: row.strength.trim() || null,
    morning: Number(row.morning ?? 0),
    afternoon: Number(row.afternoon ?? 0),
    night: Number(row.night ?? 0),
    foodRelation: row.foodRelation || 'ANY',
    durationDays: Number(row.durationDays),
    notes: row.notes.trim() || null,
  }));

  return {
    visitDate: values.visitDate,
    chiefComplaint: values.chiefComplaint.trim(),
    diagnosis: values.diagnosis.trim(),
    advice: values.advice.trim() || null,
    vitals: hasAnyVital ? vitalsPayload : null,
    prescriptions,
  };
}

/**
 * Formats an ISO calendar date string (YYYY-MM-DD) for display without timezone drift.
 */
export function formatVisitDate(isoDate) {
  const match = ISO_DATE_REGEX.exec(typeof isoDate === 'string' ? isoDate.trim() : '');
  if (!match) {
    return isoDate || '—';
  }
  const date = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])));
  if (Number.isNaN(date.getTime())) {
    return isoDate;
  }
  return new Intl.DateTimeFormat('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    timeZone: 'UTC',
  }).format(date);
}

/**
 * Formats a numeric dose value so whole numbers drop trailing zeroes (e.g. 1.0 -> "1").
 */
export function formatDoseNumber(value) {
  if (value === null || value === undefined || value === '') {
    return '0';
  }
  const num = Number(value);
  return Number.isNaN(num) ? String(value) : String(num);
}

/**
 * Formats morning-afternoon-night dosing into a compact M-A-N string such as "1-0-1".
 */
export function formatDoseSchedule(item) {
  return `${formatDoseNumber(item?.morning)}-${formatDoseNumber(item?.afternoon)}-${formatDoseNumber(item?.night)}`;
}

/**
 * Converts a backend FoodRelation enum value into human-readable text.
 */
export function formatFoodRelation(foodRelation) {
  if (!foodRelation) {
    return 'Any';
  }
  return FOOD_RELATION_LABELS[foodRelation] || foodRelation;
}

/**
 * Builds an ordered list of display chips from recorded visit vitals.
 */
export function formatVitalsChips(vitals) {
  if (!vitals) {
    return [];
  }
  const chips = [];
  const hasSystolic = vitals.bpSystolic !== null && vitals.bpSystolic !== undefined;
  const hasDiastolic = vitals.bpDiastolic !== null && vitals.bpDiastolic !== undefined;
  if (hasSystolic && hasDiastolic) {
    chips.push(`BP ${vitals.bpSystolic}/${vitals.bpDiastolic} mmHg`);
  } else if (hasSystolic) {
    chips.push(`BP sys ${vitals.bpSystolic} mmHg`);
  } else if (hasDiastolic) {
    chips.push(`BP dia ${vitals.bpDiastolic} mmHg`);
  }
  if (vitals.pulse !== null && vitals.pulse !== undefined) {
    chips.push(`Pulse ${vitals.pulse} bpm`);
  }
  if (vitals.temperatureC !== null && vitals.temperatureC !== undefined) {
    chips.push(`Temp ${vitals.temperatureC} °C`);
  }
  if (vitals.weightKg !== null && vitals.weightKg !== undefined) {
    chips.push(`Weight ${vitals.weightKg} kg`);
  }
  if (vitals.spo2 !== null && vitals.spo2 !== undefined) {
    chips.push(`SpO2 ${vitals.spo2}%`);
  }
  return chips;
}
