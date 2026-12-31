import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  fetchProfileAccess,
  revokeOrCancelProfileAccess,
  shareProfileAccess,
  updateProfileAccess,
} from '../api.js';
import { validateMobile } from '../validation.js';
import { StatusBadge } from './StatusBadge.jsx';

const SHARE_RELATIONS = [
  { value: 'FATHER', label: 'Father' },
  { value: 'MOTHER', label: 'Mother' },
  { value: 'SPOUSE', label: 'Spouse' },
  { value: 'SON', label: 'Son' },
  { value: 'DAUGHTER', label: 'Daughter' },
  { value: 'BROTHER', label: 'Brother' },
  { value: 'SISTER', label: 'Sister' },
  { value: 'OTHER', label: 'Other' },
];

const SHARE_RELATION_LABELS = Object.fromEntries(
  SHARE_RELATIONS.map((option) => [option.value, option.label]),
);

const MAX_SHARED_NAME_LENGTH = 100;

const PERMISSION_OPTIONS = [
  { key: 'canView', label: 'View' },
  { key: 'canDownload', label: 'Download' },
  { key: 'canGenerateQr', label: 'Emergency QR' },
];

const INITIAL_PERMISSIONS = {
  canView: true,
  canDownload: false,
  canGenerateQr: false,
};

function formatShareRelation(relation) {
  if (typeof relation !== 'string') {
    return null;
  }
  const normalized = relation.trim().toUpperCase();
  if (!normalized) {
    return null;
  }
  return SHARE_RELATION_LABELS[normalized] ?? `${normalized[0]}${normalized.slice(1).toLowerCase()}`;
}

function buildShareGrantDisplay(grant) {
  const name = typeof grant?.sharedName === 'string' ? grant.sharedName.trim() : '';
  const relation = formatShareRelation(grant?.sharedRelation);
  const mobileMasked = typeof grant?.mobileMasked === 'string' ? grant.mobileMasked.trim() : '';
  const labelParts = [name, relation].filter(Boolean);
  return {
    text: [...labelParts, mobileMasked].filter(Boolean).join(' \u00b7 '),
    hasLabels: labelParts.length > 0,
  };
}

function formatShareError(error) {
  if (error?.status === 400) {
    if (/own mobile/i.test(error.message || '')) {
      return 'You cannot share a profile with your own mobile number.';
    }
    return error.message || 'Please enter a valid 10-digit mobile number.';
  }
  if (error?.status === 409) {
    return 'This mobile number already has pending or active access to this profile.';
  }
  if (error?.status === 404) {
    return 'You do not have permission to share this profile.';
  }
  return 'Unable to share access right now. Please try again.';
}

function formatGrantActionError(error, fallbackMessage) {
  if (error?.status === 409) {
    return 'Owner access cannot be modified or removed.';
  }
  if (error?.status === 404) {
    return 'This access grant is no longer active.';
  }
  return fallbackMessage;
}

/**
 * Allows an OWNER or GUARDIAN to share a profile and manage existing family access grants.
 */
export function FamilyAccessSection({ profileId }) {
  const queryClient = useQueryClient();

  const [mobile, setMobile] = useState('');
  const [sharedName, setSharedName] = useState('');
  const [sharedRelation, setSharedRelation] = useState('');
  const [permissions, setPermissions] = useState(INITIAL_PERMISSIONS);
  const [mobileError, setMobileError] = useState('');
  const [nameError, setNameError] = useState('');
  const [shareError, setShareError] = useState('');
  const [grantError, setGrantError] = useState('');
  const [statusMessage, setStatusMessage] = useState('');
  const [isSharing, setIsSharing] = useState(false);
  const [busyGrantId, setBusyGrantId] = useState(null);
  const [confirmGrantId, setConfirmGrantId] = useState(null);

  const accessQuery = useQuery({
    queryKey: ['profileAccess', profileId],
    queryFn: () => fetchProfileAccess(profileId),
    enabled: Boolean(profileId),
  });

  if (!profileId) {
    return null;
  }

  const grants = Array.isArray(accessQuery.data) ? accessQuery.data : [];

  async function handleShareSubmit(event) {
    event.preventDefault();
    setShareError('');
    setGrantError('');
    setStatusMessage('');

    const validationError = validateMobile(mobile, {
      required: true,
      label: 'Mobile number',
    });
    const trimmedName = sharedName.trim();
    const sharedNameError =
      trimmedName.length > MAX_SHARED_NAME_LENGTH
        ? `Name must be at most ${MAX_SHARED_NAME_LENGTH} characters.`
        : '';

    if (validationError || sharedNameError) {
      setMobileError(validationError);
      setNameError(sharedNameError);
      return;
    }

    setMobileError('');
    setNameError('');
    setIsSharing(true);
    try {
      const payload = {
        mobile: mobile.trim(),
        canView: permissions.canView,
        canDownload: permissions.canDownload,
        canGenerateQr: permissions.canGenerateQr,
      };
      if (trimmedName) {
        payload.sharedName = trimmedName;
      }
      if (sharedRelation) {
        payload.sharedRelation = sharedRelation;
      }

      await shareProfileAccess(profileId, payload);
      setMobile('');
      setSharedName('');
      setSharedRelation('');
      setPermissions(INITIAL_PERMISSIONS);
      setStatusMessage('Invite sent.');
      await queryClient.invalidateQueries({ queryKey: ['profileAccess', profileId] });
    } catch (err) {
      setShareError(formatShareError(err));
    } finally {
      setIsSharing(false);
    }
  }

  async function handlePermissionToggle(grant, field) {
    setGrantError('');
    setStatusMessage('');
    setBusyGrantId(grant.id);

    try {
      await updateProfileAccess(profileId, grant.id, {
        canView: grant.canView,
        canDownload: grant.canDownload,
        canGenerateQr: grant.canGenerateQr,
        [field]: !grant[field],
      });
      setStatusMessage('Permissions updated.');
      await queryClient.invalidateQueries({ queryKey: ['profileAccess', profileId] });
    } catch (err) {
      setGrantError(
        formatGrantActionError(err, 'Unable to update permissions right now. Please try again.'),
      );
      if (err?.status === 404) {
        await queryClient.invalidateQueries({ queryKey: ['profileAccess', profileId] });
      }
    } finally {
      setBusyGrantId(null);
    }
  }

  async function handleConfirmRemove(grant) {
    setGrantError('');
    setStatusMessage('');
    setBusyGrantId(grant.id);

    try {
      await revokeOrCancelProfileAccess(profileId, grant.id);
      setConfirmGrantId(null);
      setStatusMessage(grant.status === 'PENDING' ? 'Invite cancelled.' : 'Access revoked.');
      await queryClient.invalidateQueries({ queryKey: ['profileAccess', profileId] });
    } catch (err) {
      setConfirmGrantId(null);
      setGrantError(
        formatGrantActionError(err, 'Unable to remove access right now. Please try again.'),
      );
      if (err?.status === 404) {
        await queryClient.invalidateQueries({ queryKey: ['profileAccess', profileId] });
      }
    } finally {
      setBusyGrantId(null);
    }
  }

  return (
    <section aria-label="Family access" className="space-y-4">
      <div>
        <h2 className="text-lg font-semibold text-slate-900">Family access</h2>
        <p className="text-sm text-slate-600">
          Share this profile with family members and manage what they can access.
        </p>
      </div>

      <form
        aria-label="Share access"
        onSubmit={handleShareSubmit}
        className="space-y-4 rounded-xl border border-slate-200 bg-white p-4 shadow-sm sm:p-5"
        noValidate
      >
        {shareError && (
          <div
            role="alert"
            className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
          >
            {shareError}
          </div>
        )}

        <div>
          <label htmlFor="share-mobile" className="block text-sm font-medium text-slate-700">
            Mobile number
          </label>
          <input
            id="share-mobile"
            name="mobile"
            type="tel"
            inputMode="numeric"
            maxLength={10}
            placeholder="10-digit mobile number"
            value={mobile}
            onChange={(event) => {
              setMobile(event.target.value);
              if (mobileError) {
                setMobileError('');
              }
            }}
            className="mt-1 w-full min-w-0 rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none sm:max-w-xs"
            required
          />
          {mobileError && <p className="mt-1 text-xs text-red-700">{mobileError}</p>}
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div className="min-w-0">
            <label htmlFor="share-name" className="block text-sm font-medium text-slate-700">
              Name
            </label>
            <input
              id="share-name"
              name="sharedName"
              type="text"
              maxLength={MAX_SHARED_NAME_LENGTH}
              placeholder="Optional"
              value={sharedName}
              onChange={(event) => {
                setSharedName(event.target.value);
                if (nameError) {
                  setNameError('');
                }
              }}
              className="mt-1 w-full min-w-0 rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            />
            {nameError && <p className="mt-1 text-xs text-red-700">{nameError}</p>}
          </div>

          <div className="min-w-0">
            <label htmlFor="share-relation" className="block text-sm font-medium text-slate-700">
              Relation
            </label>
            <select
              id="share-relation"
              name="sharedRelation"
              value={sharedRelation}
              onChange={(event) => setSharedRelation(event.target.value)}
              className="mt-1 w-full min-w-0 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            >
              <option value="">Select relation (optional)</option>
              {SHARE_RELATIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          </div>
        </div>

        <fieldset className="space-y-2">
          <legend className="text-sm font-medium text-slate-700">Permissions</legend>
          <div className="flex flex-wrap gap-x-5 gap-y-2">
            {PERMISSION_OPTIONS.map((option) => (
              <label
                key={option.key}
                htmlFor={`share-${option.key}`}
                className="inline-flex items-center gap-2 text-sm text-slate-700"
              >
                <input
                  id={`share-${option.key}`}
                  type="checkbox"
                  checked={permissions[option.key]}
                  onChange={(event) =>
                    setPermissions((prev) => ({
                      ...prev,
                      [option.key]: event.target.checked,
                    }))
                  }
                  className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-600"
                />
                <span>{option.label}</span>
              </label>
            ))}
          </div>
        </fieldset>

        <p className="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-900">
          Download and Emergency QR permissions are saved, though those features are not available
          yet. They will be useful in emergencies once available.
        </p>

        <div>
          <button
            type="submit"
            disabled={isSharing}
            className="w-full rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50 sm:w-auto"
          >
            {isSharing ? 'Sharing...' : 'Share access'}
          </button>
        </div>
      </form>

      {statusMessage && (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
        >
          {statusMessage}
        </div>
      )}

      {grantError && (
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          {grantError}
        </div>
      )}

      {accessQuery.isLoading && (
        <p className="text-sm text-slate-600">Loading family access...</p>
      )}

      {accessQuery.isError && (
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          Unable to load family access right now.
        </div>
      )}

      {!accessQuery.isLoading && !accessQuery.isError && grants.length > 0 && (
        <ul
          aria-label="Family access grants"
          className="divide-y divide-slate-200 rounded-xl border border-slate-200 bg-white shadow-sm"
        >
          {grants.map((grant) => {
            const isOwner = grant.role === 'OWNER';
            const isBusy = busyGrantId === grant.id;
            const isConfirming = confirmGrantId === grant.id;
            const isPending = grant.status === 'PENDING';
            const grantDisplay = buildShareGrantDisplay(grant);

            return (
              <li key={grant.id} className="flex min-w-0 flex-col gap-3 p-4">
                <div className="flex min-w-0 flex-wrap items-start justify-between gap-2 sm:items-center">
                  <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2">
                    <span
                      className={`min-w-0 max-w-full wrap-anywhere text-sm font-medium text-slate-900${
                        grantDisplay.hasLabels ? '' : ' font-mono'
                      }`}
                    >
                      {grantDisplay.text}
                    </span>
                    <span className="shrink-0 rounded-full bg-teal-50 px-2.5 py-0.5 text-xs font-medium text-teal-800">
                      {grant.role}
                    </span>
                  </div>
                  <StatusBadge status={grant.status} />
                </div>

                {!isOwner && (
                  <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                    <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
                      {PERMISSION_OPTIONS.map((option) => (
                        <label
                          key={option.key}
                          htmlFor={`grant-${grant.id}-${option.key}`}
                          className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-700"
                        >
                          <input
                            id={`grant-${grant.id}-${option.key}`}
                            type="checkbox"
                            checked={Boolean(grant[option.key])}
                            disabled={isBusy}
                            onChange={() => handlePermissionToggle(grant, option.key)}
                            className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-600 disabled:opacity-50"
                          />
                          <span>{option.label}</span>
                        </label>
                      ))}
                    </div>

                    {isConfirming ? (
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-xs font-medium text-slate-700">
                          {isPending
                            ? 'Cancel this pending invite?'
                            : 'Revoke access for this person?'}
                        </span>
                        <button
                          type="button"
                          disabled={isBusy}
                          onClick={() => handleConfirmRemove(grant)}
                          className="rounded-lg bg-red-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-red-700 disabled:opacity-50"
                        >
                          {isBusy
                            ? 'Updating...'
                            : isPending
                              ? 'Confirm cancel'
                              : 'Confirm revoke'}
                        </button>
                        <button
                          type="button"
                          disabled={isBusy}
                          onClick={() => setConfirmGrantId(null)}
                          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                        >
                          Keep
                        </button>
                      </div>
                    ) : (
                      <button
                        type="button"
                        disabled={isBusy}
                        onClick={() => {
                          setGrantError('');
                          setStatusMessage('');
                          setConfirmGrantId(grant.id);
                        }}
                        className="self-start rounded-lg border border-red-300 bg-white px-3 py-1.5 text-xs font-medium text-red-700 hover:bg-red-50 disabled:opacity-50 sm:self-auto"
                      >
                        {isPending ? 'Cancel' : 'Revoke'}
                      </button>
                    )}
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
