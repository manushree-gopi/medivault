import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { addHospitalStaff, fetchHospitalStaff, removeHospitalStaff } from '../api.js';
import { validateMobile } from '../validation.js';

const STAFF_ROLES = [
  { value: 'FRONT_DESK', label: 'Front Desk' },
  { value: 'DOCTOR', label: 'Doctor' },
  { value: 'NURSE', label: 'Nurse' },
  { value: 'LAB_TECH', label: 'Lab Tech' },
  { value: 'HOSPITAL_ADMIN', label: 'Hospital Admin' },
];

const DOCTOR_SPECIALIZATIONS = [
  'General Medicine',
  'Pediatrics',
  'Cardiology',
  'Dermatology',
  'Orthopedics',
  'Gynecology & Obstetrics',
  'ENT',
  'Ophthalmology',
  'Neurology',
  'Psychiatry',
  'General Surgery',
  'Dentistry',
];

const EMPTY_STAFF_FORM = {
  mobile: '',
  fullName: '',
  role: '',
  specialization: '',
};

function validateStaffForm(values) {
  const errors = {};
  const mobileError = validateMobile(values.mobile, {
    required: true,
    label: 'Mobile number',
  });
  if (mobileError) {
    errors.mobile = mobileError;
  }

  const fullName = values.fullName.trim();
  if (!fullName) {
    errors.fullName = 'Name is required.';
  } else if (fullName.length > 255) {
    errors.fullName = 'Name must be at most 255 characters.';
  }

  if (!STAFF_ROLES.some((item) => item.value === values.role)) {
    errors.role = 'Please select a role.';
  }

  if (values.role === 'DOCTOR' && values.specialization.trim().length > 100) {
    errors.specialization = 'Specialization must be at most 100 characters.';
  }

  return errors;
}

export function HospitalStaffTab({ hospitalId, hospitalStatus }) {
  const queryClient = useQueryClient();
  const isActiveHospital = hospitalStatus === 'ACTIVE';

  const [values, setValues] = useState(EMPTY_STAFF_FORM);
  const [fieldErrors, setFieldErrors] = useState({});
  const [formError, setFormError] = useState('');
  const [staffStatus, setStaffStatus] = useState('');
  const [removeError, setRemoveError] = useState('');
  const [confirmStaffId, setConfirmStaffId] = useState(null);
  const [removingStaffId, setRemovingStaffId] = useState(null);
  const [isSubmitting, setIsSubmitting] = useState(false);

  const staffQuery = useQuery({
    queryKey: ['hospitalStaff', hospitalId],
    queryFn: () => fetchHospitalStaff(hospitalId),
    enabled: isActiveHospital,
  });

  if (!isActiveHospital) {
    return (
      <div className="rounded-xl border border-slate-200 bg-white p-6 text-sm text-slate-600 shadow-sm">
        Staff management is available once the hospital is active.
      </div>
    );
  }

  const staffList = staffQuery.data ?? [];

  function updateField(field, nextValue) {
    setValues((prev) => {
      const next = { ...prev, [field]: nextValue };
      if (field === 'role' && nextValue !== 'DOCTOR') {
        next.specialization = '';
      }
      return next;
    });
    setFieldErrors((prev) => {
      if (!prev[field] && !(field === 'role' && prev.specialization)) {
        return prev;
      }
      const next = { ...prev };
      delete next[field];
      if (field === 'role') {
        delete next.specialization;
      }
      return next;
    });
  }

  async function handleAddStaff(event) {
    event.preventDefault();
    setFormError('');
    setStaffStatus('');

    const errors = validateStaffForm(values);
    if (Object.keys(errors).length > 0) {
      setFieldErrors(errors);
      return;
    }

    setIsSubmitting(true);
    try {
      const specialization =
        values.role === 'DOCTOR' ? values.specialization.trim() || null : null;
      await addHospitalStaff(hospitalId, {
        mobile: values.mobile.trim(),
        fullName: values.fullName.trim(),
        role: values.role,
        specialization,
      });
      setValues(EMPTY_STAFF_FORM);
      setFieldErrors({});
      setStaffStatus('Staff member added.');
      await queryClient.invalidateQueries({ queryKey: ['hospitalStaff', hospitalId] });
    } catch (err) {
      if (err?.status === 409) {
        setFormError('This staff member is already active in this hospital.');
      } else if (err?.status === 400) {
        setFormError(err.message || 'Please check the staff details and try again.');
      } else {
        setFormError('Unable to add staff member right now. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  }

  async function handleConfirmRemove(staffId) {
    setRemoveError('');
    setStaffStatus('');
    setRemovingStaffId(staffId);

    try {
      await removeHospitalStaff(hospitalId, staffId);
      setConfirmStaffId(null);
      setStaffStatus('Staff member removed.');
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['hospitalStaff', hospitalId] }),
        queryClient.invalidateQueries({ queryKey: ['myHospitals'] }),
      ]);
    } catch (err) {
      setConfirmStaffId(null);
      if (err?.status === 409) {
        if (/admin/i.test(err.message || '')) {
          setRemoveError(
            'Cannot remove the last hospital admin. Add another admin before removing this one.',
          );
        } else {
          setRemoveError('Unable to remove this staff member right now.');
        }
      } else if (err?.status === 404) {
        setRemoveError('Staff member not found.');
        await queryClient.invalidateQueries({ queryKey: ['hospitalStaff', hospitalId] });
      } else {
        setRemoveError('Unable to remove staff member right now. Please try again.');
      }
    } finally {
      setRemovingStaffId(null);
    }
  }

  return (
    <div className="space-y-6">
      {staffStatus && (
        <div
          role="status"
          className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm font-medium text-emerald-900"
        >
          {staffStatus}
        </div>
      )}

      {removeError && (
        <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
          {removeError}
        </div>
      )}

      <section aria-label="Staff list" className="space-y-3">
        {staffQuery.isLoading && <p className="text-sm text-slate-600">Loading staff...</p>}

        {staffQuery.isError && (
          <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
            Unable to load staff right now.
          </div>
        )}

        {!staffQuery.isLoading && !staffQuery.isError && staffList.length === 0 && (
          <div className="rounded-xl border border-dashed border-slate-300 bg-white p-6 text-center text-sm text-slate-600">
            No active staff members found.
          </div>
        )}

        {!staffQuery.isLoading && !staffQuery.isError && staffList.length > 0 && (
          <ul className="divide-y divide-slate-200 rounded-xl border border-slate-200 bg-white shadow-sm">
            {staffList.map((member) => {
              const isConfirming = confirmStaffId === member.id;
              const isRemoving = removingStaffId === member.id;

              return (
                <li
                  key={member.id}
                  className="flex flex-col gap-3 px-5 py-4 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div>
                    <p className="font-medium text-slate-900">{member.fullName}</p>
                    <p className="text-xs text-slate-600">
                      {member.role}
                      {member.specialization ? ` · ${member.specialization}` : ''} ·{' '}
                      <span className="font-mono">{member.mobileMasked}</span>
                    </p>
                  </div>

                  {isConfirming ? (
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-xs font-medium text-slate-700">
                        Remove this staff member?
                      </span>
                      <button
                        type="button"
                        disabled={isRemoving}
                        onClick={() => handleConfirmRemove(member.id)}
                        className="rounded-lg bg-red-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-red-700 disabled:opacity-50"
                      >
                        {isRemoving ? 'Removing...' : 'Confirm remove'}
                      </button>
                      <button
                        type="button"
                        disabled={isRemoving}
                        onClick={() => setConfirmStaffId(null)}
                        className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                      >
                        Cancel
                      </button>
                    </div>
                  ) : (
                    <button
                      type="button"
                      onClick={() => {
                        setRemoveError('');
                        setStaffStatus('');
                        setConfirmStaffId(member.id);
                      }}
                      className="self-start rounded-lg border border-red-300 bg-white px-3 py-1.5 text-xs font-medium text-red-700 hover:bg-red-50 sm:self-auto"
                    >
                      Remove
                    </button>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </section>

      <form
        onSubmit={handleAddStaff}
        className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm space-y-4"
        noValidate
      >
        <h2 className="text-lg font-semibold text-slate-900">Add staff</h2>

        {formError && (
          <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
            {formError}
          </div>
        )}

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div>
            <label htmlFor="staff-mobile" className="block text-sm font-medium text-slate-700">
              Mobile
            </label>
            <input
              id="staff-mobile"
              name="mobile"
              type="tel"
              inputMode="numeric"
              maxLength={10}
              placeholder="10-digit mobile"
              value={values.mobile}
              onChange={(event) => updateField('mobile', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.mobile && <p className="mt-1 text-xs text-red-700">{fieldErrors.mobile}</p>}
          </div>

          <div>
            <label htmlFor="staff-name" className="block text-sm font-medium text-slate-700">
              Name
            </label>
            <input
              id="staff-name"
              name="fullName"
              type="text"
              maxLength={255}
              value={values.fullName}
              onChange={(event) => updateField('fullName', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
            {fieldErrors.fullName && (
              <p className="mt-1 text-xs text-red-700">{fieldErrors.fullName}</p>
            )}
          </div>

          <div>
            <label htmlFor="staff-role" className="block text-sm font-medium text-slate-700">
              Role
            </label>
            <select
              id="staff-role"
              name="role"
              value={values.role}
              onChange={(event) => updateField('role', event.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            >
              <option value="">Select role</option>
              {STAFF_ROLES.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
            {fieldErrors.role && <p className="mt-1 text-xs text-red-700">{fieldErrors.role}</p>}
          </div>

          {values.role === 'DOCTOR' && (
            <div className="sm:col-span-3">
              <label
                htmlFor="staff-specialization"
                className="block text-sm font-medium text-slate-700"
              >
                Specialization (optional)
              </label>
              <select
                id="staff-specialization"
                name="specialization"
                value={values.specialization}
                onChange={(event) => updateField('specialization', event.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-teal-600 focus:outline-none sm:max-w-xs"
              >
                <option value="">Select specialization (optional)</option>
                {DOCTOR_SPECIALIZATIONS.map((option) => (
                  <option key={option} value={option}>
                    {option}
                  </option>
                ))}
              </select>
              {fieldErrors.specialization && (
                <p className="mt-1 text-xs text-red-700">{fieldErrors.specialization}</p>
              )}
            </div>
          )}
        </div>

        <div className="flex justify-end pt-2">
          <button
            type="submit"
            disabled={isSubmitting}
            className="rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
          >
            {isSubmitting ? 'Adding...' : 'Add staff'}
          </button>
        </div>
      </form>
    </div>
  );
}
