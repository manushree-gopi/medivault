import { Navigate, Route, Routes } from 'react-router-dom';
import { Layout } from './components/Layout.jsx';
import { ProtectedRoute } from './components/ProtectedRoute.jsx';
import { LoginPage } from './pages/LoginPage.jsx';
import { ProfilesPage } from './pages/ProfilesPage.jsx';
import { NewProfilePage } from './pages/NewProfilePage.jsx';
import { ClaimPage } from './pages/ClaimPage.jsx';

export default function App() {
  return (
    <Layout>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route
          path="/profiles"
          element={
            <ProtectedRoute>
              <ProfilesPage />
            </ProtectedRoute>
          }
        />
        <Route
          path="/profiles/new"
          element={
            <ProtectedRoute>
              <NewProfilePage />
            </ProtectedRoute>
          }
        />
        <Route
          path="/claim"
          element={
            <ProtectedRoute>
              <ClaimPage />
            </ProtectedRoute>
          }
        />
        <Route path="/" element={<Navigate to="/profiles" replace />} />
        <Route path="*" element={<Navigate to="/profiles" replace />} />
      </Routes>
    </Layout>
  );
}
