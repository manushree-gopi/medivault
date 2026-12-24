import { afterEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from './context/AuthContext.jsx';
import { ProfileProvider } from './context/ProfileContext.jsx';
import { getAccessToken, getRefreshToken, setTokens } from './api.js';
import App from './App.jsx';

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

  it('renders profiles, claimable notice, header switcher, and logs out cleanly', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-1',
              mvId: 'MV-2345ABCD',
              fullName: 'Asha Devi',
              dob: '1985-04-12',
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

    await waitFor(() => {
      expect(screen.getByText('Asha Devi')).toBeInTheDocument();
    });
    expect(screen.getByText('MV-2345ABCD')).toBeInTheDocument();
    expect(screen.getByText('XXXX XXXX 1234')).toBeInTheDocument();
    expect(screen.getByText('OWNER')).toBeInTheDocument();
    expect(screen.getByText('ACTIVE')).toBeInTheDocument();
    expect(screen.getByText(/a hospital created a profile for you/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /claim profile/i })).toHaveAttribute('href', '/claim');
    expect(screen.getByLabelText(/active profile/i)).toHaveValue('prof-1');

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

  it('renders UNCLAIMED status badge when relevant and hides status badge when absent', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-1',
              mvId: 'MV-1111AAAA',
              fullName: 'Kiran Rao',
              status: 'UNCLAIMED',
              role: 'OWNER',
              aadhaarMasked: 'XXXX XXXX 4321',
            },
            {
              id: 'prof-2',
              mvId: 'MV-2222BBBB',
              fullName: 'Meera Nair',
              status: null,
              role: 'VIEWER',
              aadhaarMasked: null,
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    await waitFor(() => {
      expect(screen.getByText('Kiran Rao')).toBeInTheDocument();
    });
    expect(screen.getByText('UNCLAIMED')).toBeInTheDocument();
    expect(screen.getByText('OWNER')).toBeInTheDocument();
    expect(screen.getByText('XXXX XXXX 4321')).toBeInTheDocument();
    expect(screen.getByText('Meera Nair')).toBeInTheDocument();
    expect(screen.getByText('VIEWER')).toBeInTheDocument();
    expect(screen.getByText('Not added')).toBeInTheDocument();
    expect(screen.queryByText('ACTIVE')).not.toBeInTheDocument();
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

  it('uppercases MV-ID, validates demo Aadhaar, sends right claim body, and shows generic error on 404', async () => {
    setTokens('access-1', 'refresh-1');
    const claimPayloads = [];
    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, [{ maskedName: 'R***a' }]));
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
    expect(screen.getByText('R***a')).toBeInTheDocument();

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

  it('redirects to /profiles and shows a success notice when claiming succeeds', async () => {
    setTokens('access-1', 'refresh-1');
    let claimed = false;
    const claimedProfile = {
      id: 'prof-9',
      mvId: 'MV-AB12CD34',
      fullName: 'Rohan Das',
      dob: '1990-01-01',
      gender: 'MALE',
      relation: null,
      status: 'ACTIVE',
      role: 'OWNER',
      aadhaarMasked: 'XXXX XXXX 8901',
    };

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, claimed ? [claimedProfile] : []));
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
      expect(screen.getByText('R********')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText(/mv-id/i), { target: { value: 'mv-ab12cd34' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1990-01-01' } });
    fireEvent.change(screen.getByLabelText(/aadhaar \(demo\)/i), {
      target: { value: '012345678901' },
    });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    });
    expect(screen.getByText(/profile claimed and added to your account\./i)).toBeInTheDocument();
    expect(screen.getByText('Rohan Das')).toBeInTheDocument();
    expect(screen.getByText('MV-AB12CD34')).toBeInTheDocument();
    expect(screen.getByText('ACTIVE')).toBeInTheDocument();
    expect(screen.getByText('OWNER')).toBeInTheDocument();
    expect(screen.getByText('XXXX XXXX 8901')).toBeInTheDocument();
  });
});
