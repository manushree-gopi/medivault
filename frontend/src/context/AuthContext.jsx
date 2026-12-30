import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import {
  clearTokens,
  getAccessToken,
  getRefreshToken,
  isRejectedRefreshError,
  logout as apiLogout,
  refreshAccessToken,
  setTokens,
  subscribeToLogout,
} from '../api.js';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const queryClient = useQueryClient();
  const [isAuthenticated, setIsAuthenticated] = useState(() => Boolean(getAccessToken()));
  const [isLoading, setIsLoading] = useState(
    () => !getAccessToken() && Boolean(getRefreshToken()),
  );
  const [refreshError, setRefreshError] = useState(false);
  const mountedRef = useRef(false);
  const refreshAttemptIdRef = useRef(0);

  const runStartupRefresh = useCallback(() => {
    if (getAccessToken()) {
      setIsAuthenticated(true);
      setIsLoading(false);
      setRefreshError(false);
      return Promise.resolve();
    }

    if (!getRefreshToken()) {
      clearTokens();
      setIsAuthenticated(false);
      setIsLoading(false);
      setRefreshError(false);
      return Promise.resolve();
    }

    const attemptId = ++refreshAttemptIdRef.current;
    setIsLoading(true);
    setRefreshError(false);

    return refreshAccessToken()
      .then(() => {
        if (!mountedRef.current || attemptId !== refreshAttemptIdRef.current) {
          return;
        }
        setIsAuthenticated(true);
        setIsLoading(false);
        setRefreshError(false);
      })
      .catch((error) => {
        if (!mountedRef.current || attemptId !== refreshAttemptIdRef.current) {
          return;
        }
        if (isRejectedRefreshError(error) || !getRefreshToken()) {
          clearTokens();
          queryClient.clear();
          setIsAuthenticated(false);
          setIsLoading(false);
          setRefreshError(false);
          return;
        }
        setIsAuthenticated(false);
        setIsLoading(false);
        setRefreshError(true);
      });
  }, [queryClient]);

  useEffect(() => {
    mountedRef.current = true;

    const unsubscribe = subscribeToLogout(() => {
      refreshAttemptIdRef.current += 1;
      setIsAuthenticated(false);
      setIsLoading(false);
      setRefreshError(false);
      queryClient.clear();
    });

    runStartupRefresh();

    return () => {
      mountedRef.current = false;
      unsubscribe();
    };
  }, [queryClient, runStartupRefresh]);

  const login = useCallback(
    (accessToken, refreshToken) => {
      refreshAttemptIdRef.current += 1;
      queryClient.clear();
      setTokens(accessToken, refreshToken);
      setIsAuthenticated(true);
      setIsLoading(false);
      setRefreshError(false);
    },
    [queryClient],
  );

  const logout = useCallback(async () => {
    refreshAttemptIdRef.current += 1;
    await apiLogout();
    queryClient.clear();
    setIsAuthenticated(false);
    setIsLoading(false);
    setRefreshError(false);
  }, [queryClient]);

  return (
    <AuthContext.Provider
      value={{
        isAuthenticated,
        isLoading,
        refreshError,
        retryRefresh: runStartupRefresh,
        login,
        logout,
      }}
    >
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
