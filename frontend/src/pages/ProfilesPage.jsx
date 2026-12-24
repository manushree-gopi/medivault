import { Link, useLocation } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { fetchClaimableProfiles } from '../api.js';
import { useProfiles } from '../context/ProfileContext.jsx';

const STATUS_BADGE_STYLES = {
  UNCLAIMED: 'bg-amber-100 text-amber-800',
  ACTIVE: 'bg-emerald-50 text-emerald-800',
};

export function ProfilesPage() {
  const location = useLocation();
  const { profiles, isLoading, isError, selectedProfileId, setSelectedProfileId } = useProfiles();
  const claimSuccess = location.state?.claimSuccess;

  const claimableQuery = useQuery({
    queryKey: ['claimableProfiles'],
    queryFn: fetchClaimableProfiles,
  });

  const claimableProfiles = claimableQuery.data ?? [];

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">My Profiles</h1>
          <p className="text-sm text-slate-600">Manage family health profiles linked to your account.</p>
        </div>

        <Link
          to="/profiles/new"
          className="inline-flex items-center justify-center rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800"
        >
          Add profile
        </Link>
      </div>

      {claimSuccess && (
        <div
          role="status"
          className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
        >
          {claimSuccess}
        </div>
      )}

      {claimableProfiles.length > 0 && (
        <div
          role="status"
          className="flex flex-col gap-2 rounded-xl border border-teal-200 bg-teal-50 px-4 py-3 text-sm text-teal-900 sm:flex-row sm:items-center sm:justify-between"
        >
          <span>A hospital created a profile for you</span>
          <Link to="/claim" className="font-semibold text-teal-800 underline hover:text-teal-950">
            Claim profile
          </Link>
        </div>
      )}

      {isLoading && <p className="text-sm text-slate-600">Loading profiles...</p>}

      {isError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          Unable to load profiles right now. Please try again.
        </div>
      )}

      {!isLoading && !isError && profiles.length === 0 && (
        <div className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center">
          <p className="text-sm text-slate-600">No profiles yet. Add your first profile to get started.</p>
          <Link
            to="/profiles/new"
            className="mt-4 inline-flex items-center justify-center rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800"
          >
            Add profile
          </Link>
        </div>
      )}

      {!isLoading && !isError && profiles.length > 0 && (
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {profiles.map((profile) => {
            const isSelected = profile.id === selectedProfileId;
            const statusStyle = STATUS_BADGE_STYLES[profile.status];
            return (
              <div
                key={profile.id}
                className={`rounded-xl border bg-white p-5 shadow-sm transition ${
                  isSelected ? 'border-teal-600 ring-1 ring-teal-600' : 'border-slate-200'
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <h2 className="text-base font-semibold text-slate-900">{profile.fullName}</h2>
                    {profile.relation && <p className="text-xs text-slate-500">{profile.relation}</p>}
                  </div>
                  <div className="flex flex-wrap items-center justify-end gap-1.5">
                    {statusStyle && (
                      <span className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${statusStyle}`}>
                        {profile.status}
                      </span>
                    )}
                    {profile.role && (
                      <span className="rounded-full bg-teal-50 px-2.5 py-0.5 text-xs font-medium text-teal-800">
                        {profile.role}
                      </span>
                    )}
                  </div>
                </div>

                <dl className="mt-4 space-y-1.5 text-sm text-slate-700">
                  <div className="flex justify-between gap-2">
                    <dt className="text-slate-500">MV-ID</dt>
                    <dd className="font-mono text-xs font-semibold text-slate-900">{profile.mvId}</dd>
                  </div>
                  <div className="flex justify-between gap-2">
                    <dt className="text-slate-500">Masked Aadhaar</dt>
                    <dd className="font-mono text-xs text-slate-800">{profile.aadhaarMasked || 'Not added'}</dd>
                  </div>
                </dl>

                <div className="mt-4 pt-3 border-t border-slate-100 flex justify-end">
                  <button
                    type="button"
                    onClick={() => setSelectedProfileId(profile.id)}
                    className={`text-xs font-medium ${
                      isSelected ? 'text-teal-700' : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {isSelected ? 'Selected in header' : 'Select profile'}
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
