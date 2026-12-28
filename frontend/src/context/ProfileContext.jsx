import { createContext, useContext, useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { fetchProfiles } from '../api.js';
import { useAuth } from './AuthContext.jsx';

const ProfileContext = createContext(null);

export function ProfileProvider({ children }) {
  const { isAuthenticated } = useAuth();
  const [selectedProfileId, setSelectedProfileId] = useState(null);

  const profilesQuery = useQuery({
    queryKey: ['profiles'],
    queryFn: fetchProfiles,
    enabled: isAuthenticated,
  });

  const profiles = profilesQuery.data ?? [];

  useEffect(() => {
    if (!isAuthenticated || profiles.length === 0) {
      setSelectedProfileId(null);
      return;
    }
    const exists = profiles.some((profile) => profile.id === selectedProfileId);
    if (!exists) {
      setSelectedProfileId(profiles[0].id);
    }
  }, [isAuthenticated, profiles, selectedProfileId]);

  const selectedProfile = useMemo(
    () => profiles.find((profile) => profile.id === selectedProfileId) ?? null,
    [profiles, selectedProfileId],
  );

  const value = useMemo(
    () => ({
      profiles,
      isLoading: profilesQuery.isLoading,
      isError: profilesQuery.isError,
      error: profilesQuery.error,
      selectedProfileId,
      setSelectedProfileId,
      selectedProfile,
    }),
    [
      profiles,
      profilesQuery.isLoading,
      profilesQuery.isError,
      profilesQuery.error,
      selectedProfileId,
      selectedProfile,
    ],
  );

  return <ProfileContext.Provider value={value}>{children}</ProfileContext.Provider>;
}

export function useProfiles() {
  const ctx = useContext(ProfileContext);
  if (!ctx) {
    throw new Error('useProfiles must be used inside ProfileProvider');
  }
  return ctx;
}
