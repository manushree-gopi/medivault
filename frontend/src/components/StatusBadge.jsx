const STATUS_STYLES = {
  ACTIVE: 'bg-emerald-100 text-emerald-800',
  PENDING: 'bg-amber-100 text-amber-800',
  UNCLAIMED: 'bg-amber-100 text-amber-800',
  REJECTED: 'bg-red-100 text-red-800',
};

/**
 * Renders a pill badge for hospital or patient status values.
 */
export function StatusBadge({ status }) {
  const tone = STATUS_STYLES[status] || 'bg-slate-100 text-slate-700';
  return (
    <span className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${tone}`}>
      {status}
    </span>
  );
}
