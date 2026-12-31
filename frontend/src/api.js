const REFRESH_TOKEN_KEY = 'medivault_refresh_token';

let accessToken = null;
let refreshPromise = null;
const logoutListeners = new Set();

export class ApiError extends Error {
  constructor(message, status, data = null) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.data = data;
  }
}

function readStorageRefreshToken() {
  try {
    return window.sessionStorage.getItem(REFRESH_TOKEN_KEY);
  } catch {
    return null;
  }
}

function writeStorageRefreshToken(token) {
  try {
    if (token) {
      window.sessionStorage.setItem(REFRESH_TOKEN_KEY, token);
    } else {
      window.sessionStorage.removeItem(REFRESH_TOKEN_KEY);
    }
  } catch {
    // Ignore storage unavailability in restricted contexts.
  }
}

export function getAccessToken() {
  return accessToken;
}

export function getRefreshToken() {
  return readStorageRefreshToken();
}

export function hasSession() {
  return Boolean(accessToken || readStorageRefreshToken());
}

export function setTokens(nextAccessToken, nextRefreshToken) {
  accessToken = nextAccessToken || null;
  if (nextRefreshToken !== undefined) {
    writeStorageRefreshToken(nextRefreshToken || null);
  }
}

export function clearTokens() {
  accessToken = null;
  writeStorageRefreshToken(null);
}

export function subscribeToLogout(listener) {
  logoutListeners.add(listener);
  return () => {
    logoutListeners.delete(listener);
  };
}

function notifyLogout() {
  for (const listener of logoutListeners) {
    listener();
  }
}

function forceLogout() {
  clearTokens();
  notifyLogout();
}

async function parseResponseBody(response) {
  if (response.status === 204) {
    return null;
  }
  if (typeof response.text === 'function') {
    const text = await response.text();
    if (!text) {
      return null;
    }
    try {
      return JSON.parse(text);
    } catch {
      return text;
    }
  }
  if (typeof response.json === 'function') {
    return response.json().catch(() => null);
  }
  return null;
}

function buildErrorMessage(data, status) {
  if (data && typeof data === 'object') {
    if (typeof data.error === 'string' && data.error.trim()) {
      return data.error;
    }
    if (typeof data.message === 'string' && data.message.trim()) {
      return data.message;
    }
  }
  return `Request failed with status ${status}`;
}

const REJECTED_REFRESH_STATUSES = new Set([400, 401, 403]);

export function isRejectedRefreshError(error) {
  return error instanceof ApiError && REJECTED_REFRESH_STATUSES.has(error.status);
}

export async function refreshAccessToken() {
  // Share one in-flight refresh so parallel calls and 401s do not reuse rotated refresh tokens.
  if (refreshPromise) {
    return refreshPromise;
  }

  refreshPromise = (async () => {
    const refreshToken = readStorageRefreshToken();
    if (!refreshToken) {
      clearTokens();
      throw new ApiError('Session expired', 401);
    }

    const response = await fetch('/api/auth/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    });

    const data = await parseResponseBody(response);
    if (!response.ok || !data?.accessToken || !data?.refreshToken) {
      const status = typeof response.status === 'number' ? response.status : 401;
      const error = new ApiError(buildErrorMessage(data, status), status, data);
      if (REJECTED_REFRESH_STATUSES.has(status)) {
        clearTokens();
      }
      throw error;
    }

    setTokens(data.accessToken, data.refreshToken);
    return data.accessToken;
  })();

  try {
    return await refreshPromise;
  } finally {
    refreshPromise = null;
  }
}

async function executeFetch(url, options, token) {
  const headers = new Headers(options.headers || {});
  let body = options.body;

  if (body !== undefined && body !== null && !(body instanceof FormData)) {
    if (!headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    if (typeof body !== 'string') {
      body = JSON.stringify(body);
    }
  }

  if (!options.skipAuth && token) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  return fetch(url, {
    method: options.method || 'GET',
    headers,
    body,
    signal: options.signal,
  });
}

export async function apiFetch(url, options = {}) {
  const isAuthEndpoint = Boolean(options.skipAuth || url.startsWith('/api/auth/'));
  const requestOptions = { ...options, skipAuth: isAuthEndpoint };

  let response = await executeFetch(url, requestOptions, accessToken);

  if (response.status === 401 && !isAuthEndpoint) {
    let nextToken;
    try {
      nextToken = await refreshAccessToken();
    } catch (error) {
      if (isRejectedRefreshError(error)) {
        forceLogout();
      }
      throw error;
    }

    response = await executeFetch(url, requestOptions, nextToken);
    if (response.status === 401) {
      forceLogout();
      const data = await parseResponseBody(response);
      throw new ApiError(buildErrorMessage(data, 401), 401, data);
    }
  }

  const data = await parseResponseBody(response);
  if (!response.ok) {
    throw new ApiError(buildErrorMessage(data, response.status), response.status, data);
  }

  return data;
}

export function requestOtp(mobile) {
  return apiFetch('/api/auth/otp/request', {
    method: 'POST',
    body: { mobile },
    skipAuth: true,
  });
}

export function verifyOtp(mobile, otp) {
  return apiFetch('/api/auth/otp/verify', {
    method: 'POST',
    body: { mobile, otp },
    skipAuth: true,
  });
}

export async function logout() {
  const refreshToken = readStorageRefreshToken();
  clearTokens();
  notifyLogout();

  if (!refreshToken) {
    return;
  }

  try {
    await fetch('/api/auth/logout', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    });
  } catch {
    // Local tokens are already cleared; ignore logout network errors.
  }
}

export function fetchProfiles() {
  return apiFetch('/api/profiles');
}

export function fetchClaimableProfiles() {
  return apiFetch('/api/profiles/claimable');
}

export function createProfile(payload) {
  return apiFetch('/api/profiles', {
    method: 'POST',
    body: payload,
  });
}

export function claimProfile({ mvId, dob, aadhaar }) {
  const body = { mvId, dob };
  const trimmedAadhaar = typeof aadhaar === 'string' ? aadhaar.trim() : '';
  if (trimmedAadhaar) {
    body.aadhaar = trimmedAadhaar;
  }
  return apiFetch('/api/profiles/claim', {
    method: 'POST',
    body,
  });
}

export function fetchMyHospitals() {
  return apiFetch('/api/hospitals/mine');
}

export function registerHospital(payload) {
  return apiFetch('/api/hospitals', {
    method: 'POST',
    body: payload,
  });
}

export function fetchHospitalPatients(hospitalId, page = 0, size = 10) {
  const params = new URLSearchParams({
    page: String(page),
    size: String(size),
  });
  return apiFetch(`/api/hospitals/${hospitalId}/patients?${params.toString()}`);
}

export function createHospitalPatient(hospitalId, { fullName, dob, gender, contactMobile, aadhaar }) {
  const body = { fullName, dob, gender, contactMobile };
  const trimmedAadhaar = typeof aadhaar === 'string' ? aadhaar.trim() : '';
  if (trimmedAadhaar) {
    body.aadhaar = trimmedAadhaar;
  }
  return apiFetch(`/api/hospitals/${hospitalId}/patients`, {
    method: 'POST',
    body,
  });
}

export function fetchHospitalStaff(hospitalId) {
  return apiFetch(`/api/hospitals/${hospitalId}/staff`);
}

export function addHospitalStaff(hospitalId, payload) {
  return apiFetch(`/api/hospitals/${hospitalId}/staff`, {
    method: 'POST',
    body: payload,
  });
}

export function removeHospitalStaff(hospitalId, staffId) {
  return apiFetch(`/api/hospitals/${hospitalId}/staff/${staffId}`, {
    method: 'DELETE',
  });
}

export function fetchAdminHospitals(status = 'PENDING') {
  const query = status ? `?status=${encodeURIComponent(status)}` : '';
  return apiFetch(`/api/admin/hospitals${query}`);
}

export function approveHospital(hospitalId) {
  return apiFetch(`/api/admin/hospitals/${hospitalId}/approve`, {
    method: 'POST',
  });
}

export function rejectHospital(hospitalId) {
  return apiFetch(`/api/admin/hospitals/${hospitalId}/reject`, {
    method: 'POST',
  });
}

export function fetchHospitalPatientVisits(hospitalId, profileId, page = 0, size = 10) {
  const params = new URLSearchParams({
    page: String(page),
    size: String(size),
  });
  return apiFetch(`/api/hospitals/${hospitalId}/patients/${profileId}/visits?${params.toString()}`);
}

export function createHospitalPatientVisit(hospitalId, profileId, payload) {
  return apiFetch(`/api/hospitals/${hospitalId}/patients/${profileId}/visits`, {
    method: 'POST',
    body: payload,
  });
}

export function fetchProfileVisits(profileId, page = 0, size = 10) {
  const params = new URLSearchParams({
    page: String(page),
    size: String(size),
  });
  return apiFetch(`/api/profiles/${profileId}/visits?${params.toString()}`);
}

export function fetchProfileAccess(profileId) {
  return apiFetch(`/api/profiles/${profileId}/access`);
}

export function shareProfileAccess(profileId, payload) {
  return apiFetch(`/api/profiles/${profileId}/access`, {
    method: 'POST',
    body: payload,
  });
}

export function updateProfileAccess(profileId, accessId, payload) {
  return apiFetch(`/api/profiles/${profileId}/access/${accessId}`, {
    method: 'PATCH',
    body: payload,
  });
}

export function revokeOrCancelProfileAccess(profileId, accessId) {
  return apiFetch(`/api/profiles/${profileId}/access/${accessId}`, {
    method: 'DELETE',
  });
}

export function fetchAccessInvites() {
  return apiFetch('/api/access/invites');
}

export function acceptAccessInvite(accessId) {
  return apiFetch(`/api/access/invites/${accessId}/accept`, {
    method: 'POST',
  });
}

export function declineAccessInvite(accessId) {
  return apiFetch(`/api/access/invites/${accessId}/decline`, {
    method: 'POST',
  });
}
