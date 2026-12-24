const GENDER_LABELS = {
  MALE: 'Male',
  FEMALE: 'Female',
  OTHER: 'Other',
};

const CLAIMABLE_MASK_DOTS = '\u2022'.repeat(5);

function parseIsoDate(dob) {
  if (typeof dob !== 'string') {
    return null;
  }
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dob.trim());
  if (!match) {
    return null;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const check = new Date(year, month - 1, day);
  if (
    check.getFullYear() !== year ||
    check.getMonth() !== month - 1 ||
    check.getDate() !== day
  ) {
    return null;
  }
  return { year, month, day };
}

function toCalendarParts(referenceDate = new Date()) {
  if (typeof referenceDate === 'string') {
    return parseIsoDate(referenceDate);
  }
  if (!(referenceDate instanceof Date) || Number.isNaN(referenceDate.getTime())) {
    return null;
  }
  return {
    year: referenceDate.getFullYear(),
    month: referenceDate.getMonth() + 1,
    day: referenceDate.getDate(),
  };
}

/**
 * Calculates whole completed years or whole months (when under 2 years) from an ISO date of birth.
 */
export function calculateAge(dob, referenceDate = new Date()) {
  const birth = parseIsoDate(dob);
  const today = toCalendarParts(referenceDate);
  if (!birth || !today) {
    return null;
  }

  let years = today.year - birth.year;
  if (
    today.month < birth.month ||
    (today.month === birth.month && today.day < birth.day)
  ) {
    years -= 1;
  }

  if (years < 0) {
    return null;
  }

  if (years < 2) {
    let months = (today.year - birth.year) * 12 + (today.month - birth.month);
    if (today.day < birth.day) {
      months -= 1;
    }
    if (months < 0) {
      return null;
    }
    return { value: months, unit: 'months' };
  }

  return { value: years, unit: 'years' };
}

/**
 * Formats age for display (e.g. "Age 31", "Age 14 months", "Age 1 month").
 */
export function formatAge(dob, referenceDate = new Date()) {
  const age = calculateAge(dob, referenceDate);
  if (!age) {
    return null;
  }
  if (age.unit === 'months') {
    return age.value === 1 ? 'Age 1 month' : `Age ${age.value} months`;
  }
  return `Age ${age.value}`;
}

/**
 * Formats a backend gender enum value into display text.
 */
export function formatGender(gender) {
  if (typeof gender !== 'string') {
    return null;
  }
  const normalized = gender.trim().toUpperCase();
  if (!normalized) {
    return null;
  }
  return GENDER_LABELS[normalized] ?? `${normalized[0]}${normalized.slice(1).toLowerCase()}`;
}

/**
 * Formats the single summary line combining age and gender (e.g. "Age 31 · Female").
 */
export function formatAgeAndGender(dob, gender, referenceDate = new Date()) {
  const parts = [formatAge(dob, referenceDate), formatGender(gender)].filter(Boolean);
  return parts.length > 0 ? parts.join(' \u00b7 ') : null;
}

/**
 * Extracts the first whitespace-delimited token from a full name.
 */
export function getFirstName(fullName) {
  if (typeof fullName !== 'string') {
    return '';
  }
  const trimmed = fullName.trim();
  if (!trimmed) {
    return '';
  }
  return trimmed.split(/\s+/)[0];
}

/**
 * Formats a profile option label for the header switcher as "First name (MV-ID)".
 */
export function formatSwitcherLabel(profile) {
  const firstName = getFirstName(profile?.fullName);
  const mvId = typeof profile?.mvId === 'string' ? profile.mvId.trim() : '';
  if (firstName && mvId) {
    return `${firstName} (${mvId})`;
  }
  return firstName || mvId;
}

/**
 * Formats a claimable masked name as the first character followed by exactly five dots.
 */
export function formatClaimableName(maskedName) {
  if (typeof maskedName !== 'string') {
    return '';
  }
  const trimmed = maskedName.trim();
  if (!trimmed) {
    return '';
  }
  const firstChar = Array.from(trimmed)[0];
  return `${firstChar}${CLAIMABLE_MASK_DOTS}`;
}

/**
 * Formats the post-claim welcome banner message using the claimed profile's first name.
 */
export function formatClaimWelcome(fullName) {
  const firstName = getFirstName(fullName);
  if (firstName) {
    return `Welcome, ${firstName}! Your profile is now linked to your account.`;
  }
  return 'Welcome! Your profile is now linked to your account.';
}
