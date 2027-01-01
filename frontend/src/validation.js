const DEMO_AADHAAR_REGEX = /^0[0-9]{11}$/;
const MOBILE_REGEX = /^[0-9]{10}$/;

/**
 * Returns today's local calendar date as YYYY-MM-DD for date input bounds and validation.
 */
export function getTodayIsoDate() {
  const now = new Date();
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

/**
 * Validates a demo Aadhaar string (12 digits starting with 0).
 */
export function validateDemoAadhaar(value, { required = false } = {}) {
  const trimmed = typeof value === 'string' ? value.trim() : '';
  if (!trimmed) {
    return required ? 'Demo Aadhaar is required.' : '';
  }
  if (!DEMO_AADHAAR_REGEX.test(trimmed)) {
    return 'Demo Aadhaar must be exactly 12 digits and start with 0.';
  }
  return '';
}

/**
 * Validates a 10-digit mobile number string.
 */
export function validateMobile(value, { required = true, label = 'Mobile number' } = {}) {
  const trimmed = typeof value === 'string' ? value.trim() : '';
  if (!trimmed) {
    return required ? `${label} is required.` : '';
  }
  if (!MOBILE_REGEX.test(trimmed)) {
    return `${label} must be exactly 10 digits.`;
  }
  return '';
}
