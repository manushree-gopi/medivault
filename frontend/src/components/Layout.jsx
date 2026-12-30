import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { fetchMyHospitals } from '../api.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useProfiles } from '../context/ProfileContext.jsx';
import { formatSwitcherLabel } from '../profileUtils.js';

export function Layout({ children }) {
  const { isAuthenticated, logout } = useAuth();
  const { profiles, selectedProfileId, setSelectedProfileId } = useProfiles();
  const navigate = useNavigate();
  const location = useLocation();

  const myHospitalsQuery = useQuery({
    queryKey: ['myHospitals'],
    queryFn: fetchMyHospitals,
    enabled: isAuthenticated,
  });

  const showHospitalLink =
    isAuthenticated &&
    !myHospitalsQuery.isLoading &&
    !myHospitalsQuery.isError &&
    Array.isArray(myHospitalsQuery.data) &&
    myHospitalsQuery.data.length > 0;

  const isPatientRoute =
    location.pathname.startsWith('/profiles') || location.pathname.startsWith('/claim');

  async function handleLogout() {
    await logout();
    navigate('/login', { replace: true });
  }

  return (
    <div className="flex min-h-screen flex-col bg-slate-50 text-slate-900">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex w-full max-w-4xl flex-wrap items-center justify-between gap-3 px-4 py-3 sm:flex-nowrap">
          <div className="order-1 flex items-center gap-4">
            <Link
              to={isAuthenticated ? '/profiles' : '/login'}
              className="text-lg font-semibold tracking-tight text-teal-700"
            >
              MediVault
            </Link>

            {isAuthenticated && (
              <nav aria-label="Main navigation" className="flex items-center gap-1">
                <Link
                  to="/profiles"
                  className={`rounded-lg px-2.5 py-1.5 text-sm font-medium transition ${
                    isPatientRoute
                      ? 'bg-teal-50 text-teal-800'
                      : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                  }`}
                >
                  Patient
                </Link>
                {showHospitalLink && (
                  <NavLink
                    to="/hospitals"
                    className={({ isActive }) =>
                      `rounded-lg px-2.5 py-1.5 text-sm font-medium transition ${
                        isActive
                          ? 'bg-teal-50 text-teal-800'
                          : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                      }`
                    }
                  >
                    Hospital
                  </NavLink>
                )}
              </nav>
            )}
          </div>

          {isAuthenticated && (
            <>
              <button
                type="button"
                onClick={handleLogout}
                className="order-2 shrink-0 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-100 sm:order-3"
              >
                Logout
              </button>

              <div className="order-3 flex w-full min-w-0 items-center gap-2 sm:order-2 sm:ml-auto sm:w-auto sm:max-w-sm">
                <label htmlFor="profile-switcher" className="shrink-0 text-xs font-medium text-slate-600">
                  Profile
                </label>
                <select
                  id="profile-switcher"
                  aria-label="Active profile"
                  value={selectedProfileId ?? ''}
                  onChange={(event) => setSelectedProfileId(event.target.value || null)}
                  disabled={profiles.length === 0}
                  className="min-w-0 w-full flex-1 rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-900 focus:border-teal-600 focus:outline-none disabled:bg-slate-100 disabled:text-slate-500 sm:w-auto sm:flex-initial"
                >
                  {profiles.length === 0 ? (
                    <option value="">No profiles</option>
                  ) : (
                    profiles.map((profile) => (
                      <option key={profile.id} value={profile.id}>
                        {formatSwitcherLabel(profile)}
                      </option>
                    ))
                  )}
                </select>
              </div>
            </>
          )}
        </div>
      </header>

      <main className="mx-auto w-full max-w-4xl flex-1 px-4 py-6">{children}</main>

      <footer className="border-t border-slate-200 bg-white py-4 text-center text-xs text-slate-500">
        Demo environment · Fictional data only · Not medical advice
      </footer>
    </div>
  );
}
