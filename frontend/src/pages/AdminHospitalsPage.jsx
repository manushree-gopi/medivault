import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { approveHospital, fetchAdminHospitals, rejectHospital } from '../api.js';
import { StatusBadge } from '../components/StatusBadge.jsx';

export function AdminHospitalsPage() {
  const queryClient = useQueryClient();
  const [actionError, setActionError] = useState('');
  const [actionStatus, setActionStatus] = useState('');
  const [notAvailable, setNotAvailable] = useState(false);
  const [busyHospitalId, setBusyHospitalId] = useState(null);

  const pendingQuery = useQuery({
    queryKey: ['adminHospitals', 'PENDING'],
    queryFn: () => fetchAdminHospitals('PENDING'),
  });

  if (notAvailable || (pendingQuery.isError && pendingQuery.error?.status === 404)) {
    return (
      <div className="rounded-xl border border-slate-200 bg-white p-6 text-center shadow-sm">
        <p className="text-base font-medium text-slate-800">Not available</p>
      </div>
    );
  }

  const hospitals = pendingQuery.data ?? [];

  async function handleDecision(hospitalId, action) {
    setActionError('');
    setActionStatus('');
    setBusyHospitalId(hospitalId);

    try {
      if (action === 'approve') {
        await approveHospital(hospitalId);
        setActionStatus('Hospital approved.');
      } else {
        await rejectHospital(hospitalId);
        setActionStatus('Hospital rejected.');
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['adminHospitals', 'PENDING'] }),
        queryClient.invalidateQueries({ queryKey: ['myHospitals'] }),
      ]);
    } catch (err) {
      if (err?.status === 404) {
        setNotAvailable(true);
      } else if (err?.status === 409) {
        setActionError('This hospital has already been decided.');
      } else {
        setActionError('Unable to update hospital status right now. Please try again.');
      }
    } finally {
      setBusyHospitalId(null);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-slate-900">Pending Hospital Approvals</h1>
        <p className="text-sm text-slate-600">Review newly registered hospitals awaiting approval.</p>
      </div>

      {actionStatus && (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
        >
          {actionStatus}
        </div>
      )}

      {actionError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          {actionError}
        </div>
      )}

      {pendingQuery.isLoading && (
        <p className="text-sm text-slate-600">Loading pending hospitals...</p>
      )}

      {pendingQuery.isError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          Unable to load pending hospitals right now. Please try again.
        </div>
      )}

      {!pendingQuery.isLoading && !pendingQuery.isError && hospitals.length === 0 && (
        <div className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center">
          <p className="text-sm text-slate-600">No pending hospitals to review.</p>
        </div>
      )}

      {!pendingQuery.isLoading && !pendingQuery.isError && hospitals.length > 0 && (
        <div className="space-y-3">
          {hospitals.map((hospital) => {
            const isBusy = busyHospitalId === hospital.id;
            return (
              <article
                key={hospital.id}
                aria-label={hospital.name}
                className="flex flex-col gap-4 rounded-xl border border-slate-200 bg-white p-5 shadow-sm sm:flex-row sm:items-center sm:justify-between"
              >
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <h2 className="text-base font-semibold text-slate-900">{hospital.name}</h2>
                    <StatusBadge status={hospital.status} />
                  </div>
                  <p className="text-sm text-slate-600">{hospital.city}</p>
                  <p className="text-xs text-slate-500">
                    Registration number (not verified):{' '}
                    <span className="font-mono text-slate-700">{hospital.registrationNumber}</span>
                  </p>
                </div>

                <div className="flex shrink-0 items-center gap-2">
                  <button
                    type="button"
                    disabled={isBusy}
                    onClick={() => handleDecision(hospital.id, 'approve')}
                    className="rounded-lg bg-teal-700 px-3.5 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
                  >
                    Approve
                  </button>
                  <button
                    type="button"
                    disabled={isBusy}
                    onClick={() => handleDecision(hospital.id, 'reject')}
                    className="rounded-lg border border-red-300 bg-white px-3.5 py-2 text-sm font-medium text-red-700 hover:bg-red-50 disabled:opacity-50"
                  >
                    Reject
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      )}
    </div>
  );
}
