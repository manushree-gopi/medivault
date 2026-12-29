import { memo, useCallback, useState } from 'react';
import { createHospitalPatientVisit } from '../api.js';
import { getTodayIsoDate } from '../validation.js';
import {
  buildCreateVisitPayload,
  createEmptyPrescriptionRow,
  createInitialVisitForm,
  DOSE_OPTIONS,
  FOOD_RELATION_OPTIONS,
  MAX_PRESCRIPTION_ITEMS,
  validateVisitForm,
  VITAL_FIELDS,
} from '../visitUtils.js';

const PrescriptionRow = memo(function PrescriptionRow({
  index,
  row,
  rowErrors,
  onFieldChange,
  onRemove,
}) {
  const errors = rowErrors || {};

  return (
    <div
      data-testid={`prescription-row-${index}`}
      className="space-y-3 rounded-lg border border-slate-200 bg-slate-50/70 p-4"
    >
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-semibold uppercase tracking-wide text-slate-600">
          Medicine {index + 1}
        </span>
        <button
          type="button"
          onClick={() => onRemove(index)}
          className="rounded-lg border border-red-300 bg-white px-2.5 py-1 text-xs font-medium text-red-700 hover:bg-red-50"
        >
          Remove
        </button>
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <div>
          <label
            htmlFor={`rx-medicine-${index}`}
            className="block text-xs font-medium text-slate-700"
          >
            Medicine name
          </label>
          <input
            id={`rx-medicine-${index}`}
            type="text"
            maxLength={120}
            value={row.medicineName}
            onChange={(event) => onFieldChange(index, 'medicineName', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {errors.medicineName && (
            <p className="mt-1 text-xs text-red-700">{errors.medicineName}</p>
          )}
        </div>

        <div>
          <label
            htmlFor={`rx-strength-${index}`}
            className="block text-xs font-medium text-slate-700"
          >
            Strength
          </label>
          <input
            id={`rx-strength-${index}`}
            type="text"
            maxLength={40}
            placeholder="e.g. 500 mg"
            value={row.strength}
            onChange={(event) => onFieldChange(index, 'strength', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
          />
          {errors.strength && (
            <p className="mt-1 text-xs text-red-700">{errors.strength}</p>
          )}
        </div>
      </div>

      <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
        {[
          ['morning', 'Morning'],
          ['afternoon', 'Afternoon'],
          ['night', 'Night'],
        ].map(([slot, label]) => (
          <div key={slot}>
            <label
              htmlFor={`rx-${slot}-${index}`}
              className="block text-xs font-medium text-slate-700"
            >
              {label}
            </label>
            <select
              id={`rx-${slot}-${index}`}
              value={row[slot]}
              onChange={(event) => onFieldChange(index, slot, event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
            >
              {DOSE_OPTIONS.map((opt) => (
                <option key={opt} value={opt}>
                  {opt}
                </option>
              ))}
            </select>
          </div>
        ))}

        <div>
          <label
            htmlFor={`rx-food-${index}`}
            className="block text-xs font-medium text-slate-700"
          >
            Food relation
          </label>
          <select
            id={`rx-food-${index}`}
            value={row.foodRelation}
            onChange={(event) => onFieldChange(index, 'foodRelation', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
          >
            {FOOD_RELATION_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
        </div>

        <div>
          <label
            htmlFor={`rx-duration-${index}`}
            className="block text-xs font-medium text-slate-700"
          >
            Duration (days)
          </label>
          <input
            id={`rx-duration-${index}`}
            type="number"
            inputMode="numeric"
            min={1}
            max={365}
            placeholder="1-365"
            value={row.durationDays}
            onChange={(event) => onFieldChange(index, 'durationDays', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {errors.durationDays && (
            <p className="mt-1 text-xs text-red-700">{errors.durationDays}</p>
          )}
        </div>
      </div>

      <div>
        <label
          htmlFor={`rx-notes-${index}`}
          className="block text-xs font-medium text-slate-700"
        >
          Notes
        </label>
        <input
          id={`rx-notes-${index}`}
          type="text"
          maxLength={200}
          value={row.notes}
          onChange={(event) => onFieldChange(index, 'notes', event.target.value)}
          className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
        />
        {errors.notes && (
          <p className="mt-1 text-xs text-red-700">{errors.notes}</p>
        )}
      </div>
    </div>
  );
});

/**
 * Doctor-only form for recording an immutable clinical visit, optional vitals, and up to 20 prescriptions.
 */
export function AddVisitForm({ hospitalId, profileId, onVisitSaved, onNotFound }) {
  const todayIso = getTodayIsoDate();

  const [values, setValues] = useState(() => createInitialVisitForm(todayIso));
  const [fieldErrors, setFieldErrors] = useState({});
  const [serverError, setServerError] = useState('');
  const [saveSuccess, setSaveSuccess] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);

  const clearTopStatus = useCallback(() => {
    setSaveSuccess((prev) => (prev ? '' : prev));
    setServerError((prev) => (prev ? '' : prev));
  }, []);

  function updateField(field, nextValue) {
    clearTopStatus();
    setValues((prev) => ({ ...prev, [field]: nextValue }));
    setFieldErrors((prev) => {
      if (!prev[field]) {
        return prev;
      }
      const next = { ...prev };
      delete next[field];
      return next;
    });
  }

  function updateVital(vitalKey, nextValue) {
    clearTopStatus();
    setValues((prev) => ({
      ...prev,
      vitals: { ...prev.vitals, [vitalKey]: nextValue },
    }));
    setFieldErrors((prev) => {
      if (!prev.vitals?.[vitalKey]) {
        return prev;
      }
      const nextVitals = { ...prev.vitals };
      delete nextVitals[vitalKey];
      const next = { ...prev };
      if (Object.keys(nextVitals).length === 0) {
        delete next.vitals;
      } else {
        next.vitals = nextVitals;
      }
      return next;
    });
  }

  function handleAddMedicine() {
    clearTopStatus();
    setValues((prev) => {
      if (prev.prescriptions.length >= MAX_PRESCRIPTION_ITEMS) {
        return prev;
      }
      return {
        ...prev,
        prescriptions: [...prev.prescriptions, createEmptyPrescriptionRow()],
      };
    });
  }

  const handleRemoveMedicine = useCallback(
    (indexToRemove) => {
      clearTopStatus();
      setValues((prev) => ({
        ...prev,
        prescriptions: prev.prescriptions.filter((_, index) => index !== indexToRemove),
      }));
      setFieldErrors((prev) => {
        if (!prev.prescriptionItems && !prev.prescriptions) {
          return prev;
        }
        const next = { ...prev };
        delete next.prescriptionItems;
        delete next.prescriptions;
        return next;
      });
    },
    [clearTopStatus],
  );

  const updatePrescriptionField = useCallback(
    (index, field, nextValue) => {
      clearTopStatus();
      setValues((prev) => ({
        ...prev,
        prescriptions: prev.prescriptions.map((row, idx) =>
          idx === index ? { ...row, [field]: nextValue } : row,
        ),
      }));
      setFieldErrors((prev) => {
        if (!prev.prescriptionItems?.[index]?.[field]) {
          return prev;
        }
        const nextRowErrors = { ...prev.prescriptionItems[index] };
        delete nextRowErrors[field];
        const nextPrescriptionItems = { ...prev.prescriptionItems };
        if (Object.keys(nextRowErrors).length === 0) {
          delete nextPrescriptionItems[index];
        } else {
          nextPrescriptionItems[index] = nextRowErrors;
        }
        const next = { ...prev };
        if (Object.keys(nextPrescriptionItems).length === 0) {
          delete next.prescriptionItems;
        } else {
          next.prescriptionItems = nextPrescriptionItems;
        }
        return next;
      });
    },
    [clearTopStatus],
  );

  async function handleSubmit(event) {
    event.preventDefault();
    setServerError('');
    setSaveSuccess('');

    const currentTodayIso = getTodayIsoDate();
    const errors = validateVisitForm(values, currentTodayIso);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }

    setIsSubmitting(true);
    try {
      await createHospitalPatientVisit(hospitalId, profileId, buildCreateVisitPayload(values));
      setValues(createInitialVisitForm(currentTodayIso));
      setFieldErrors({});
      setSaveSuccess('Visit saved');
      if (onVisitSaved) {
        await onVisitSaved();
      }
    } catch (err) {
      if (err?.status === 404) {
        if (onNotFound) {
          onNotFound();
        }
      } else if (err?.status === 400) {
        setServerError('Please check the visit details and try again.');
      } else {
        setServerError('Unable to save visit right now. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  }

  const atPrescriptionLimit = values.prescriptions.length >= MAX_PRESCRIPTION_ITEMS;

  return (
    <form
      onSubmit={handleSubmit}
      className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm space-y-5"
      noValidate
    >
      <div>
        <h2 className="text-lg font-semibold text-slate-900">Add visit</h2>
        <p className="text-sm text-slate-600">Record consultation notes, vitals, and prescriptions.</p>
      </div>

      {saveSuccess && (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
        >
          {saveSuccess}
        </div>
      )}

      {serverError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          {serverError}
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div>
          <label htmlFor="visit-date" className="block text-sm font-medium text-slate-700">
            Visit date
          </label>
          <input
            id="visit-date"
            name="visitDate"
            type="date"
            max={todayIso}
            value={values.visitDate}
            onChange={(event) => updateField('visitDate', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.visitDate && (
            <p className="mt-1 text-xs text-red-700">{fieldErrors.visitDate}</p>
          )}
        </div>
      </div>

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div>
          <label htmlFor="visit-chief-complaint" className="block text-sm font-medium text-slate-700">
            Chief complaint
          </label>
          <textarea
            id="visit-chief-complaint"
            name="chiefComplaint"
            rows={2}
            maxLength={500}
            value={values.chiefComplaint}
            onChange={(event) => updateField('chiefComplaint', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.chiefComplaint && (
            <p className="mt-1 text-xs text-red-700">{fieldErrors.chiefComplaint}</p>
          )}
        </div>

        <div>
          <label htmlFor="visit-diagnosis" className="block text-sm font-medium text-slate-700">
            Diagnosis
          </label>
          <textarea
            id="visit-diagnosis"
            name="diagnosis"
            rows={2}
            maxLength={500}
            value={values.diagnosis}
            onChange={(event) => updateField('diagnosis', event.target.value)}
            className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
            required
          />
          {fieldErrors.diagnosis && (
            <p className="mt-1 text-xs text-red-700">{fieldErrors.diagnosis}</p>
          )}
        </div>
      </div>

      <div>
        <label htmlFor="visit-advice" className="block text-sm font-medium text-slate-700">
          Advice (optional)
        </label>
        <textarea
          id="visit-advice"
          name="advice"
          rows={2}
          maxLength={1000}
          value={values.advice}
          onChange={(event) => updateField('advice', event.target.value)}
          className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
        />
        {fieldErrors.advice && <p className="mt-1 text-xs text-red-700">{fieldErrors.advice}</p>}
      </div>

      <fieldset className="space-y-3 rounded-lg border border-slate-200 p-4">
        <legend className="px-1 text-sm font-medium text-slate-800">Vitals (optional)</legend>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
          {VITAL_FIELDS.map((field) => {
            const inputId = `vital-${field.key}`;
            const errorMsg = fieldErrors.vitals?.[field.key];
            return (
              <div key={field.key}>
                <label htmlFor={inputId} className="block text-xs font-medium text-slate-700">
                  {field.label}
                </label>
                <input
                  id={inputId}
                  name={field.key}
                  type="number"
                  inputMode={field.integer ? 'numeric' : 'decimal'}
                  min={field.min}
                  max={field.max}
                  step={field.step}
                  placeholder={field.placeholder}
                  value={values.vitals[field.key]}
                  onChange={(event) => updateVital(field.key, event.target.value)}
                  className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-1.5 text-sm focus:border-teal-600 focus:outline-none"
                />
                {errorMsg && <p className="mt-1 text-xs text-red-700">{errorMsg}</p>}
              </div>
            );
          })}
        </div>
      </fieldset>

      <div className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="text-sm font-semibold text-slate-900">Prescriptions</h3>
            <p className="text-xs text-slate-500">
              {values.prescriptions.length} / {MAX_PRESCRIPTION_ITEMS} medicines
              {atPrescriptionLimit ? ' (maximum reached)' : ''}
            </p>
          </div>
          <button
            type="button"
            onClick={handleAddMedicine}
            disabled={atPrescriptionLimit}
            className="rounded-lg border border-teal-700 bg-white px-3 py-1.5 text-sm font-medium text-teal-800 hover:bg-teal-50 disabled:cursor-not-allowed disabled:opacity-50"
          >
            Add medicine
          </button>
        </div>

        {fieldErrors.prescriptions && (
          <p className="text-xs text-red-700">{fieldErrors.prescriptions}</p>
        )}

        {values.prescriptions.map((row, index) => (
          <PrescriptionRow
            key={index}
            index={index}
            row={row}
            rowErrors={fieldErrors.prescriptionItems?.[index]}
            onFieldChange={updatePrescriptionField}
            onRemove={handleRemoveMedicine}
          />
        ))}
      </div>

      <div className="flex flex-col items-end gap-1.5 border-t border-slate-100 pt-4">
        <button
          type="submit"
          disabled={isSubmitting}
          className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
        >
          {isSubmitting ? 'Saving...' : 'Save visit'}
        </button>
        <p className="text-xs text-slate-500">Visits cannot be edited or deleted.</p>
      </div>
    </form>
  );
}
