import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  apiFetch,
  claimProfile,
  clearTokens,
  getAccessToken,
  getRefreshToken,
  setTokens,
  subscribeToLogout,
} from './api.js';

function jsonResponse(status, body) {
  return new Response(body === null ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('apiFetch', () => {
  beforeEach(() => {
    clearTokens();
    window.sessionStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('retries once after a 401 when refresh succeeds', async () => {
    setTokens('expired-access', 'refresh-1');
    const onLogout = vi.fn();
    const unsubscribe = subscribeToLogout(onLogout);

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(401, { error: 'Unauthorized' }))
      .mockResolvedValueOnce(
        jsonResponse(200, {
          accessToken: 'fresh-access',
          refreshToken: 'refresh-2',
          expiresInSeconds: 900,
        }),
      )
      .mockResolvedValueOnce(jsonResponse(200, [{ id: 'p-1', fullName: 'Asha' }]));
    vi.stubGlobal('fetch', fetchMock);

    const result = await apiFetch('/api/profiles');

    expect(result).toEqual([{ id: 'p-1', fullName: 'Asha' }]);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(fetchMock.mock.calls[1][0]).toBe('/api/auth/refresh');
    expect(fetchMock.mock.calls[2][1].headers.get('Authorization')).toBe('Bearer fresh-access');
    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
    expect(onLogout).not.toHaveBeenCalled();

    unsubscribe();
  });

  it('logs out after a 401 when refresh fails', async () => {
    setTokens('expired-access', 'refresh-1');
    const onLogout = vi.fn();
    const unsubscribe = subscribeToLogout(onLogout);

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(401, { error: 'Unauthorized' }))
      .mockResolvedValueOnce(jsonResponse(401, { error: 'Invalid or expired refresh token' }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiFetch('/api/profiles')).rejects.toMatchObject({ status: 401 });

    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchMock.mock.calls[1][0]).toBe('/api/auth/refresh');
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
    expect(onLogout).toHaveBeenCalledTimes(1);

    unsubscribe();
  });

  it('retries only once after a 401 and logs out if the retried request returns 401', async () => {
    setTokens('expired-access', 'refresh-1');
    const onLogout = vi.fn();
    const unsubscribe = subscribeToLogout(onLogout);

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(401, { error: 'Unauthorized' }))
      .mockResolvedValueOnce(
        jsonResponse(200, {
          accessToken: 'fresh-access',
          refreshToken: 'refresh-2',
          expiresInSeconds: 900,
        }),
      )
      .mockResolvedValueOnce(jsonResponse(401, { error: 'Unauthorized' }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiFetch('/api/profiles')).rejects.toMatchObject({ status: 401 });

    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
    expect(onLogout).toHaveBeenCalledTimes(1);

    unsubscribe();
  });
});

describe('claimProfile', () => {
  beforeEach(() => {
    setTokens('access-1', 'refresh-1');
  });

  afterEach(() => {
    clearTokens();
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('posts to /api/profiles/claim without aadhaar when omitted', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(200, { id: 'prof-1' }));
    vi.stubGlobal('fetch', fetchMock);

    await claimProfile({ mvId: 'MV-AB12CD34', dob: '1990-01-01', aadhaar: '   ' });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/profiles/claim');
    expect(fetchMock.mock.calls[0][1].method).toBe('POST');
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      mvId: 'MV-AB12CD34',
      dob: '1990-01-01',
    });
  });

  it('includes aadhaar in POST /api/profiles/claim when provided', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(200, { id: 'prof-1' }));
    vi.stubGlobal('fetch', fetchMock);

    await claimProfile({ mvId: 'MV-AB12CD34', dob: '1990-01-01', aadhaar: '012345678901' });

    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      mvId: 'MV-AB12CD34',
      dob: '1990-01-01',
      aadhaar: '012345678901',
    });
  });
});
