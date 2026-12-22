import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext.jsx';
import { useProfiles } from '../context/ProfileContext.jsx';

export function Layout({ children }) {
  const { isAuthenticated, logout } = useAuth();
  const { profiles, selectedProfileId, setSelectedProfileId } = useProfiles();
  const navigate = useNavigate();

  async function handleLogout() {
    await logout();
    navigate('/login', { replace: true });
  }

  return (
    <div className="flex min-h-screen flex-col bg-slate-50 text-slate-900">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex w-full max-w-4xl flex-col gap-3 px-4 py-3 sm:flex-row sm:items-center sm:justify-between">
          <Link
            to={isAuthenticated ? '/profiles' : '/login'}
            className="text-lg font-semibold tracking-tight text-teal-700"
          >
            MediVault
          </Link>

          {isAuthenticated && (
            <div className="flex flex-wrap items-center gap-3">
              <div className="flex items-center gap-2">
                <label htmlFor="profile-switcher" className="text-xs font-medium text-slate-600">
                  Profile
                </label>
                <select
                  id="profile-switcher"
                  aria-label="Active profile"
                  value={selectedProfileId ?? ''}
                  onChange={(event) => setSelectedProfileId(event.target.value || null)}
                  disabled={profiles.length === 0}
                  className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-900 focus:border-teal-600 focus:outline-none disabled:bg-slate-100 disabled:text-slate-500"
                >
                  {profiles.length === 0 ? (
                    <option value="">No profiles</option>
                  ) : (
                    profiles.map((profile) => (
                      <option key={profile.id} value={profile.id}>
                        {profile.fullName} ({profile.mvId})
                      </option>
                    ))
                  )}
                </select>
              </div>

              <button
                type="button"
                onClick={handleLogout}
                className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-100"
              >
                Logout
              </button>
            </div>
          )}
        </div>
      </header>

      <main className="mx-auto w-full max-w-4xl flex-1 px-4 py-6">{children}</main>

      <footer className="border-t border-slate-200 bg-white py-4 text-center text-xs text-slate-500">
        Prototype with dummy data. Not medical advice.
      </footer>
    </div>
  );
}
