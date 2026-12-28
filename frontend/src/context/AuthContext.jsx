import { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { hasSession, logout as apiLogout, setTokens, subscribeToLogout } from '../api.js';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const queryClient = useQueryClient();
  const [isAuthenticated, setIsAuthenticated] = useState(() => hasSession());

  useEffect(() => {
    setIsAuthenticated(hasSession());
    return subscribeToLogout(() => {
      setIsAuthenticated(false);
      queryClient.clear();
    });
  }, [queryClient]);

  const login = useCallback((accessToken, refreshToken) => {
    setTokens(accessToken, refreshToken);
    setIsAuthenticated(true);
  }, []);

  const logout = useCallback(async () => {
    await apiLogout();
    queryClient.clear();
    setIsAuthenticated(false);
  }, [queryClient]);

  return (
    <AuthContext.Provider value={{ isAuthenticated, login, logout }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
