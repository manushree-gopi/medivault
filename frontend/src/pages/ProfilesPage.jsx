import { Link, useLocation } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { fetchClaimableProfiles } from '../api.js';
import { useProfiles } from '../context/ProfileContext.jsx';
import { formatAgeAndGender } from '../profileUtils.js';
import { FamilyAccessSection } from '../components/FamilyAccessSection.jsx';
import { PendingInvitesSection } from '../components/PendingInvitesSection.jsx';
import { ProfileVisitsTimeline } from '../components/ProfileVisitsTimeline.jsx';

export function ProfilesPage() {
  const location = useLocation();
  const {
    profiles,
    isLoading,
    isError,
    selectedProfileId,
    setSelectedProfileId,
    selectedProfile,
  } = useProfiles();
  const claimSuccess = location.state?.claimSuccess;

  const claimableQuery = useQuery({
    queryKey: ['claimableProfiles'],
    queryFn: fetchClaimableProfiles,
  });

  const claimableProfiles = claimableQuery.data ?? [];
  const selectedAgeAndGender = selectedProfile
    ? formatAgeAndGender(selectedProfile.dob, selectedProfile.gender)
    : null;
  const canManageFamilyAccess =
    selectedProfile?.role === 'OWNER' || selectedProfile?.role === 'GUARDIAN';

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="min-w-0">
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

      <PendingInvitesSection />

      {isLoading && <p className="text-sm text-slate-600">Loading profiles...</p>}

      {isError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          Unable to load profiles right now. Please try again.
        </div>
      )}

      {!isLoading && !isError && selectedProfile && (
        <>
          <section
            aria-label="Selected profile"
            className="rounded-xl border border-teal-200 bg-teal-50/70 px-4 py-3"
          >
            <p className="text-xs font-semibold uppercase tracking-wide text-teal-800">
              Selected profile
            </p>
            <div className="mt-1 flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
              <div className="min-w-0">
                <p className="break-words text-base font-semibold text-slate-900">
                  {selectedProfile.fullName}
                </p>
                {selectedAgeAndGender && (
                  <p className="text-sm text-slate-700">{selectedAgeAndGender}</p>
                )}
              </div>
              <span className="font-mono text-xs font-semibold text-teal-900">
                {selectedProfile.mvId}
              </span>
            </div>
          </section>

          <ProfileVisitsTimeline profileId={selectedProfile.id} />

          {canManageFamilyAccess && (
            <FamilyAccessSection key={selectedProfile.id} profileId={selectedProfile.id} />
          )}
        </>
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
            const isUnclaimed = profile.status === 'UNCLAIMED';
            const ageAndGender = formatAgeAndGender(profile.dob, profile.gender);
            const relation = typeof profile.relation === 'string' ? profile.relation.trim() : '';
            const showAadhaarRow = profile.role === 'OWNER' || profile.role === 'GUARDIAN';

            return (
              <article
                key={profile.id}
                aria-label={profile.fullName}
                className={`rounded-xl border bg-white p-5 shadow-sm transition ${
                  isSelected ? 'border-teal-600 ring-1 ring-teal-600' : 'border-slate-200'
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <h2 className="break-words text-base font-semibold text-slate-900">
                      {profile.fullName}
                    </h2>
                    {ageAndGender && <p className="mt-0.5 text-sm text-slate-600">{ageAndGender}</p>}
                    {relation && <p className="mt-0.5 text-xs text-slate-500">{relation}</p>}
                  </div>
                  <div className="flex flex-wrap items-center justify-end gap-1.5">
                    {profile.role && (
                      <span className="rounded-full bg-teal-50 px-2.5 py-0.5 text-xs font-medium text-teal-800">
                        {profile.role}
                      </span>
                    )}
                    {isUnclaimed && (
                      <span className="rounded-full bg-amber-100 px-2.5 py-0.5 text-xs font-medium text-amber-800">
                        UNCLAIMED
                      </span>
                    )}
                  </div>
                </div>

                <dl className="mt-4 space-y-1.5 text-sm text-slate-700">
                  <div className="flex justify-between gap-2">
                    <dt className="text-slate-500">MV-ID</dt>
                    <dd className="font-mono text-xs font-semibold text-slate-900">{profile.mvId}</dd>
                  </div>
                  {showAadhaarRow && (
                    <div className="flex justify-between gap-2">
                      <dt className="text-slate-500">Masked Aadhaar</dt>
                      <dd className="font-mono text-xs text-slate-800">
                        {profile.aadhaarMasked || 'Not added'}
                      </dd>
                    </div>
                  )}
                </dl>

                <div className="mt-4 flex justify-end border-t border-slate-100 pt-3">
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
              </article>
            );
          })}
        </div>
      )}

      <section
        aria-label="Hospital registration"
        className="flex flex-col gap-3 rounded-xl border border-slate-200 bg-white px-5 py-4 shadow-sm sm:flex-row sm:items-center sm:justify-between"
      >
        <div>
          <h2 className="text-sm font-semibold text-slate-900">Manage a hospital or clinic?</h2>
          <p className="text-sm text-slate-600">
            Register your facility to add patients and record visits.
          </p>
        </div>
        <Link
          to="/hospitals"
          className="inline-flex shrink-0 items-center justify-center rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
        >
          Register your hospital
        </Link>
      </section>
    </div>
  );
}
