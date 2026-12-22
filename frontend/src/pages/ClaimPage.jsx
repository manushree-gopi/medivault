import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { claimProfile, fetchClaimableProfiles } from '../api.js';
import { useProfiles } from '../context/ProfileContext.jsx';

export function ClaimPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { setSelectedProfileId } = useProfiles();

  const [dobById, setDobById] = useState({});
  const [errorById, setErrorById] = useState({});
  const [submittingId, setSubmittingId] = useState(null);

  const claimableQuery = useQuery({
    queryKey: ['claimableProfiles'],
    queryFn: fetchClaimableProfiles,
  });

  const claimable = claimableQuery.data ?? [];

  async function handleClaim(event, profileId) {
    event.preventDefault();
    const dob = dobById[profileId] || '';
    if (!dob) {
      setErrorById((prev) => ({ ...prev, [profileId]: 'Please enter the date of birth.' }));
      return;
    }

    setErrorById((prev) => ({ ...prev, [profileId]: '' }));
    setSubmittingId(profileId);
    try {
      const claimed = await claimProfile(profileId, dob);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['profiles'] }),
        queryClient.invalidateQueries({ queryKey: ['claimableProfiles'] }),
      ]);
      if (claimed?.id) {
        setSelectedProfileId(claimed.id);
      }
      navigate('/profiles');
    } catch {
      setErrorById((prev) => ({
        ...prev,
        [profileId]: 'Unable to claim this profile. Please check the date of birth and try again.',
      }));
    } finally {
      setSubmittingId(null);
    }
  }

  return (
    <div className="mx-auto max-w-xl space-y-5">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Claim Profile</h1>
          <p className="text-sm text-slate-600">Verify the date of birth to link a hospital-created profile.</p>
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

      {!claimableQuery.isLoading && !claimableQuery.isError && claimable.length === 0 && (
        <div className="rounded-xl border border-slate-200 bg-white p-6 text-center text-sm text-slate-600">
          No hospital-created profiles are waiting to be claimed.
        </div>
      )}

      {claimable.map((item) => {
        const isSubmitting = submittingId === item.id;
        const itemError = errorById[item.id];
        return (
          <form
            key={item.id}
            onSubmit={(event) => handleClaim(event, item.id)}
            className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm space-y-4"
            noValidate
          >
            <div>
              <p className="text-xs uppercase tracking-wide text-slate-500">Unclaimed profile</p>
              <p className="mt-0.5 text-lg font-semibold text-slate-900">{item.maskedName}</p>
            </div>

            {itemError && (
              <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-800">
                {itemError}
              </div>
            )}

            <div>
              <label htmlFor={`dob-${item.id}`} className="block text-sm font-medium text-slate-700">
                Date of birth
              </label>
              <input
                id={`dob-${item.id}`}
                type="date"
                value={dobById[item.id] || ''}
                onChange={(event) => {
                  const nextDob = event.target.value;
                  setDobById((prev) => ({ ...prev, [item.id]: nextDob }));
                }}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
                required
              />
            </div>

            <button
              type="submit"
              disabled={isSubmitting}
              className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
            >
              {isSubmitting ? 'Claiming...' : 'Claim profile'}
            </button>
          </form>
        );
      })}
    </div>
  );
}
