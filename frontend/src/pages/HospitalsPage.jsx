import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { fetchMyHospitals, registerHospital } from '../api.js';
import { StatusBadge } from '../components/StatusBadge.jsx';

const EMPTY_FORM = {
  name: '',
  registrationNumber: '',
  city: '',
  adminName: '',
};

function validateHospitalForm(values) {
  const errors = {};
  const fields = [
    ['name', 'Hospital name'],
    ['registrationNumber', 'Registration number'],
    ['city', 'City'],
    ['adminName', 'Your name'],
  ];

  for (const [key, label] of fields) {
    const trimmed = values[key].trim();
    if (!trimmed) {
      errors[key] = `${label} is required.`;
    } else if (trimmed.length > 255) {
      errors[key] = `${label} must be at most 255 characters.`;
    }
  }

  return errors;
}

export function HospitalsPage() {
  const queryClient = useQueryClient();
  const [values, setValues] = useState(EMPTY_FORM);
  const [fieldErrors, setFieldErrors] = useState({});
  const [submitError, setSubmitError] = useState('');
  const [submitSuccess, setSubmitSuccess] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);

  const hospitalsQuery = useQuery({
    queryKey: ['myHospitals'],
    queryFn: fetchMyHospitals,
  });

  const hospitals = hospitalsQuery.data ?? [];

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

  async function handleSubmit(event) {
    event.preventDefault();
    setSubmitError('');
    setSubmitSuccess('');

    const errors = validateHospitalForm(values);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }

    setIsSubmitting(true);
    try {
      await registerHospital({
        name: values.name.trim(),
        registrationNumber: values.registrationNumber.trim(),
        city: values.city.trim(),
        adminName: values.adminName.trim(),
      });
      setValues(EMPTY_FORM);
      setFieldErrors({});
      setSubmitSuccess('Hospital registered and waiting for approval.');
      await queryClient.invalidateQueries({ queryKey: ['myHospitals'] });
    } catch (err) {
      if (err?.status === 400 && err.message) {
        setSubmitError(err.message);
      } else {
        setSubmitError('Unable to register hospital right now. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <div className="space-y-8">
      <div>
        <h1 className="text-2xl font-semibold text-slate-900">Hospitals</h1>
        <p className="text-sm text-slate-600">
          View hospitals where you are on staff or register a new hospital.
        </p>
      </div>

      <section aria-label="My hospitals" className="space-y-4">
        {hospitalsQuery.isLoading && (
          <p className="text-sm text-slate-600">Loading hospitals...</p>
        )}

        {hospitalsQuery.isError && (
          <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
            Unable to load hospitals right now. Please try again.
          </div>
        )}

        {!hospitalsQuery.isLoading && !hospitalsQuery.isError && hospitals.length === 0 && (
          <div className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center">
            <p className="text-sm text-slate-600">
              No hospitals yet. Register a hospital below to get started.
            </p>
          </div>
        )}

        {!hospitalsQuery.isLoading && !hospitalsQuery.isError && hospitals.length > 0 && (
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            {hospitals.map((hospital) => (
              <article
                key={hospital.id}
                aria-label={hospital.name}
                className="flex flex-col justify-between rounded-xl border border-slate-200 bg-white p-5 shadow-sm"
              >
                <div className="space-y-3">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <h2 className="text-base font-semibold text-slate-900">
                        <Link
                          to={`/hospitals/${hospital.id}`}
                          className="hover:text-teal-700 hover:underline"
                        >
                          {hospital.name}
                        </Link>
                      </h2>
                      <p className="mt-0.5 text-sm text-slate-600">{hospital.city}</p>
                    </div>
                    <StatusBadge status={hospital.status} />
                  </div>

                  <dl className="space-y-1.5 text-sm text-slate-700">
                    <div className="flex justify-between gap-2">
                      <dt className="text-slate-500">My role</dt>
                      <dd className="font-medium text-slate-900">{hospital.role}</dd>
                    </div>
                  </dl>

                  {hospital.status === 'PENDING' && (
                    <p className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs font-medium text-amber-900">
                      Waiting for approval
                    </p>
                  )}
                </div>

                <div className="mt-4 flex justify-end border-t border-slate-100 pt-3">
                  <Link
                    to={`/hospitals/${hospital.id}`}
                    className="text-xs font-semibold text-teal-700 hover:text-teal-800"
                  >
                    Open hospital
                  </Link>
                </div>
              </article>
            ))}
          </div>
        )}
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <h2 className="text-lg font-semibold text-slate-900">Register hospital</h2>
        <p className="mt-1 text-sm text-slate-600">
          Submit your hospital details for approval. You will be added as the initial hospital admin.
        </p>

        {submitSuccess && (
          <div
            role="status"
            className="mt-4 rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
          >
            {submitSuccess}
          </div>
        )}

        {submitError && (
          <div
            role="alert"
            className="mt-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
          >
            {submitError}
          </div>
        )}

        <form onSubmit={handleSubmit} className="mt-5 grid grid-cols-1 gap-4 sm:grid-cols-2" noValidate>
          <div>
            <label htmlFor="hospital-name" className="block text-sm font-medium text-slate-700">
              Hospital name
            </label>
            <input
              id="hospital-name"
              name="name"
              type="text"
              maxLength={255}
              value={values.name}
              onChange={(event) => updateField('name', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.name && <p className="mt-1 text-xs text-red-700">{fieldErrors.name}</p>}
          </div>

          <div>
            <label htmlFor="hospital-registration" className="block text-sm font-medium text-slate-700">
              Registration number (not verified)
            </label>
            <input
              id="hospital-registration"
              name="registrationNumber"
              type="text"
              maxLength={255}
              value={values.registrationNumber}
              onChange={(event) => updateField('registrationNumber', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.registrationNumber && (
              <p className="mt-1 text-xs text-red-700">{fieldErrors.registrationNumber}</p>
            )}
          </div>

          <div>
            <label htmlFor="hospital-city" className="block text-sm font-medium text-slate-700">
              City
            </label>
            <input
              id="hospital-city"
              name="city"
              type="text"
              maxLength={255}
              value={values.city}
              onChange={(event) => updateField('city', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.city && <p className="mt-1 text-xs text-red-700">{fieldErrors.city}</p>}
          </div>

          <div>
            <label htmlFor="hospital-admin-name" className="block text-sm font-medium text-slate-700">
              My name
            </label>
            <input
              id="hospital-admin-name"
              name="adminName"
              type="text"
              maxLength={255}
              value={values.adminName}
              onChange={(event) => updateField('adminName', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.adminName && (
              <p className="mt-1 text-xs text-red-700">{fieldErrors.adminName}</p>
            )}
          </div>

          <div className="flex justify-end sm:col-span-2">
            <button
              type="submit"
              disabled={isSubmitting}
              className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
            >
              {isSubmitting ? 'Registering...' : 'Register hospital'}
            </button>
          </div>
        </form>
      </section>
    </div>
  );
}
