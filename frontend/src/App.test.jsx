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
        return Promise.resolve(jsonResponse(200, [{ id: 'claim-1', maskedName: 'R***a' }]));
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

  it('validates new profile inputs and displays server 409 duplicate error', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles' && init?.method === 'POST') {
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
    fireEvent.change(screen.getByLabelText(/demo aadhaar \(not verified\)/i), {
      target: { value: '123456789012' },
    });
    fireEvent.click(screen.getByRole('button', { name: /create profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'A profile with these details already exists',
      );
    });
  });

  it('shows a generic failure message when claiming a profile fails', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, [{ id: 'claim-1', maskedName: 'R***a' }]));
      }
      if (url === '/api/profiles/claim-1/claim' && init?.method === 'POST') {
        return Promise.resolve(jsonResponse(404, { error: 'Profile not found' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/claim');

    await waitFor(() => {
      expect(screen.getByText('R***a')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1990-01-01' } });
    fireEvent.click(screen.getByRole('button', { name: /claim profile/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        /unable to claim this profile\. please check the date of birth and try again\./i,
      );
    });
  });
});
