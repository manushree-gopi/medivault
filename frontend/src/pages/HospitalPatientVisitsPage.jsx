import { useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { fetchHospitalPatientVisits, fetchMyHospitals } from '../api.js';
import { AddVisitForm } from '../components/AddVisitForm.jsx';
import { VisitList } from '../components/VisitList.jsx';
import { VISITS_PAGE_SIZE } from '../visitUtils.js';

function findPatientInCache(queryClient, hospitalId, profileId) {
  const cachedPages = queryClient.getQueriesData({ queryKey: ['hospitalPatients', hospitalId] });
  for (const [, data] of cachedPages) {
    const items = Array.isArray(data?.content) ? data.content : [];
    const match = items.find(
      (item) => item.profileId === profileId || item.id === profileId || item.mvId === profileId,
    );
    if (match) {
      return match;
    }
  }
  return null;
}

/**
 * Hospital clinical view for a linked patient's hospital-scoped visits and doctor visit creation.
 */
export function HospitalPatientVisitsPage() {
  const { id: hospitalId, profileId } = useParams();
  const location = useLocation();
  const queryClient = useQueryClient();

  const scopeKey = `${hospitalId}:${profileId}`;
  const [pagination, setPagination] = useState({ scopeKey, page: 0 });
  const [notFoundScope, setNotFoundScope] = useState(null);

  const page = pagination.scopeKey === scopeKey ? pagination.page : 0;
  const notFoundOverride = notFoundScope === scopeKey;

  const cachedPatient = findPatientInCache(queryClient, hospitalId, profileId);
  const patientName = location.state?.fullName || cachedPatient?.fullName || '';
  const patientMvId = location.state?.mvId || cachedPatient?.mvId || '';

  const hospitalsQuery = useQuery({
    queryKey: ['myHospitals'],
    queryFn: fetchMyHospitals,
  });

  const visitsQuery = useQuery({
    queryKey: ['hospitalPatientVisits', hospitalId, profileId, page],
    queryFn: () => fetchHospitalPatientVisits(hospitalId, profileId, page, VISITS_PAGE_SIZE),
  });

  if (notFoundOverride || (visitsQuery.isError && visitsQuery.error?.status === 404)) {
    return (
      <div className="space-y-4 rounded-xl border border-slate-200 bg-white p-6 text-center shadow-sm">
        <p className="text-base font-medium text-slate-800">Not available</p>
        <Link
          to={`/hospitals/${hospitalId}`}
          className="inline-block text-sm font-medium text-teal-700 hover:text-teal-800"
        >
          Back to hospital
        </Link>
      </div>
    );
  }

  const hospitals = hospitalsQuery.data ?? [];
  const hospital = hospitals.find((item) => item.id === hospitalId) ?? null;
  const isDoctor = hospital?.status === 'ACTIVE' && hospital?.role === 'DOCTOR';

  async function handleVisitSaved() {
    setPagination({ scopeKey, page: 0 });
    await Promise.all([
      queryClient.invalidateQueries({
        queryKey: ['hospitalPatientVisits', hospitalId, profileId],
      }),
      queryClient.invalidateQueries({
        queryKey: ['profileVisits', profileId],
      }),
    ]);
  }

  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <Link
          to={`/hospitals/${hospitalId}`}
          className="text-xs font-medium text-teal-700 hover:text-teal-800"
        >
          ← Back to hospital
        </Link>
        <h1 className="text-2xl font-semibold text-slate-900">
          {patientName || 'Patient visits'}
        </h1>
        <p className="text-sm text-slate-600">
          {hospital?.name ? `${hospital.name} · ` : ''}
          {patientMvId ? (
            <>
              MV-ID:{' '}
              <span className="font-mono text-xs font-semibold text-slate-900">
                {patientMvId}
              </span>
            </>
          ) : (
            'Hospital visits'
          )}
        </p>
      </div>

      {isDoctor && !visitsQuery.isLoading && (
        <AddVisitForm
          hospitalId={hospitalId}
          profileId={profileId}
          onVisitSaved={handleVisitSaved}
          onNotFound={() => setNotFoundScope(scopeKey)}
        />
      )}

      <section aria-label="Visits" className="space-y-4">
        <h2 className="text-lg font-semibold text-slate-900">Visits</h2>
        <VisitList
          visitsQuery={visitsQuery}
          page={page}
          onPageChange={(nextPage) => setPagination({ scopeKey, page: nextPage })}
          showHospitalName={false}
        />
      </section>
    </div>
  );
}
