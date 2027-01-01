import { StrictMode, useEffect } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from './context/AuthContext.jsx';
import { ProfileProvider } from './context/ProfileContext.jsx';
import { getAccessToken, getRefreshToken, refreshAccessToken, setTokens } from './api.js';
import App from './App.jsx';

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function renderAtRoute(initialPath) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });

  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialPath]}>
        <AuthProvider>
          <ProfileProvider>
            <App />
          </ProfileProvider>
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

function jsonResponse(status, body) {
  return new Response(body === null ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('MediVault routing and protected pages', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it.each(['/profiles', '/profiles/new', '/claim'])(
    'redirects %s to /login when there is no session',
    async (route) => {
      renderAtRoute(route);

      await waitFor(() => {
        expect(screen.getByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();
      });
      expect(screen.queryByRole('heading', { name: /my profiles/i })).not.toBeInTheDocument();
    },
  );

  it('renders profiles, selected profile banner, first-name switcher, and logs out cleanly', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(2026, 11, 24));
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-1',
              mvId: 'MV-2345ABCD',
              fullName: 'Asha Devi',
              dob: '1995-05-10',
              gender: 'FEMALE',
              relation: 'Self',
              status: 'ACTIVE',
              role: 'OWNER',
              aadhaarMasked: 'XXXX XXXX 1234',
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, [{ maskedName: 'R***a' }]));
      }
      if (url === '/api/auth/logout') {
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const banner = await screen.findByRole('region', { name: /selected profile/i });
    expect(within(banner).getByText('Selected profile')).toBeInTheDocument();
    expect(within(banner).getByText('Asha Devi')).toBeInTheDocument();
    expect(within(banner).getByText('Age 31 \u00b7 Female')).toBeInTheDocument();
    expect(within(banner).getByText('MV-2345ABCD')).toBeInTheDocument();

    const card = screen.getByRole('article', { name: 'Asha Devi' });
    expect(within(card).getByRole('heading', { name: 'Asha Devi' })).toBeInTheDocument();
    expect(within(card).getByText('Age 31 \u00b7 Female')).toBeInTheDocument();
    expect(within(card).getByText('Self')).toBeInTheDocument();
    expect(within(card).getByText('MV-2345ABCD')).toBeInTheDocument();
    expect(within(card).getByText('XXXX XXXX 1234')).toBeInTheDocument();
    expect(within(card).getByText('OWNER')).toBeInTheDocument();
    expect(within(card).queryByText('ACTIVE')).not.toBeInTheDocument();

    expect(screen.getByText(/a hospital created a profile for you/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /claim profile/i })).toHaveAttribute('href', '/claim');

    const switcher = screen.getByLabelText(/active profile/i);
    expect(switcher).toHaveValue('prof-1');
    expect(within(switcher).getByRole('option', { name: 'Asha (MV-2345ABCD)' })).toBeInTheDocument();
    expect(switcher.className).toContain('w-full');
    expect(switcher.className).toContain('min-w-0');

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.getItem('medivault_refresh_token')).toBe('refresh-1');
    expect(window.sessionStorage.length).toBe(1);

    fireEvent.click(screen.getByRole('button', { name: /logout/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();
    });
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/auth/logout',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ refreshToken: 'refresh-1' }),
      }),
    );
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
  });

  it('renders UNCLAIMED status badge only, shows child age in months, updates banner on switch, and hides banner when empty', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(2026, 11, 24));
    setTokens('access-1', 'refresh-1');
    let returnEmpty = false;
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(
            200,
            returnEmpty
              ? []
              : [
                  {
                    id: 'prof-1',
                    mvId: 'MV-1111AAAA',
                    fullName: 'Kiran Rao',
                    dob: '1992-08-15',
                    gender: 'MALE',
                    relation: null,
                    status: 'UNCLAIMED',
                    role: 'OWNER',
                    aadhaarMasked: 'XXXX XXXX 4321',
                  },
                  {
                    id: 'prof-2',
                    mvId: 'MV-2222BBBB',
                    fullName: 'Aarav Rao',
                    dob: '2025-10-10',
                    gender: 'MALE',
                    relation: 'Son',
                    status: 'ACTIVE',
                    role: 'GUARDIAN',
                    aadhaarMasked: null,
                  },
                ],
          ),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    const view = renderAtRoute('/profiles');

    const banner = await screen.findByRole('region', { name: /selected profile/i });
    expect(within(banner).getByText('Kiran Rao')).toBeInTheDocument();
    expect(within(banner).getByText('Age 34 \u00b7 Male')).toBeInTheDocument();
    expect(within(banner).getByText('MV-1111AAAA')).toBeInTheDocument();

    const kiranCard = screen.getByRole('article', { name: 'Kiran Rao' });
    expect(within(kiranCard).getByText('UNCLAIMED')).toBeInTheDocument();
    expect(within(kiranCard).getByText('OWNER')).toBeInTheDocument();
    expect(within(kiranCard).getByText('XXXX XXXX 4321')).toBeInTheDocument();

    const aaravCard = screen.getByRole('article', { name: 'Aarav Rao' });
    expect(within(aaravCard).getByText('Age 14 months \u00b7 Male')).toBeInTheDocument();
    expect(within(aaravCard).getByText('Son')).toBeInTheDocument();
    expect(within(aaravCard).getByText('GUARDIAN')).toBeInTheDocument();
    expect(within(aaravCard).getByText('Not added')).toBeInTheDocument();
    expect(within(aaravCard).queryByText('ACTIVE')).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/active profile/i), { target: { value: 'prof-2' } });
    expect(within(banner).getByText('Aarav Rao')).toBeInTheDocument();
    expect(within(banner).getByText('Age 14 months \u00b7 Male')).toBeInTheDocument();
    expect(within(banner).getByText('MV-2222BBBB')).toBeInTheDocument();

    view.unmount();
    returnEmpty = true;
    renderAtRoute('/profiles');
    expect(await screen.findByText(/no profiles yet/i)).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: /selected profile/i })).not.toBeInTheDocument();
  });

  it('rejects non-0 Aadhaar on client and displays server 400 and 409 messages on /profiles/new', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        if (body.fullName === 'Bad Server Input') {
          return Promise.resolve(jsonResponse(400, { error: 'Use a demo Aadhaar number that starts with 0' }));
        }
        return Promise.resolve(
          jsonResponse(409, { error: 'A profile with these details already exists' }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles/new');

    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));
    expect(await screen.findByText(/full name is required/i)).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Asha Devi' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1985-04-12' } });
    fireEvent.change(screen.getByLabelText(/gender/i), { target: { value: 'FEMALE' } });
    fireEvent.change(screen.getByLabelText(/demo aadhaar, must start with 0 \(not verified\)/i), {
      target: { value: '123456789012' },
    });
    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));

    expect(await screen.findByText(/must be exactly 12 digits and start with 0/i)).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalledWith(
      '/api/profiles',
      expect.objectContaining({ method: 'POST' }),
    );

    fireEvent.change(screen.getByLabelText(/demo aadhaar, must start with 0 \(not verified\)/i), {
      target: { value: '023456789012' },
    });
    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'A profile with these details already exists',
      );
    });

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Bad Server Input' } });
    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'Use a demo Aadhaar number that starts with 0',
      );
    });
  });

  it('submits NewProfilePage without Aadhaar when left empty', async () => {
    setTokens('access-1', 'refresh-1');
    const postPayloads = [];
    let profilesGetCount = 0;
    const createdProfile = {
      id: 'prof-child',
      mvId: 'MV-CHLD0001',
      fullName: 'Aarav Child',
      dob: '2022-06-15',
      gender: 'MALE',
      relation: 'Child',
      status: 'ACTIVE',
      role: 'OWNER',
      aadhaarMasked: null,
    };

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles' && (!init || !init.method || init.method === 'GET')) {
        profilesGetCount += 1;
        return Promise.resolve(jsonResponse(200, postPayloads.length > 0 ? [createdProfile] : []));
      }
      if (url === '/api/profiles' && init?.method === 'POST') {
        postPayloads.push(JSON.parse(init.body));
        return Promise.resolve(jsonResponse(201, createdProfile));
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-child/access') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-child/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles/new');

    await waitFor(() => {
      expect(profilesGetCount).toBe(1);
    });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Aarav Child' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '2022-06-15' } });
    fireEvent.change(screen.getByLabelText(/gender/i), { target: { value: 'MALE' } });
    fireEvent.change(screen.getByLabelText(/relation/i), { target: { value: 'Child' } });
    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    });

    expect(postPayloads).toEqual([
      {
        fullName: 'Aarav Child',
        dob: '2022-06-15',
        gender: 'MALE',
        relation: 'Child',
        contactMobile: null,
        aadhaar: null,
      },
    ]);
    expect(await screen.findByRole('article', { name: 'Aarav Child' })).toBeInTheDocument();
  });

  it('submits ClaimPage without Aadhaar when left empty', async () => {
    setTokens('access-1', 'refresh-1');
    const claimPayloads = [];
    const claimedProfile = {
      id: 'prof-legacy',
      mvId: 'MV-LEG00001',
      fullName: 'Meena Devi',
      dob: '1990-04-15',
      gender: 'FEMALE',
      relation: null,
      status: 'ACTIVE',
      role: 'OWNER',
      aadhaarMasked: null,
    };

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, claimPayloads.length > 0 ? [claimedProfile] : []));
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(
          jsonResponse(200, claimPayloads.length > 0 ? [] : [{ maskedName: 'M*********' }]),
        );
      }
      if (url === '/api/profiles/claim' && init?.method === 'POST') {
        claimPayloads.push(JSON.parse(init.body));
        return Promise.resolve(jsonResponse(200, claimedProfile));
      }
      if (url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-legacy/access') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-legacy/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/claim');

    expect(await screen.findByText('M\u2022\u2022\u2022\u2022\u2022')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText(/mv-id/i), { target: { value: 'MV-LEG00001' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1990-04-15' } });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    });

    expect(claimPayloads).toEqual([{ mvId: 'MV-LEG00001', dob: '1990-04-15' }]);
    expect(Object.hasOwn(claimPayloads[0], 'aadhaar')).toBe(false);
    expect(
      screen.getByText('Welcome, Meena! Your profile is now linked to your account.'),
    ).toBeInTheDocument();
  });

  it('uppercases MV-ID, validates demo Aadhaar, sends right claim body, and shows generic error on 404', async () => {
    setTokens('access-1', 'refresh-1');
    const claimPayloads = [];
    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(
          jsonResponse(200, [{ maskedName: 'P*' }, { maskedName: 'R***************' }]),
        );
      }
      if (url === '/api/profiles/claim' && init?.method === 'POST') {
        claimPayloads.push(JSON.parse(init.body));
        return Promise.resolve(jsonResponse(404, { error: 'Profile not found' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/claim');

    await waitFor(() => {
      expect(
        screen.getByText(/a hospital created a profile for your mobile number\. enter its mv-id and details below\./i),
      ).toBeInTheDocument();
    });
    expect(screen.getByText('P\u2022\u2022\u2022\u2022\u2022')).toBeInTheDocument();
    expect(screen.getByText('R\u2022\u2022\u2022\u2022\u2022')).toBeInTheDocument();

    const mvIdInput = screen.getByLabelText(/mv-id/i);
    fireEvent.change(mvIdInput, { target: { value: 'mv-ab12cd34' } });
    expect(mvIdInput).toHaveValue('MV-AB12CD34');

    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1990-01-01' } });
    fireEvent.change(screen.getByLabelText(/aadhaar \(demo\)/i), {
      target: { value: '912345678901' },
    });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    expect(await screen.findByText(/must be exactly 12 digits and start with 0/i)).toBeInTheDocument();
    expect(claimPayloads).toHaveLength(0);

    fireEvent.change(screen.getByLabelText(/aadhaar \(demo\)/i), { target: { value: '' } });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'We could not verify these details. Check them and try again.',
      );
    });
    expect(screen.getByRole('alert')).not.toHaveTextContent(/profile not found/i);
    expect(claimPayloads).toEqual([{ mvId: 'MV-AB12CD34', dob: '1990-01-01' }]);
    expect(Object.hasOwn(claimPayloads[0], 'aadhaar')).toBe(false);

    fireEvent.change(screen.getByLabelText(/aadhaar \(demo\)/i), {
      target: { value: '012345678901' },
    });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    await waitFor(() => {
      expect(claimPayloads).toHaveLength(2);
    });
    expect(claimPayloads[1]).toEqual({
      mvId: 'MV-AB12CD34',
      dob: '1990-01-01',
      aadhaar: '012345678901',
    });
    expect(screen.getByRole('alert')).toHaveTextContent(
      'We could not verify these details. Check them and try again.',
    );
  });

  it('redirects to /profiles, selects the claimed profile, and shows the first-name welcome notice', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(2026, 11, 24));
    setTokens('access-1', 'refresh-1');
    const consoleLogSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
    const consoleInfoSpy = vi.spyOn(console, 'info').mockImplementation(() => {});
    const consoleWarnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {});
    let claimed = false;
    const existingProfile = {
      id: 'prof-1',
      mvId: 'MV-1111AAAA',
      fullName: 'Asha Devi',
      dob: '1985-04-12',
      gender: 'FEMALE',
      relation: 'Self',
      status: 'ACTIVE',
      role: 'OWNER',
      aadhaarMasked: 'XXXX XXXX 1234',
    };
    const claimedProfile = {
      id: 'prof-9',
      mvId: 'MV-AB12CD34',
      fullName: 'Rohan Das',
      dob: '1995-05-10',
      gender: 'MALE',
      relation: null,
      status: 'ACTIVE',
      role: 'OWNER',
      aadhaarMasked: 'XXXX XXXX 8901',
    };

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, claimed ? [existingProfile, claimedProfile] : [existingProfile]),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, claimed ? [] : [{ maskedName: 'R********' }]));
      }
      if (url === '/api/profiles/claim' && init?.method === 'POST') {
        claimed = true;
        return Promise.resolve(jsonResponse(200, claimedProfile));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/claim');

    await waitFor(() => {
      expect(screen.getByText('R\u2022\u2022\u2022\u2022\u2022')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText(/mv-id/i), { target: { value: 'mv-ab12cd34' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1995-05-10' } });
    fireEvent.change(screen.getByLabelText(/aadhaar \(demo\)/i), {
      target: { value: '012345678901' },
    });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    });
    expect(
      screen.getByText('Welcome, Rohan! Your profile is now linked to your account.'),
    ).toBeInTheDocument();

    const switcher = screen.getByLabelText(/active profile/i);
    expect(switcher).toHaveValue('prof-9');
    expect(within(switcher).getByRole('option', { name: 'Rohan (MV-AB12CD34)' })).toBeInTheDocument();

    const banner = screen.getByRole('region', { name: /selected profile/i });
    expect(within(banner).getByText('Rohan Das')).toBeInTheDocument();
    expect(within(banner).getByText('Age 31 \u00b7 Male')).toBeInTheDocument();
    expect(within(banner).getByText('MV-AB12CD34')).toBeInTheDocument();

    const rohanCard = screen.getByRole('article', { name: 'Rohan Das' });
    expect(within(rohanCard).getByText('Age 31 \u00b7 Male')).toBeInTheDocument();
    expect(within(rohanCard).getByText('MV-AB12CD34')).toBeInTheDocument();
    expect(within(rohanCard).getByText('OWNER')).toBeInTheDocument();
    expect(within(rohanCard).getByText('XXXX XXXX 8901')).toBeInTheDocument();
    expect(within(rohanCard).queryByText('ACTIVE')).not.toBeInTheDocument();

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(1);
    expect(consoleLogSpy).not.toHaveBeenCalled();
    expect(consoleInfoSpy).not.toHaveBeenCalled();
    expect(consoleWarnSpy).not.toHaveBeenCalled();
  });

  it('shows the professional disclaimer in the footer on an authenticated page (/profiles)', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    const footer = screen.getByRole('contentinfo');
    expect(footer).toHaveTextContent(
      /^Demo environment · Fictional data only · Not medical advice$/,
    );
    expect(footer).toHaveClass('text-center', 'text-xs', 'text-slate-500');
  });

  it('refreshes the token before protected data requests on reload and shows loading state while refreshing', async () => {
    window.sessionStorage.setItem('medivault_refresh_token', 'refresh-1');
    expect(getAccessToken()).toBeNull();

    const consoleLogSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
    const consoleInfoSpy = vi.spyOn(console, 'info').mockImplementation(() => {});
    const consoleWarnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    const alertSpy = vi.spyOn(window, 'alert').mockImplementation(() => {});
    const confirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true);
    const promptSpy = vi.spyOn(window, 'prompt').mockImplementation(() => '');

    const refreshDeferred = deferred();
    const requestLog = [];

    const fetchMock = vi.fn((url, init) => {
      requestLog.push(url);
      if (url === '/api/auth/refresh') {
        expect(init?.method).toBe('POST');
        expect(JSON.parse(init.body)).toEqual({ refreshToken: 'refresh-1' });
        return refreshDeferred.promise;
      }

      const authHeader = init?.headers?.get('Authorization');
      if (authHeader !== 'Bearer fresh-access') {
        return Promise.resolve(jsonResponse(401, { error: 'Unauthorized' }));
      }

      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-1',
              mvId: 'MV-2345ABCD',
              fullName: 'Asha Devi',
              dob: '1995-05-10',
              gender: 'FEMALE',
              relation: 'Self',
              status: 'ACTIVE',
              role: 'OWNER',
              aadhaarMasked: 'XXXX XXXX 1234',
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/access/invites') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/access') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [],
            page: 0,
            size: 10,
            totalElements: 0,
            totalPages: 0,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    expect(screen.getByText('Loading...')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /my profiles/i })).not.toBeInTheDocument();
    await waitFor(() => {
      expect(requestLog).toEqual(['/api/auth/refresh']);
    });

    refreshDeferred.resolve(
      jsonResponse(200, {
        accessToken: 'fresh-access',
        refreshToken: 'refresh-2',
        expiresInSeconds: 900,
      }),
    );

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    expect(await screen.findByRole('article', { name: 'Asha Devi' })).toBeInTheDocument();

    expect(requestLog[0]).toBe('/api/auth/refresh');
    expect(requestLog).toContain('/api/profiles');
    expect(requestLog).toContain('/api/profiles/claimable');
    for (let i = 0; i < fetchMock.mock.results.length; i += 1) {
      const response = await fetchMock.mock.results[i].value;
      expect(response.status).not.toBe(401);
    }

    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
    expect(window.localStorage.length).toBe(0);
    expect(consoleLogSpy).not.toHaveBeenCalled();
    expect(consoleInfoSpy).not.toHaveBeenCalled();
    expect(consoleWarnSpy).not.toHaveBeenCalled();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
    expect(alertSpy).not.toHaveBeenCalled();
    expect(confirmSpy).not.toHaveBeenCalled();
    expect(promptSpy).not.toHaveBeenCalled();
  });

  it('calls /api/auth/refresh exactly once across StrictMode double effects and concurrent refresh callers', async () => {
    window.sessionStorage.setItem('medivault_refresh_token', 'refresh-1');
    const refreshDeferred = deferred();
    let refreshCalls = 0;

    function ExtraRefreshEffect() {
      useEffect(() => {
        refreshAccessToken().catch(() => {});
      }, []);
      return null;
    }

    const fetchMock = vi.fn((url) => {
      if (url === '/api/auth/refresh') {
        refreshCalls += 1;
        return refreshDeferred.promise;
      }
      if (url === '/api/profiles' || url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });

    render(
      <StrictMode>
        <QueryClientProvider client={queryClient}>
          <MemoryRouter initialEntries={['/profiles']}>
            <AuthProvider>
              <ExtraRefreshEffect />
              <ProfileProvider>
                <App />
              </ProfileProvider>
            </AuthProvider>
          </MemoryRouter>
        </QueryClientProvider>
      </StrictMode>,
    );

    await waitFor(() => {
      expect(refreshCalls).toBe(1);
    });

    refreshDeferred.resolve(
      jsonResponse(200, {
        accessToken: 'fresh-access',
        refreshToken: 'refresh-2',
        expiresInSeconds: 900,
      }),
    );

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    expect(refreshCalls).toBe(1);
    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
  });

  it('clears tokens, redirects to /login, and sends no data requests when startup refresh fails with 401', async () => {
    window.sessionStorage.setItem('medivault_refresh_token', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/auth/refresh') {
        return Promise.resolve(jsonResponse(401, { error: 'Invalid or expired refresh token' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/refresh');
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
    expect(window.sessionStorage.length).toBe(0);
  });

  it('does not call /api/auth/refresh and redirects to /login when there is no refresh token', async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();
    });

    expect(fetchMock).not.toHaveBeenCalled();
    expect(getAccessToken()).toBeNull();
    expect(getRefreshToken()).toBeNull();
  });

  it('refreshes once and retries when a request gets 401 while the app is open', async () => {
    setTokens('access-1', 'refresh-1');
    let postAttempts = 0;
    let refreshCalls = 0;

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles' && init?.method === 'POST') {
        postAttempts += 1;
        if (postAttempts === 1) {
          expect(init.headers.get('Authorization')).toBe('Bearer access-1');
          return Promise.resolve(jsonResponse(401, { error: 'Token expired' }));
        }
        expect(init.headers.get('Authorization')).toBe('Bearer fresh-access');
        return Promise.resolve(
          jsonResponse(201, {
            id: 'prof-new',
            mvId: 'MV-9999ZZZZ',
            fullName: 'Asha Devi',
            dob: '1985-04-12',
            gender: 'FEMALE',
            status: 'ACTIVE',
            role: 'OWNER',
          }),
        );
      }
      if (url === '/api/auth/refresh') {
        refreshCalls += 1;
        return Promise.resolve(
          jsonResponse(200, {
            accessToken: 'fresh-access',
            refreshToken: 'refresh-2',
            expiresInSeconds: 900,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles/new');

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Asha Devi' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1985-04-12' } });
    fireEvent.change(screen.getByLabelText(/gender/i), { target: { value: 'FEMALE' } });
    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    });

    expect(postAttempts).toBe(2);
    expect(refreshCalls).toBe(1);
    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
  });

  it.each([
    ['502', () => Promise.resolve(jsonResponse(502, { error: 'Bad Gateway' }))],
    ['network error', () => Promise.reject(new TypeError('Failed to fetch'))],
    ['429', () => Promise.resolve(jsonResponse(429, { error: 'Too many requests' }))],
  ])(
    'keeps tokens, stays off /login, sends no data requests, and shows wake-up Retry UI when startup refresh fails with %s',
    async (_label, refreshResponseFactory) => {
      window.sessionStorage.setItem('medivault_refresh_token', 'refresh-1');
      const fetchMock = vi.fn((url) => {
        if (url === '/api/auth/refresh') {
          return refreshResponseFactory();
        }
        return Promise.reject(new Error(`Unexpected fetch: ${url}`));
      });
      vi.stubGlobal('fetch', fetchMock);

      renderAtRoute('/profiles');

      expect(await screen.findByText('Server is waking up. Please try again.')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
      expect(screen.queryByRole('heading', { name: /sign in to medivault/i })).not.toBeInTheDocument();
      expect(screen.queryByRole('heading', { name: /my profiles/i })).not.toBeInTheDocument();

      expect(fetchMock).toHaveBeenCalledTimes(1);
      expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/refresh');
      expect(getAccessToken()).toBeNull();
      expect(getRefreshToken()).toBe('refresh-1');
      expect(window.sessionStorage.getItem('medivault_refresh_token')).toBe('refresh-1');
    },
  );

  it('re-runs startup refresh once per Retry attempt and loads protected data once Retry succeeds', async () => {
    window.sessionStorage.setItem('medivault_refresh_token', 'refresh-1');
    const retryDeferred = deferred();
    const requestLog = [];
    let refreshCalls = 0;

    const fetchMock = vi.fn((url, init) => {
      requestLog.push(url);
      if (url === '/api/auth/refresh') {
        refreshCalls += 1;
        if (refreshCalls === 1) {
          return Promise.resolve(jsonResponse(502, { error: 'Bad Gateway' }));
        }
        return retryDeferred.promise;
      }

      if (init?.headers?.get('Authorization') !== 'Bearer fresh-access') {
        return Promise.resolve(jsonResponse(401, { error: 'Unauthorized' }));
      }

      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-1',
              mvId: 'MV-2345ABCD',
              fullName: 'Asha Devi',
              dob: '1995-05-10',
              gender: 'FEMALE',
              relation: 'Self',
              status: 'ACTIVE',
              role: 'OWNER',
              aadhaarMasked: 'XXXX XXXX 1234',
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [],
            page: 0,
            size: 10,
            totalElements: 0,
            totalPages: 0,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });

    render(
      <StrictMode>
        <QueryClientProvider client={queryClient}>
          <MemoryRouter initialEntries={['/profiles']}>
            <AuthProvider>
              <ProfileProvider>
                <App />
              </ProfileProvider>
            </AuthProvider>
          </MemoryRouter>
        </QueryClientProvider>
      </StrictMode>,
    );

    expect(await screen.findByText('Server is waking up. Please try again.')).toBeInTheDocument();
    expect(refreshCalls).toBe(1);
    expect(requestLog).toEqual(['/api/auth/refresh']);

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() => {
      expect(refreshCalls).toBe(2);
    });
    expect(screen.getByText('Loading...')).toBeInTheDocument();
    expect(requestLog).toEqual(['/api/auth/refresh', '/api/auth/refresh']);

    retryDeferred.resolve(
      jsonResponse(200, {
        accessToken: 'fresh-access',
        refreshToken: 'refresh-2',
        expiresInSeconds: 900,
      }),
    );

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    expect(await screen.findByRole('article', { name: 'Asha Devi' })).toBeInTheDocument();
    expect(refreshCalls).toBe(2);
    expect(requestLog).toContain('/api/profiles');
    expect(requestLog).toContain('/api/profiles/claimable');
    expect(getAccessToken()).toBe('fresh-access');
    expect(getRefreshToken()).toBe('refresh-2');
  });

  it('does not log out and keeps tokens when an open-app data request gets 401 and refresh returns 502', async () => {
    setTokens('access-1', 'refresh-1');
    let refreshCalls = 0;

    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-1',
              mvId: 'MV-1111AAAA',
              fullName: 'Asha Devi',
              dob: '1995-05-10',
              gender: 'FEMALE',
              relation: 'Self',
              status: 'ACTIVE',
              role: 'OWNER',
              aadhaarMasked: 'XXXX XXXX 1234',
            },
            {
              id: 'prof-2',
              mvId: 'MV-2222BBBB',
              fullName: 'Rohan Das',
              dob: '1992-08-15',
              gender: 'MALE',
              relation: 'Spouse',
              status: 'ACTIVE',
              role: 'OWNER',
              aadhaarMasked: null,
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [],
            page: 0,
            size: 10,
            totalElements: 0,
            totalPages: 0,
          }),
        );
      }
      if (url === '/api/profiles/prof-2/visits?page=0&size=10') {
        return Promise.resolve(jsonResponse(401, { error: 'Token expired' }));
      }
      if (url === '/api/auth/refresh') {
        refreshCalls += 1;
        return Promise.resolve(jsonResponse(502, { error: 'Bad Gateway' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    expect(await screen.findByRole('option', { name: 'Rohan (MV-2222BBBB)' })).toBeInTheDocument();
    expect(await screen.findByText('No visits yet')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/active profile/i), { target: { value: 'prof-2' } });

    expect(await screen.findByText('Unable to load visits right now.')).toBeInTheDocument();
    expect(refreshCalls).toBe(1);
    expect(screen.getByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /logout/i })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /sign in to medivault/i })).not.toBeInTheDocument();
    expect(getAccessToken()).toBe('access-1');
    expect(getRefreshToken()).toBe('refresh-1');
    expect(window.sessionStorage.getItem('medivault_refresh_token')).toBe('refresh-1');
  });
});
