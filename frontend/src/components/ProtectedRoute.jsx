import { Navigate, useLocation } from 'react-router-dom';
import { useAuth } from '../context/AuthContext.jsx';

export function ProtectedRoute({ children }) {
  const { isAuthenticated, isLoading, refreshError, retryRefresh } = useAuth();
  const location = useLocation();

  if (isLoading) {
    return <p className="text-sm text-slate-600">Loading...</p>;
  }

  if (refreshError) {
    return (
      <div
        role="alert"
        className="mx-auto max-w-md rounded-xl border border-slate-200 bg-white p-6 text-center shadow-sm"
      >
        <p className="text-sm text-slate-700">Server is waking up. Please try again.</p>
        <button
          type="button"
          onClick={retryRefresh}
          className="mt-4 rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800"
        >
          Retry
        </button>
      </div>
    );
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }

  return children;
}
