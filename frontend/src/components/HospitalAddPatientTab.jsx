import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { createHospitalPatient } from '../api.js';
import { getTodayIsoDate, validateDemoAadhaar, validateMobile } from '../validation.js';

const EMPTY_FORM = {
  fullName: '',
  dob: '',
  gender: '',
  contactMobile: '',
  aadhaar: '',
};

function validatePatientForm(values, todayIso) {
  const errors = {};
  const fullName = values.fullName.trim();

  if (!fullName) {
    errors.fullName = 'Full name is required.';
  } else if (fullName.length > 255) {
    errors.fullName = 'Full name must be at most 255 characters.';
  }

  if (!values.dob) {
    errors.dob = 'Date of birth is required.';
  } else if (values.dob > todayIso) {
    errors.dob = 'Date of birth cannot be in the future.';
  }

  if (!['MALE', 'FEMALE', 'OTHER'].includes(values.gender)) {
    errors.gender = 'Please select a gender.';
  }

  const mobileError = validateMobile(values.contactMobile, {
    required: true,
    label: 'Mobile number',
  });
  if (mobileError) {
    errors.contactMobile = mobileError;
  }

  const aadhaarError = validateDemoAadhaar(values.aadhaar, { required: true });
  if (aadhaarError) {
    errors.aadhaar = aadhaarError;
  }

  return errors;
}

export function HospitalAddPatientTab({ hospitalId }) {
  const queryClient = useQueryClient();
  const todayIso = getTodayIsoDate();

  const [values, setValues] = useState(EMPTY_FORM);
  const [fieldErrors, setFieldErrors] = useState({});
  const [serverError, setServerError] = useState('');
  const [createdPatient, setCreatedPatient] = useState(null);
  const [copied, setCopied] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);

  function updateField(field, nextValue) {
    setValues((prev) => ({ ...prev, [field]: nextValue }));
    setFieldErrors((prev) => {
      if (!prev[field]) {
        return prev;
      }
      const next = { ...prev };
      delete next[field];
      return next;
    });
  }

  async function handleCopyMvId() {
    if (!createdPatient?.mvId || !navigator.clipboard?.writeText) {
      return;
    }
    try {
      await navigator.clipboard.writeText(createdPatient.mvId);
      setCopied(true);
    } catch {
      // Ignore clipboard failures without browser alerts.
    }
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setServerError('');
    setCreatedPatient(null);
    setCopied(false);

    const errors = validatePatientForm(values, todayIso);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }

    setIsSubmitting(true);
    try {
      const created = await createHospitalPatient(hospitalId, {
        fullName: values.fullName.trim(),
        dob: values.dob,
        gender: values.gender,
        contactMobile: values.contactMobile.trim(),
        aadhaar: values.aadhaar.trim(),
      });
      setValues(EMPTY_FORM);
      setFieldErrors({});
      setCreatedPatient({
        mvId: created?.mvId || '',
        fullName: created?.fullName || '',
      });
      await queryClient.invalidateQueries({ queryKey: ['hospitalPatients', hospitalId] });
    } catch (err) {
      if (err?.status === 409) {
        setServerError('A matching profile already exists');
      } else if (err?.status === 400) {
        setServerError(err.message || 'Please check the patient details and try again.');
      } else {
        setServerError('Unable to register patient right now. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <div className="space-y-6">
      {createdPatient && (
        <section
          aria-label="Created patient MV-ID"
          className="rounded-xl border border-emerald-200 bg-emerald-50 p-6 shadow-sm"
        >
          <p className="text-xs font-semibold uppercase tracking-wide text-emerald-800">
            Patient registered
          </p>
          <p className="mt-1 text-base font-semibold text-slate-900">{createdPatient.fullName}</p>
          <div className="mt-3 flex flex-wrap items-center gap-3">
            <p className="font-mono text-2xl font-bold tracking-wider text-teal-900 sm:text-3xl">
              {createdPatient.mvId}
            </p>
            <button
              type="button"
              onClick={handleCopyMvId}
              className="rounded-lg border border-teal-700 bg-white px-3 py-1.5 text-sm font-medium text-teal-800 hover:bg-teal-50"
            >
              Copy MV-ID
            </button>
            {copied && (
              <span role="status" className="text-xs font-medium text-emerald-800">
                Copied!
              </span>
            )}
          </div>
          <p className="mt-3 text-sm text-emerald-950">
            Give this MV-ID to the patient. They claim it in the app with the same mobile number.
          </p>
        </section>
      )}

      <form
        onSubmit={handleSubmit}
        className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm space-y-4"
        noValidate
      >
        <h2 className="text-lg font-semibold text-slate-900">Register patient</h2>

        {serverError && (
          <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
            {serverError}
          </div>
        )}

        <div>
          <label htmlFor="patient-full-name" className="block text-sm font-medium text-slate-700">
            Full name
          </label>
          <input
            id="patient-full-name"
            name="fullName"
            type="text"
            maxLength={255}
            value={values.fullName}
            onChange={(event) => updateField('fullName', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.fullName && <p className="mt-1 text-xs text-red-700">{fieldErrors.fullName}</p>}
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor="patient-dob" className="block text-sm font-medium text-slate-700">
              Date of birth
            </label>
            <input
              id="patient-dob"
              name="dob"
              type="date"
              max={todayIso}
              value={values.dob}
              onChange={(event) => updateField('dob', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.dob && <p className="mt-1 text-xs text-red-700">{fieldErrors.dob}</p>}
          </div>

          <div>
            <label htmlFor="patient-gender" className="block text-sm font-medium text-slate-700">
              Gender
            </label>
            <select
              id="patient-gender"
              name="gender"
              value={values.gender}
              onChange={(event) => updateField('gender', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            >
              <option value="">Select gender</option>
              <option value="MALE">Male</option>
              <option value="FEMALE">Female</option>
              <option value="OTHER">Other</option>
            </select>
            {fieldErrors.gender && <p className="mt-1 text-xs text-red-700">{fieldErrors.gender}</p>}
          </div>
        </div>

        <div>
          <label htmlFor="patient-mobile" className="block text-sm font-medium text-slate-700">
            Mobile
          </label>
          <input
            id="patient-mobile"
            name="contactMobile"
            type="tel"
            inputMode="numeric"
            maxLength={10}
            placeholder="10-digit mobile number"
            value={values.contactMobile}
            onChange={(event) => updateField('contactMobile', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.contactMobile && (
            <p className="mt-1 text-xs text-red-700">{fieldErrors.contactMobile}</p>
          )}
        </div>

        <div>
          <label htmlFor="patient-aadhaar" className="block text-sm font-medium text-slate-700">
            Demo Aadhaar (not verified)
          </label>
          <input
            id="patient-aadhaar"
            name="aadhaar"
            type="text"
            inputMode="numeric"
            maxLength={12}
            placeholder="12 digits starting with 0"
            value={values.aadhaar}
            onChange={(event) => updateField('aadhaar', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.aadhaar && <p className="mt-1 text-xs text-red-700">{fieldErrors.aadhaar}</p>}
        </div>

        <div className="flex justify-end pt-2">
          <button
            type="submit"
            disabled={isSubmitting}
            className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
          >
            {isSubmitting ? 'Saving...' : 'Add patient'}
          </button>
        </div>
      </form>
    </div>
  );
}
