import {
  formatDoseSchedule,
  formatFoodRelation,
  formatVisitDate,
  formatVitalsChips,
} from '../visitUtils.js';

/**
 * Displays a single immutable clinical visit card with vitals chips and a prescription table.
 */
export function VisitCard({ visit, showHospitalName = true }) {
  const formattedDate = formatVisitDate(visit.visitDate);
  const vitalsChips = formatVitalsChips(visit.vitals);
  const prescriptions = Array.isArray(visit.prescriptions) ? visit.prescriptions : [];
  const isHospitalVerified = !visit.source || visit.source === 'HOSPITAL_VERIFIED';
  const doctorSpecialization =
    typeof visit.doctorSpecialization === 'string' ? visit.doctorSpecialization.trim() : '';

  return (
    <article
      aria-label={`Visit on ${formattedDate}`}
      className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm space-y-4"
    >
      <div className="flex flex-wrap items-start justify-between gap-2 border-b border-slate-100 pb-3">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-sm font-semibold text-slate-900">{formattedDate}</span>
            {isHospitalVerified && (
              <span className="rounded-full bg-emerald-100 px-2.5 py-0.5 text-xs font-medium text-emerald-800">
                Hospital verified
              </span>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-x-3 gap-y-0.5 text-sm text-slate-600">
            {showHospitalName && visit.hospitalName && (
              <span className="font-medium text-slate-800">{visit.hospitalName}</span>
            )}
            {visit.doctorName && (
              <span>
                Doctor: <span className="font-medium text-slate-800">{visit.doctorName}</span>
                {doctorSpecialization && (
                  <span className="text-slate-600"> ({doctorSpecialization})</span>
                )}
              </span>
            )}
          </div>
        </div>
      </div>

      <dl className="grid grid-cols-1 gap-3 text-sm sm:grid-cols-2">
        <div>
          <dt className="text-xs font-semibold uppercase tracking-wide text-slate-500">
            Chief complaint
          </dt>
          <dd className="mt-0.5 text-slate-900">{visit.chiefComplaint}</dd>
        </div>
        <div>
          <dt className="text-xs font-semibold uppercase tracking-wide text-slate-500">
            Diagnosis
          </dt>
          <dd className="mt-0.5 text-slate-900">{visit.diagnosis}</dd>
        </div>
        {visit.advice && (
          <div className="sm:col-span-2">
            <dt className="text-xs font-semibold uppercase tracking-wide text-slate-500">
              Advice
            </dt>
            <dd className="mt-0.5 text-slate-800">{visit.advice}</dd>
          </div>
        )}
      </dl>

      {vitalsChips.length > 0 && (
        <div aria-label="Vitals" className="flex flex-wrap gap-1.5">
          {vitalsChips.map((chip) => (
            <span
              key={chip}
              className="rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-medium text-slate-700"
            >
              {chip}
            </span>
          ))}
        </div>
      )}

      {prescriptions.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-slate-200">
          <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
            <thead className="bg-slate-50 text-xs font-semibold uppercase tracking-wide text-slate-600">
              <tr>
                <th scope="col" className="px-3 py-2">Medicine</th>
                <th scope="col" className="px-3 py-2">Strength</th>
                <th scope="col" className="px-3 py-2">Dose</th>
                <th scope="col" className="px-3 py-2">Food</th>
                <th scope="col" className="px-3 py-2">Days</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {prescriptions.map((item, index) => (
                <tr key={item.id || `${item.medicineName}-${index}`}>
                  <td className="px-3 py-2 font-medium text-slate-900">
                    <div>{item.medicineName}</div>
                    {item.notes && <p className="text-xs font-normal text-slate-500">{item.notes}</p>}
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 text-slate-700">
                    {item.strength || '—'}
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 font-mono text-xs text-slate-800">
                    {formatDoseSchedule(item)}
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 text-slate-700">
                    {formatFoodRelation(item.foodRelation)}
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 text-slate-700">
                    {item.durationDays} {item.durationDays === 1 ? 'day' : 'days'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </article>
  );
}

/**
 * Renders a paginated list of visit cards with loading, empty, and generic error states.
 */
export function VisitList({
  visitsQuery,
  page,
  onPageChange,
  showHospitalName = true,
}) {
  if (visitsQuery.isLoading) {
    return <p className="text-sm text-slate-600">Loading visits...</p>;
  }

  if (visitsQuery.isError) {
    return (
      <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
        Unable to load visits right now.
      </div>
    );
  }

  const data = visitsQuery.data ?? {};
  const visits = Array.isArray(data.content) ? data.content : [];
  const currentPage = typeof data.page === 'number' ? data.page : page;
  const totalPages = typeof data.totalPages === 'number' ? data.totalPages : 0;
  const hasPrevious = currentPage > 0;
  const hasNext = currentPage + 1 < totalPages;

  if (visits.length === 0) {
    return (
      <div className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center">
        <p className="text-sm text-slate-600">No visits yet</p>
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div className="space-y-4">
        {visits.map((visit) => (
          <VisitCard key={visit.id} visit={visit} showHospitalName={showHospitalName} />
        ))}
      </div>

      <div className="flex items-center justify-between gap-3">
        <button
          type="button"
          onClick={() => onPageChange(Math.max(0, currentPage - 1))}
          disabled={!hasPrevious || visitsQuery.isFetching}
          className="rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-100 disabled:cursor-not-allowed disabled:opacity-50"
        >
          Previous
        </button>

        <span className="text-xs font-medium text-slate-600">
          Page {currentPage + 1} of {Math.max(totalPages, 1)}
        </span>

        <button
          type="button"
          onClick={() => onPageChange(currentPage + 1)}
          disabled={!hasNext || visitsQuery.isFetching}
          className="rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-100 disabled:cursor-not-allowed disabled:opacity-50"
        >
          Next
        </button>
      </div>
    </div>
  );
}
