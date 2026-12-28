import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { claimProfile, fetchClaimableProfiles } from '../api.js';
import { useProfiles } from '../context/ProfileContext.jsx';
import { formatClaimableName, formatClaimWelcome } from '../profileUtils.js';
import { getTodayIsoDate, validateDemoAadhaar } from '../validation.js';

const GENERIC_CLAIM_ERROR = 'We could not verify these details. Check them and try again.';

function validateClaimForm(values, todayIso) {
  const errors = {};
  if (!values.mvId.trim()) {
    errors.mvId = 'MV-ID is required.';
  }
  if (!values.dob) {
    errors.dob = 'Date of birth is required.';
  } else if (values.dob > todayIso) {
    errors.dob = 'Date of birth cannot be in the future.';
  }
  const aadhaarError = validateDemoAadhaar(values.aadhaar);
  if (aadhaarError) {
    errors.aadhaar = aadhaarError;
  }
  return errors;
}

export function ClaimPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { setSelectedProfileId } = useProfiles();
  const todayIso = getTodayIsoDate();

  const [values, setValues] = useState({
    mvId: '',
    dob: '',
    aadhaar: '',
  });
  const [fieldErrors, setFieldErrors] = useState({});
  const [claimError, setClaimError] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);

  const claimableQuery = useQuery({
    queryKey: ['claimableProfiles'],
    queryFn: fetchClaimableProfiles,
  });

  const claimable = claimableQuery.data ?? [];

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
    setClaimError('');

    const errors = validateClaimForm(values, todayIso);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }

    setIsSubmitting(true);
    try {
      const payload = {
        mvId: values.mvId.trim().toUpperCase(),
        dob: values.dob,
      };
      const trimmedAadhaar = values.aadhaar.trim();
      if (trimmedAadhaar) {
        payload.aadhaar = trimmedAadhaar;
      }

      const claimed = await claimProfile(payload);
      if (claimed?.id) {
        queryClient.setQueryData(['profiles'], (existing) => {
          const list = Array.isArray(existing) ? existing : [];
          return list.some((profile) => profile.id === claimed.id)
            ? list
            : [...list, claimed];
        });
        setSelectedProfileId(claimed.id);
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['profiles'] }),
        queryClient.invalidateQueries({ queryKey: ['claimableProfiles'] }),
      ]);
      if (claimed?.id) {
        setSelectedProfileId(claimed.id);
      }
      navigate('/profiles', {
        state: { claimSuccess: formatClaimWelcome(claimed?.fullName) },
      });
    } catch {
      // Never disclose which field failed verification.
      setClaimError(GENERIC_CLAIM_ERROR);
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <div className="mx-auto max-w-xl space-y-5">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Claim Profile</h1>
          <p className="text-sm text-slate-600">
            Enter your MediVault ID and verification details to link a hospital-created profile.
          </p>
        </div>
        <Link to="/profiles" className="text-sm font-medium text-teal-700 hover:text-teal-800">
          Back to profiles
        </Link>
      </div>

      {claimableQuery.isLoading && <p className="text-sm text-slate-600">Loading claimable profiles...</p>}

      {claimableQuery.isError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          Unable to load claimable profiles right now.
        </div>
      )}

      {!claimableQuery.isLoading && !claimableQuery.isError && claimable.length > 0 && (
        <div
          role="status"
          className="rounded-xl border border-teal-200 bg-teal-50 p-4 text-sm text-teal-900 space-y-2"
        >
          <p className="font-medium">
            A hospital created a profile for your mobile number. Enter its MV-ID and details below.
          </p>
          <ul className="list-disc space-y-1 pl-5 font-medium">
            {claimable.map((item, index) => {
              const maskedLabel = formatClaimableName(item?.maskedName) || '\u2022\u2022\u2022\u2022\u2022';
              return <li key={item.id ?? `${maskedLabel}-${index}`}>{maskedLabel}</li>;
            })}
          </ul>
        </div>
      )}

      <form
        onSubmit={handleSubmit}
        className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm space-y-4"
        noValidate
      >
        {claimError && (
          <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
            {claimError}
          </div>
        )}

        <div>
          <label htmlFor="mvId" className="block text-sm font-medium text-slate-700">
            MV-ID
          </label>
          <input
            id="mvId"
            name="mvId"
            type="text"
            maxLength={64}
            placeholder="e.g. MV-AB12CD34"
            value={values.mvId}
            onChange={(event) => updateField('mvId', event.target.value.toUpperCase())}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm uppercase focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.mvId && <p className="mt-1 text-xs text-red-700">{fieldErrors.mvId}</p>}
        </div>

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
          <label htmlFor="aadhaar" className="block text-sm font-medium text-slate-700">
            Aadhaar (demo)
          </label>
          <input
            id="aadhaar"
            name="aadhaar"
            type="text"
            inputMode="numeric"
            maxLength={12}
            placeholder="Optional, 12 digits starting with 0"
            value={values.aadhaar}
            onChange={(event) => updateField('aadhaar', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
          />
          {fieldErrors.aadhaar && <p className="mt-1 text-xs text-red-700">{fieldErrors.aadhaar}</p>}
        </div>

        <button
          type="submit"
          disabled={isSubmitting}
          className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
        >
          {isSubmitting ? 'Claiming...' : 'Claim profile'}
        </button>
      </form>
    </div>
  );
}
