import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { fetchHospitalPatients } from '../api.js';
import { StatusBadge } from './StatusBadge.jsx';

const PAGE_SIZE = 10;

function formatLinkedDate(isoTimestamp) {
  if (!isoTimestamp) {
    return '—';
  }
  const date = new Date(isoTimestamp);
  if (Number.isNaN(date.getTime())) {
    return '—';
  }
  return new Intl.DateTimeFormat('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    timeZone: 'Asia/Kolkata',
  }).format(date);
}

export function HospitalPatientsTab({ hospitalId, hospitalStatus, hospitalRole }) {
  const navigate = useNavigate();
  const [page, setPage] = useState(0);
  const canViewVisits = hospitalRole === 'DOCTOR' || hospitalRole === 'NURSE';

  useEffect(() => {
    setPage(0);
  }, [hospitalId]);

  const isActiveHospital = hospitalStatus === 'ACTIVE';

  const patientsQuery = useQuery({
    queryKey: ['hospitalPatients', hospitalId, page],
    queryFn: () => fetchHospitalPatients(hospitalId, page, PAGE_SIZE),
    enabled: isActiveHospital,
  });

  if (!isActiveHospital) {
    return (
      <div className="rounded-xl border border-slate-200 bg-white p-6 text-sm text-slate-600 shadow-sm">
        {hospitalStatus === 'PENDING'
          ? 'Waiting for approval. Patient records are available once the hospital is active.'
          : 'This hospital is not active.'}
      </div>
    );
  }

  if (patientsQuery.isLoading) {
    return <p className="text-sm text-slate-600">Loading patients...</p>;
  }

  if (patientsQuery.isError) {
    return (
      <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
        Unable to load patients right now.
      </div>
    );
  }

  const data = patientsQuery.data ?? {};
  const patients = Array.isArray(data.content) ? data.content : [];
  const currentPage = typeof data.page === 'number' ? data.page : page;
  const totalPages = typeof data.totalPages === 'number' ? data.totalPages : 0;
  const hasPrevious = currentPage > 0;
  const hasNext = currentPage + 1 < totalPages;

  if (patients.length === 0) {
    return (
      <div className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center">
        <p className="text-sm text-slate-600">No patients linked to this hospital yet.</p>
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white shadow-sm">
        <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
          <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-600">
            <tr>
              <th scope="col" className="px-4 py-3">MV-ID</th>
              <th scope="col" className="px-4 py-3">Full name</th>
              <th scope="col" className="px-4 py-3">Status</th>
              <th scope="col" className="px-4 py-3">Linked date</th>
              {canViewVisits && (
                <th scope="col" className="px-4 py-3 text-right">
                  Actions
                </th>
              )}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {patients.map((patient) => {
              const targetProfileId = patient.profileId || patient.id || patient.mvId;
              return (
                <tr key={patient.mvId}>
                  <td className="whitespace-nowrap px-4 py-3 font-mono text-xs font-semibold text-slate-900">
                    {patient.mvId}
                  </td>
                  <td className="px-4 py-3 font-medium text-slate-900">{patient.fullName}</td>
                  <td className="whitespace-nowrap px-4 py-3">
                    <StatusBadge status={patient.status} />
                  </td>
                  <td className="whitespace-nowrap px-4 py-3 text-slate-600">
                    {formatLinkedDate(patient.linkedAt)}
                  </td>
                  {canViewVisits && (
                    <td className="whitespace-nowrap px-4 py-3 text-right">
                      <button
                        type="button"
                        onClick={() =>
                          navigate(`/hospitals/${hospitalId}/patients/${targetProfileId}`, {
                            state: {
                              fullName: patient.fullName,
                              mvId: patient.mvId,
                            },
                          })
                        }
                        className="rounded-lg border border-teal-700 bg-white px-3 py-1 text-xs font-medium text-teal-800 hover:bg-teal-50"
                      >
                        Visits
                      </button>
                    </td>
                  )}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <div className="flex items-center justify-between gap-3">
        <button
          type="button"
          onClick={() => setPage((prev) => Math.max(0, prev - 1))}
          disabled={!hasPrevious || patientsQuery.isFetching}
          className="rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-100 disabled:cursor-not-allowed disabled:opacity-50"
        >
          Previous
        </button>

        <span className="text-xs font-medium text-slate-600">
          Page {currentPage + 1} of {Math.max(totalPages, 1)}
        </span>

        <button
          type="button"
          onClick={() => setPage((prev) => prev + 1)}
          disabled={!hasNext || patientsQuery.isFetching}
          className="rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-100 disabled:cursor-not-allowed disabled:opacity-50"
        >
          Next
        </button>
      </div>
    </div>
  );
}
