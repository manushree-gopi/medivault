import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { fetchProfileVisits } from '../api.js';
import { VISITS_PAGE_SIZE } from '../visitUtils.js';
import { VisitList } from './VisitList.jsx';

/**
 * Displays a paginated timeline of hospital-verified visits for the active patient profile.
 */
export function ProfileVisitsTimeline({ profileId }) {
  const [pagination, setPagination] = useState({ profileId, page: 0 });
  const page = pagination.profileId === profileId ? pagination.page : 0;

  const visitsQuery = useQuery({
    queryKey: ['profileVisits', profileId, page],
    queryFn: () => fetchProfileVisits(profileId, page, VISITS_PAGE_SIZE),
    enabled: Boolean(profileId),
  });

  if (!profileId) {
    return null;
  }

  return (
    <section aria-label="Visits" className="space-y-4">
      <h2 className="text-lg font-semibold text-slate-900">Visits</h2>
      {visitsQuery.isError && visitsQuery.error?.status === 404 ? (
        <div className="rounded-xl border border-slate-200 bg-white p-6 text-sm text-slate-700 shadow-sm">
          You do not have permission to view visits.
        </div>
      ) : (
        <VisitList
          visitsQuery={visitsQuery}
          page={page}
          onPageChange={(nextPage) => setPagination({ profileId, page: nextPage })}
          showHospitalName
        />
      )}
    </section>
  );
}
