import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  apiFetch,
  claimProfile,
  clearTokens,
  getAccessToken,
  getRefreshToken,
  refreshAccessToken,
  setTokens,
  subscribeToLogout,
} from './api.js';

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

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

  it('shares one in-flight refresh across concurrent apiFetch 401 responses', async () => {
    setTokens('expired-access', 'refresh-1');
    const refreshDeferred = deferred();
    let refreshCalls = 0;

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/auth/refresh') {
        refreshCalls += 1;
        return refreshDeferred.promise;
      }
      if (init?.headers?.get('Authorization') === 'Bearer fresh-access') {
        return Promise.resolve(jsonResponse(200, { ok: url }));
      }
      return Promise.resolve(jsonResponse(401, { error: 'Unauthorized' }));
    });
    vi.stubGlobal('fetch', fetchMock);

    const req1 = apiFetch('/api/profiles');
    const req2 = apiFetch('/api/hospitals/mine');

    await vi.waitFor(() => {
      expect(refreshCalls).toBe(1);
    });

    refreshDeferred.resolve(
      jsonResponse(200, {
        accessToken: 'fresh-access',
        refreshToken: 'refresh-2',
        expiresInSeconds: 900,
      }),
    );

    const [res1, res2] = await Promise.all([req1, req2]);
    expect(res1).toEqual({ ok: '/api/profiles' });
    expect(res2).toEqual({ ok: '/api/hospitals/mine' });
    expect(refreshCalls).toBe(1);
    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
  });

  it('logs out after a 401 when refresh fails with 400 or 403', async () => {
    for (const status of [400, 403]) {
      setTokens('expired-access', 'refresh-1');
      const onLogout = vi.fn();
      const unsubscribe = subscribeToLogout(onLogout);

      const fetchMock = vi
        .fn()
        .mockResolvedValueOnce(jsonResponse(401, { error: 'Unauthorized' }))
        .mockResolvedValueOnce(jsonResponse(status, { error: 'Invalid refresh token' }));
      vi.stubGlobal('fetch', fetchMock);

      await expect(apiFetch('/api/profiles')).rejects.toMatchObject({ status });

      expect(getAccessToken()).toBeNull();
      expect(getRefreshToken()).toBeNull();
      expect(onLogout).toHaveBeenCalledTimes(1);

      unsubscribe();
      vi.unstubAllGlobals();
    }
  });

  it('does not log out and keeps tokens when 401-triggered refresh fails with 502, 429, or network error', async () => {
    for (const failure of [
      () => Promise.resolve(jsonResponse(502, { error: 'Bad Gateway' })),
      () => Promise.resolve(jsonResponse(429, { error: 'Too Many Requests' })),
      () => Promise.reject(new TypeError('Failed to fetch')),
    ]) {
      setTokens('expired-access', 'refresh-1');
      const onLogout = vi.fn();
      const unsubscribe = subscribeToLogout(onLogout);

      const fetchMock = vi
        .fn()
        .mockResolvedValueOnce(jsonResponse(401, { error: 'Unauthorized' }))
        .mockImplementationOnce(failure);
      vi.stubGlobal('fetch', fetchMock);

      await expect(apiFetch('/api/profiles')).rejects.toThrow();

      expect(fetchMock).toHaveBeenCalledTimes(2);
      expect(getAccessToken()).toBe('expired-access');
      expect(getRefreshToken()).toBe('refresh-1');
      expect(window.sessionStorage.getItem('medivault_refresh_token')).toBe('refresh-1');
      expect(onLogout).not.toHaveBeenCalled();

      unsubscribe();
      clearTokens();
      window.sessionStorage.clear();
      vi.unstubAllGlobals();
    }
  });
});

describe('refreshAccessToken', () => {
  beforeEach(() => {
    clearTokens();
    window.sessionStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('shares one in-flight refresh request when called concurrently', async () => {
    setTokens(null, 'refresh-1');
    const refreshDeferred = deferred();

    const fetchMock = vi.fn(() => refreshDeferred.promise);
    vi.stubGlobal('fetch', fetchMock);

    const firstCall = refreshAccessToken();
    const secondCall = refreshAccessToken();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/refresh');
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({ refreshToken: 'refresh-1' });

    refreshDeferred.resolve(
      jsonResponse(200, {
        accessToken: 'fresh-access',
        refreshToken: 'refresh-2',
        expiresInSeconds: 900,
      }),
    );

    const [token1, token2] = await Promise.all([firstCall, secondCall]);
    expect(token1).toBe('fresh-access');
    expect(token2).toBe('fresh-access');
    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
  });

  it('clears tokens when refresh fails with 401', async () => {
    setTokens(null, 'refresh-1');
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(401, { error: 'Invalid or expired refresh token' }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(refreshAccessToken()).rejects.toMatchObject({ status: 401 });
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
  });

  it('clears tokens when refresh fails with 400 or 403 or when refresh token is missing', async () => {
    for (const status of [400, 403]) {
      setTokens('access-1', 'refresh-1');
      const fetchMock = vi
        .fn()
        .mockResolvedValueOnce(jsonResponse(status, { error: 'Invalid refresh token' }));
      vi.stubGlobal('fetch', fetchMock);

      await expect(refreshAccessToken()).rejects.toMatchObject({ status });
      expect(getAccessToken()).toBeNull();
      expect(getRefreshToken()).toBeNull();
      vi.unstubAllGlobals();
    }

    setTokens('access-1', null);
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    await expect(refreshAccessToken()).rejects.toMatchObject({ status: 401 });
    expect(fetchMock).not.toHaveBeenCalled();
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
  });

  it('keeps tokens and rethrows on 502, 429, network error, and timeout', async () => {
    const networkError = new TypeError('Failed to fetch');
    const timeoutError = new DOMException('The operation was aborted', 'TimeoutError');

    for (const [mockImpl, expected] of [
      [() => Promise.resolve(jsonResponse(502, { error: 'Bad Gateway' })), { status: 502 }],
      [() => Promise.resolve(jsonResponse(429, { error: 'Too Many Requests' })), { status: 429 }],
      [() => Promise.reject(networkError), networkError],
      [() => Promise.reject(timeoutError), timeoutError],
    ]) {
      setTokens('access-1', 'refresh-1');
      const fetchMock = vi.fn(mockImpl);
      vi.stubGlobal('fetch', fetchMock);

      if (expected instanceof Error) {
        await expect(refreshAccessToken()).rejects.toBe(expected);
      } else {
        await expect(refreshAccessToken()).rejects.toMatchObject(expected);
      }

      expect(getAccessToken()).toBe('access-1');
      expect(getRefreshToken()).toBe('refresh-1');
      expect(window.sessionStorage.getItem('medivault_refresh_token')).toBe('refresh-1');

      clearTokens();
      window.sessionStorage.clear();
      vi.unstubAllGlobals();
    }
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
