import { describe, expect, it } from 'vitest';
import {
  calculateAge,
  formatAge,
  formatAgeAndGender,
  formatClaimableName,
  formatClaimWelcome,
  formatGender,
  formatSwitcherLabel,
  getFirstName,
} from './profileUtils.js';

describe('age helpers', () => {
  it('calculates adult age accurately around birthdays and leap days', () => {
    expect(formatAge('1995-05-10', new Date(2026, 4, 9))).toBe('Age 30');
    expect(formatAge('1995-05-10', new Date(2026, 4, 10))).toBe('Age 31');
    expect(formatAge('1995-05-10', new Date(2026, 4, 11))).toBe('Age 31');

    expect(formatAge('2000-02-29', new Date(2026, 1, 28))).toBe('Age 25');
    expect(formatAge('2000-02-29', new Date(2026, 2, 1))).toBe('Age 26');
    expect(formatAge('2000-02-29', new Date(2024, 1, 29))).toBe('Age 24');
  });

  it('shows months for children under 2 years and switches to years at age 2', () => {
    expect(formatAge('2026-12-24', new Date(2026, 11, 24))).toBe('Age 0 months');
    expect(formatAge('2026-11-25', new Date(2026, 11, 24))).toBe('Age 0 months');
    expect(formatAge('2026-11-24', new Date(2026, 11, 24))).toBe('Age 1 month');
    expect(formatAge('2025-06-24', new Date(2026, 11, 24))).toBe('Age 18 months');
    expect(formatAge('2024-12-25', new Date(2026, 11, 24))).toBe('Age 23 months');
    expect(formatAge('2024-12-24', new Date(2026, 11, 24))).toBe('Age 2');
  });

  it('returns null for missing, invalid, or future dates of birth', () => {
    expect(calculateAge(null, new Date(2026, 11, 24))).toBeNull();
    expect(calculateAge('not-a-date', new Date(2026, 11, 24))).toBeNull();
    expect(calculateAge('2025-02-30', new Date(2026, 11, 24))).toBeNull();
    expect(calculateAge('2026-12-25', new Date(2026, 11, 24))).toBeNull();
  });

  it('formats combined age and gender line cleanly', () => {
    expect(formatGender('FEMALE')).toBe('Female');
    expect(formatAgeAndGender('1995-05-10', 'FEMALE', new Date(2026, 11, 24))).toBe(
      'Age 31 \u00b7 Female',
    );
    expect(formatAgeAndGender('2025-10-10', 'MALE', new Date(2026, 11, 24))).toBe(
      'Age 14 months \u00b7 Male',
    );
    expect(formatAgeAndGender(null, 'OTHER', new Date(2026, 11, 24))).toBe('Other');
    expect(formatAgeAndGender(null, null, new Date(2026, 11, 24))).toBeNull();
  });
});

describe('name and notice formatting helpers', () => {
  it('shows first letter followed by exactly five dots regardless of masked length', () => {
    expect(formatClaimableName('P*')).toBe('P\u2022\u2022\u2022\u2022\u2022');
    expect(formatClaimableName('P***a')).toBe('P\u2022\u2022\u2022\u2022\u2022');
    expect(formatClaimableName('P***************')).toBe('P\u2022\u2022\u2022\u2022\u2022');
    expect(formatClaimableName('  Priya ')).toBe('P\u2022\u2022\u2022\u2022\u2022');
    expect(formatClaimableName('')).toBe('');
    expect(formatClaimableName(null)).toBe('');
  });

  it('extracts first names for switcher labels and claim welcome messages', () => {
    expect(getFirstName('  Asha   Devi ')).toBe('Asha');
    expect(formatSwitcherLabel({ fullName: 'Asha Devi', mvId: 'MV-2345ABCD' })).toBe(
      'Asha (MV-2345ABCD)',
    );
    expect(formatClaimWelcome('Rohan Das')).toBe(
      'Welcome, Rohan! Your profile is now linked to your account.',
    );
    expect(formatClaimWelcome('')).toBe('Welcome! Your profile is now linked to your account.');
  });
});
