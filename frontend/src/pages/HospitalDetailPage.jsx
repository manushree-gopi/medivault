import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { fetchMyHospitals } from '../api.js';
import { StatusBadge } from '../components/StatusBadge.jsx';
import { HospitalPatientsTab } from '../components/HospitalPatientsTab.jsx';
import { HospitalAddPatientTab } from '../components/HospitalAddPatientTab.jsx';
import { HospitalStaffTab } from '../components/HospitalStaffTab.jsx';

export function HospitalDetailPage() {
  const { id } = useParams();
  const [activeTab, setActiveTab] = useState('patients');

  const hospitalsQuery = useQuery({
    queryKey: ['myHospitals'],
    queryFn: fetchMyHospitals,
  });

  const hospitals = hospitalsQuery.data ?? [];
  const hospital = hospitals.find((item) => item.id === id) ?? null;

  const canAddPatient =
    hospital?.status === 'ACTIVE' &&
    (hospital?.role === 'FRONT_DESK' || hospital?.role === 'HOSPITAL_ADMIN');
  const canManageStaff = hospital?.role === 'HOSPITAL_ADMIN';

  useEffect(() => {
    setActiveTab('patients');
  }, [id]);

  useEffect(() => {
    if (activeTab === 'add-patient' && !canAddPatient) {
      setActiveTab('patients');
    } else if (activeTab === 'staff' && !canManageStaff) {
      setActiveTab('patients');
    }
  }, [activeTab, canAddPatient, canManageStaff]);

  if (hospitalsQuery.isLoading) {
    return <p className="text-sm text-slate-600">Loading hospital...</p>;
  }

  if (hospitalsQuery.isError) {
    return (
      <div role="alert" className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
        Unable to load hospital details right now. Please try again.
      </div>
    );
  }

  if (!hospital) {
    return (
      <div className="space-y-4 rounded-xl border border-slate-200 bg-white p-6 text-center shadow-sm">
        <h1 className="text-lg font-semibold text-slate-900">Hospital not found</h1>
        <Link to="/hospitals" className="inline-block text-sm font-medium text-teal-700 hover:text-teal-800">
          Back to hospitals
        </Link>
      </div>
    );
  }

  const tabs = [{ id: 'patients', label: 'Patients' }];
  if (canAddPatient) {
    tabs.push({ id: 'add-patient', label: 'Add patient' });
  }
  if (canManageStaff) {
    tabs.push({ id: 'staff', label: 'Staff' });
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div className="space-y-1">
          <Link to="/hospitals" className="text-xs font-medium text-teal-700 hover:text-teal-800">
            ← Back to hospitals
          </Link>
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-2xl font-semibold text-slate-900">{hospital.name}</h1>
            <StatusBadge status={hospital.status} />
          </div>
          <p className="text-sm text-slate-600">
            {hospital.city} · Role: <span className="font-medium text-slate-800">{hospital.role}</span>
          </p>
        </div>
      </div>

      {hospital.status === 'PENDING' && (
        <div
          role="status"
          className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm font-medium text-amber-900"
        >
          Waiting for approval
        </div>
      )}

      <div role="tablist" aria-label="Hospital sections" className="flex flex-wrap gap-2 border-b border-slate-200 pb-2">
        {tabs.map((tab) => {
          const isSelected = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              role="tab"
              aria-selected={isSelected}
              onClick={() => setActiveTab(tab.id)}
              className={`rounded-lg px-3.5 py-2 text-sm font-medium transition ${
                isSelected
                  ? 'bg-teal-700 text-white'
                  : 'bg-white text-slate-700 border border-slate-200 hover:bg-slate-100'
              }`}
            >
              {tab.label}
            </button>
          );
        })}
      </div>

      <div role="tabpanel">
        {activeTab === 'patients' && (
          <HospitalPatientsTab
            hospitalId={hospital.id}
            hospitalStatus={hospital.status}
            hospitalRole={hospital.role}
          />
        )}
        {activeTab === 'add-patient' && canAddPatient && (
          <HospitalAddPatientTab hospitalId={hospital.id} />
        )}
        {activeTab === 'staff' && canManageStaff && (
          <HospitalStaffTab hospitalId={hospital.id} hospitalStatus={hospital.status} />
        )}
      </div>
    </div>
  );
}
