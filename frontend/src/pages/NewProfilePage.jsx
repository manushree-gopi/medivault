import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { createProfile } from '../api.js';
import { useProfiles } from '../context/ProfileContext.jsx';

function getTodayIsoDate() {
  const now = new Date();
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

function validateForm(values, todayIso) {
  const errors = {};
  const fullName = values.fullName.trim();
  const relation = values.relation.trim();
  const contactMobile = values.contactMobile.trim();
  const aadhaar = values.aadhaar.trim();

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

  if (relation.length > 50) {
    errors.relation = 'Relation must be at most 50 characters.';
  }

  if (contactMobile && !/^[0-9]{10}$/.test(contactMobile)) {
    errors.contactMobile = 'Contact mobile must be exactly 10 digits.';
  }

  if (aadhaar && !/^[0-9]{12}$/.test(aadhaar)) {
    errors.aadhaar = 'Demo Aadhaar must be exactly 12 digits.';
  }

  return errors;
}

export function NewProfilePage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { setSelectedProfileId } = useProfiles();
  const todayIso = getTodayIsoDate();

  const [values, setValues] = useState({
    fullName: '',
    dob: '',
    gender: '',
    relation: '',
    contactMobile: '',
    aadhaar: '',
  });
  const [fieldErrors, setFieldErrors] = useState({});
  const [serverError, setServerError] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);

  function updateField(field, value) {
    setValues((prev) => ({ ...prev, [field]: value }));
    setFieldErrors((prev) => {
      if (!prev[field]) {
        return prev;
      }
      const next = { ...prev };
      delete next[field];
      return next;
    });
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setServerError('');

    const errors = validateForm(values, todayIso);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }

    setIsSubmitting(true);
    try {
      const payload = {
        fullName: values.fullName.trim(),
        dob: values.dob,
        gender: values.gender,
        relation: values.relation.trim() || null,
        contactMobile: values.contactMobile.trim() || null,
        aadhaar: values.aadhaar.trim() || null,
      };
      const created = await createProfile(payload);
      await queryClient.invalidateQueries({ queryKey: ['profiles'] });
      if (created?.id) {
        setSelectedProfileId(created.id);
      }
      navigate('/profiles');
    } catch (err) {
      if (err?.status === 409) {
        setServerError(err.message || 'A profile with these details already exists.');
      } else {
        setServerError(err?.message || 'Unable to create profile. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <div className="mx-auto max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
      <div className="flex items-center justify-between gap-2">
        <h1 className="text-xl font-semibold text-slate-900">Add profile</h1>
        <Link to="/profiles" className="text-sm font-medium text-slate-600 hover:text-slate-900">
          Back to profiles
        </Link>
      </div>

      {serverError && (
        <div role="alert" className="mt-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          {serverError}
        </div>
      )}

      <form onSubmit={handleSubmit} className="mt-5 space-y-4" noValidate>
        <div>
          <label htmlFor="fullName" className="block text-sm font-medium text-slate-700">
            Full name
          </label>
          <input
            id="fullName"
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
            <label htmlFor="dob" className="block text-sm font-medium text-slate-700">
              Date of birth
            </label>
            <input
              id="dob"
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
            <label htmlFor="gender" className="block text-sm font-medium text-slate-700">
              Gender
            </label>
            <select
              id="gender"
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
          <label htmlFor="relation" className="block text-sm font-medium text-slate-700">
            Relation
          </label>
          <input
            id="relation"
            name="relation"
            type="text"
            maxLength={50}
            placeholder="e.g. Self, Mother, Child"
            value={values.relation}
            onChange={(event) => updateField('relation', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
          />
          {fieldErrors.relation && <p className="mt-1 text-xs text-red-700">{fieldErrors.relation}</p>}
        </div>

        <div>
          <label htmlFor="contactMobile" className="block text-sm font-medium text-slate-700">
            Contact mobile (optional)
          </label>
          <input
            id="contactMobile"
            name="contactMobile"
            type="tel"
            inputMode="numeric"
            maxLength={10}
            placeholder="10-digit mobile number"
            value={values.contactMobile}
            onChange={(event) => updateField('contactMobile', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
          />
          {fieldErrors.contactMobile && <p className="mt-1 text-xs text-red-700">{fieldErrors.contactMobile}</p>}
        </div>

        <div>
          <label htmlFor="aadhaar" className="block text-sm font-medium text-slate-700">
            Demo Aadhaar (not verified)
          </label>
          <input
            id="aadhaar"
            name="aadhaar"
            type="text"
            inputMode="numeric"
            maxLength={12}
            placeholder="12-digit demo Aadhaar (optional)"
            value={values.aadhaar}
            onChange={(event) => updateField('aadhaar', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
          />
          {fieldErrors.aadhaar && <p className="mt-1 text-xs text-red-700">{fieldErrors.aadhaar}</p>}
        </div>

        <div className="flex items-center justify-end gap-3 pt-2">
          <Link
            to="/profiles"
            className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            Cancel
          </Link>
          <button
            type="submit"
            disabled={isSubmitting}
            className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
          >
            {isSubmitting ? 'Saving...' : 'Create profile'}
          </button>
        </div>
      </form>
    </div>
  );
}
