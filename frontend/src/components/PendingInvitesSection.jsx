import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { acceptAccessInvite, declineAccessInvite, fetchAccessInvites } from '../api.js';

function getInvitePermissions(invite) {
  const permissions = [];
  if (invite.canView) {
    permissions.push('View');
  }
  if (invite.canDownload) {
    permissions.push('Download');
  }
  if (invite.canGenerateQr) {
    permissions.push('Emergency QR');
  }
  return permissions;
}

/**
 * Displays the signed-in caller's pending family access invites with Accept and Decline actions.
 */
export function PendingInvitesSection() {
  const queryClient = useQueryClient();
  const [busyInviteId, setBusyInviteId] = useState(null);
  const [actionError, setActionError] = useState('');
  const [statusMessage, setStatusMessage] = useState('');

  const invitesQuery = useQuery({
    queryKey: ['accessInvites'],
    queryFn: fetchAccessInvites,
  });

  const invites = Array.isArray(invitesQuery.data) ? invitesQuery.data : [];

  async function handleDecision(inviteId, decision) {
    setActionError('');
    setStatusMessage('');
    setBusyInviteId(inviteId);

    try {
      if (decision === 'accept') {
        await acceptAccessInvite(inviteId);
        setStatusMessage('Invite accepted.');
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ['accessInvites'] }),
          queryClient.invalidateQueries({ queryKey: ['profiles'] }),
        ]);
      } else {
        await declineAccessInvite(inviteId);
        setStatusMessage('Invite declined.');
        await queryClient.invalidateQueries({ queryKey: ['accessInvites'] });
      }
    } catch (err) {
      if (err?.status === 404) {
        setActionError('This invite is no longer available.');
        await queryClient.invalidateQueries({ queryKey: ['accessInvites'] });
      } else {
        setActionError('Unable to update invite right now. Please try again.');
      }
    } finally {
      setBusyInviteId(null);
    }
  }

  if (invitesQuery.isError) {
    return (
      <section aria-label="Pending invites" className="space-y-3">
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          Unable to load pending invites right now.
        </div>
      </section>
    );
  }

  if (invites.length === 0 && !statusMessage && !actionError) {
    return null;
  }

  return (
    <section aria-label="Pending invites" className="space-y-3">
      {invites.length > 0 && (
        <h2 className="text-base font-semibold text-slate-900">Pending family invites</h2>
      )}

      {statusMessage && (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
        >
          {statusMessage}
        </div>
      )}

      {actionError && (
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          {actionError}
        </div>
      )}

      {invites.length > 0 && (
        <div className="space-y-3">
          {invites.map((invite) => {
            const permissions = getInvitePermissions(invite);
            const isBusy = busyInviteId === invite.id;

            return (
              <article
                key={invite.id}
                aria-label={invite.profileFullName}
                className="flex flex-col gap-3 rounded-xl border border-teal-200 bg-white p-4 shadow-sm sm:flex-row sm:items-center sm:justify-between"
              >
                <div className="min-w-0 space-y-1.5">
                  <p className="break-words text-sm font-semibold text-slate-900">
                    {invite.profileFullName}
                  </p>
                  <div className="flex flex-wrap items-center gap-1.5 text-xs text-slate-600">
                    <span>Permissions:</span>
                    {permissions.length > 0 ? (
                      permissions.map((label) => (
                        <span
                          key={label}
                          className="rounded-full bg-slate-100 px-2.5 py-0.5 font-medium text-slate-800"
                        >
                          {label}
                        </span>
                      ))
                    ) : (
                      <span className="text-slate-500">None</span>
                    )}
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    disabled={isBusy}
                    onClick={() => handleDecision(invite.id, 'accept')}
                    className="rounded-lg bg-teal-700 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-teal-800 disabled:opacity-50"
                  >
                    Accept
                  </button>
                  <button
                    type="button"
                    disabled={isBusy}
                    onClick={() => handleDecision(invite.id, 'decline')}
                    className="rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
                  >
                    Decline
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      )}
    </section>
  );
}
