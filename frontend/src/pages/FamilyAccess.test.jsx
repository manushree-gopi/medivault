import { afterEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from '../context/AuthContext.jsx';
import { ProfileProvider } from '../context/ProfileContext.jsx';
import { setTokens } from '../api.js';
import App from '../App.jsx';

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

describe('Family access UI', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('shows Family access for OWNER and GUARDIAN with default checkboxes, honest emergency notice, and shares access', async () => {
    setTokens('access-1', 'refresh-1');

    let grantsByProfile = {
      'prof-1': [
        {
          id: 'grant-owner-1',
          profileId: 'prof-1',
          mobileMasked: 'XXXXXX1111',
          role: 'OWNER',
          status: 'ACTIVE',
          canView: true,
          canDownload: true,
          canGenerateQr: true,
          grantedAt: '2026-12-20T09:00:00Z',
        },
      ],
      'prof-2': [
        {
          id: 'grant-owner-2',
          profileId: 'prof-2',
          mobileMasked: 'XXXXXX2222',
          role: 'OWNER',
          status: 'ACTIVE',
          canView: true,
          canDownload: true,
          canGenerateQr: true,
          grantedAt: '2026-12-20T09:00:00Z',
        },
      ],
    };
    const sharePayloads = [];

    const fetchMock = vi.fn((url, init) => {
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
              fullName: 'Aarav Rao',
              dob: '2022-04-10',
              gender: 'MALE',
              relation: 'Son',
              status: 'ACTIVE',
              role: 'GUARDIAN',
              aadhaarMasked: null,
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10' || url === '/api/profiles/prof-2/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/profiles/prof-1/access' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, grantsByProfile['prof-1']));
      }
      if (url === '/api/profiles/prof-2/access' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, grantsByProfile['prof-2']));
      }
      if (url === '/api/profiles/prof-1/access' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        sharePayloads.push(body);
        const created = {
          id: 'grant-new-1',
          profileId: 'prof-1',
          mobileMasked: `XXXXXX${body.mobile.slice(-4)}`,
          role: 'FAMILY',
          status: 'PENDING',
          canView: body.canView,
          canDownload: body.canDownload,
          canGenerateQr: body.canGenerateQr,
          grantedAt: '2026-12-31T10:00:00Z',
        };
        grantsByProfile = {
          ...grantsByProfile,
          'prof-1': [...grantsByProfile['prof-1'], created],
        };
        return Promise.resolve(jsonResponse(201, created));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const accessSection = await screen.findByRole('region', { name: /family access/i });
    const shareForm = within(accessSection).getByRole('form', { name: /share access/i });

    expect(within(shareForm).getByLabelText(/^view$/i)).toBeChecked();
    expect(within(shareForm).getByLabelText(/^download$/i)).not.toBeChecked();
    expect(within(shareForm).getByLabelText(/^emergency qr$/i)).not.toBeChecked();
    expect(
      within(shareForm).getByText(
        /download and emergency qr permissions are saved.*not available yet.*emergencies/i,
      ),
    ).toBeInTheDocument();

    // Client-side 10-digit validation blocks invalid mobile before calling POST.
    fireEvent.change(within(shareForm).getByLabelText(/mobile number/i), {
      target: { value: '12345' },
    });
    fireEvent.click(within(shareForm).getByRole('button', { name: /share access/i }));
    expect(await within(shareForm).findByText(/must be exactly 10 digits/i)).toBeInTheDocument();
    expect(sharePayloads).toHaveLength(0);

    fireEvent.change(within(shareForm).getByLabelText(/mobile number/i), {
      target: { value: '9876543211' },
    });
    fireEvent.click(within(shareForm).getByLabelText(/^emergency qr$/i));
    fireEvent.click(within(shareForm).getByRole('button', { name: /share access/i }));

    expect(await within(accessSection).findByText('XXXXXX3211')).toBeInTheDocument();
    expect(sharePayloads).toEqual([
      {
        mobile: '9876543211',
        canView: true,
        canDownload: false,
        canGenerateQr: true,
      },
    ]);

    // Form resets back to defaults after sharing.
    expect(within(shareForm).getByLabelText(/mobile number/i)).toHaveValue('');
    expect(within(shareForm).getByLabelText(/^view$/i)).toBeChecked();
    expect(within(shareForm).getByLabelText(/^download$/i)).not.toBeChecked();
    expect(within(shareForm).getByLabelText(/^emergency qr$/i)).not.toBeChecked();

    // Switch to GUARDIAN profile: Family access section stays visible and Aadhaar "Not added" remains for GUARDIAN.
    fireEvent.change(screen.getByLabelText(/active profile/i), { target: { value: 'prof-2' } });
    const guardianSection = await screen.findByRole('region', { name: /family access/i });
    expect(await within(guardianSection).findByText('XXXXXX2222')).toBeInTheDocument();

    const aaravCard = screen.getByRole('article', { name: 'Aarav Rao' });
    expect(within(aaravCard).getByText('Masked Aadhaar')).toBeInTheDocument();
    expect(within(aaravCard).getByText('Not added')).toBeInTheDocument();

    const footer = screen.getByRole('contentinfo');
    expect(footer).toHaveTextContent(
      /^Demo environment · Fictional data only · Not medical advice$/,
    );
  });

  it('keeps OWNER row read-only, updates permissions on non-OWNER rows, and Cancels or Revokes with in-page confirm', async () => {
    setTokens('access-1', 'refresh-1');
    const confirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true);
    const alertSpy = vi.spyOn(window, 'alert').mockImplementation(() => {});

    let grants = [
      {
        id: 'grant-owner',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX1111',
        role: 'OWNER',
        status: 'ACTIVE',
        canView: true,
        canDownload: true,
        canGenerateQr: true,
        grantedAt: '2026-12-20T09:00:00Z',
      },
      {
        id: 'grant-pending',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX2222',
        role: 'FAMILY',
        status: 'PENDING',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        grantedAt: '2026-12-21T09:00:00Z',
      },
      {
        id: 'grant-active',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX3333',
        role: 'FAMILY',
        status: 'ACTIVE',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        grantedAt: '2026-12-22T09:00:00Z',
      },
    ];
    const patchPayloads = [];
    const deletedIds = [];

    const fetchMock = vi.fn((url, init) => {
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
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/profiles/prof-1/access' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, grants));
      }
      if (url === '/api/profiles/prof-1/access/grant-active' && init?.method === 'PATCH') {
        const body = JSON.parse(init.body);
        patchPayloads.push(body);
        grants = grants.map((g) => (g.id === 'grant-active' ? { ...g, ...body } : g));
        return Promise.resolve(jsonResponse(200, grants.find((g) => g.id === 'grant-active')));
      }
      if (url === '/api/profiles/prof-1/access/grant-pending' && init?.method === 'DELETE') {
        deletedIds.push('grant-pending');
        grants = grants.filter((g) => g.id !== 'grant-pending');
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      if (url === '/api/profiles/prof-1/access/grant-active' && init?.method === 'DELETE') {
        deletedIds.push('grant-active');
        grants = grants.filter((g) => g.id !== 'grant-active');
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const grantsList = await screen.findByRole('list', { name: /family access grants/i });
    const ownerRow = within(grantsList).getByText('XXXXXX1111').closest('li');
    const pendingRow = within(grantsList).getByText('XXXXXX2222').closest('li');
    const activeRow = within(grantsList).getByText('XXXXXX3333').closest('li');

    expect(within(ownerRow).getByText('OWNER')).toBeInTheDocument();
    expect(within(ownerRow).getByText('ACTIVE')).toBeInTheDocument();
    expect(within(ownerRow).queryAllByRole('checkbox')).toHaveLength(0);
    expect(within(ownerRow).queryAllByRole('button')).toHaveLength(0);

    expect(within(pendingRow).getByText('PENDING')).toBeInTheDocument();
    expect(within(activeRow).getByText('ACTIVE')).toBeInTheDocument();

    // Update permissions on active row.
    fireEvent.click(within(activeRow).getByLabelText(/^download$/i));
    await waitFor(() => {
      expect(patchPayloads).toEqual([{ canView: true, canDownload: true, canGenerateQr: false }]);
    });
    expect(await screen.findByText('Permissions updated.')).toBeInTheDocument();
    expect(within(activeRow).getByLabelText(/^download$/i)).toBeChecked();

    // Cancel pending row with in-page confirm (first abort with Keep, then confirm).
    fireEvent.click(within(pendingRow).getByRole('button', { name: /^cancel$/i }));
    expect(within(pendingRow).getByText(/cancel this pending invite\?/i)).toBeInTheDocument();
    fireEvent.click(within(pendingRow).getByRole('button', { name: /^keep$/i }));
    expect(deletedIds).toHaveLength(0);

    fireEvent.click(within(pendingRow).getByRole('button', { name: /^cancel$/i }));
    fireEvent.click(within(pendingRow).getByRole('button', { name: /confirm cancel/i }));

    await waitFor(() => {
      expect(within(grantsList).queryByText('XXXXXX2222')).not.toBeInTheDocument();
    });
    expect(screen.getByText('Invite cancelled.')).toBeInTheDocument();

    // Revoke active row with in-page confirm.
    const activeRowRefreshed = within(grantsList).getByText('XXXXXX3333').closest('li');
    fireEvent.click(within(activeRowRefreshed).getByRole('button', { name: /^revoke$/i }));
    expect(
      within(activeRowRefreshed).getByText(/revoke access for this person\?/i),
    ).toBeInTheDocument();
    fireEvent.click(within(activeRowRefreshed).getByRole('button', { name: /confirm revoke/i }));

    await waitFor(() => {
      expect(within(grantsList).queryByText('XXXXXX3333')).not.toBeInTheDocument();
    });
    expect(screen.getByText('Access revoked.')).toBeInTheDocument();
    expect(deletedIds).toEqual(['grant-pending', 'grant-active']);
    expect(confirmSpy).not.toHaveBeenCalled();
    expect(alertSpy).not.toHaveBeenCalled();
  });

  it('shows pending invites even with no profiles, updates profile list without reload on Accept, and removes on Decline', async () => {
    setTokens('access-1', 'refresh-1');

    let profiles = [];
    let invites = [
      {
        id: 'inv-1',
        profileFullName: 'Meera Krishnan',
        canView: true,
        canDownload: false,
        canGenerateQr: true,
        grantedAt: '2026-12-30T10:00:00Z',
      },
      {
        id: 'inv-2',
        profileFullName: 'Raghav Menon',
        canView: false,
        canDownload: true,
        canGenerateQr: false,
        grantedAt: '2026-12-30T11:00:00Z',
      },
    ];

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, profiles));
      }
      if (url === '/api/profiles/claimable' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/access/invites') {
        return Promise.resolve(jsonResponse(200, invites));
      }
      if (url === '/api/access/invites/inv-2/decline' && init?.method === 'POST') {
        invites = invites.filter((item) => item.id !== 'inv-2');
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      if (url === '/api/access/invites/inv-1/accept' && init?.method === 'POST') {
        invites = invites.filter((item) => item.id !== 'inv-1');
        profiles = [
          {
            id: 'prof-shared-1',
            mvId: 'MV-8888XXXX',
            fullName: 'Meera Krishnan',
            dob: '1988-03-20',
            gender: 'FEMALE',
            relation: null,
            status: 'ACTIVE',
            role: 'FAMILY',
            aadhaarMasked: null,
          },
        ];
        return Promise.resolve(
          jsonResponse(200, {
            id: 'inv-1',
            profileId: 'prof-shared-1',
            mobileMasked: 'XXXXXX3211',
            role: 'FAMILY',
            status: 'ACTIVE',
            canView: true,
            canDownload: false,
            canGenerateQr: true,
            grantedAt: '2026-12-30T10:00:00Z',
          }),
        );
      }
      if (url === '/api/profiles/prof-shared-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    expect(await screen.findByText(/no profiles yet/i)).toBeInTheDocument();

    const invitesSection = screen.getByRole('region', { name: /pending invites/i });
    const meeraInvite = within(invitesSection).getByRole('article', { name: 'Meera Krishnan' });
    expect(within(meeraInvite).getByText('View')).toBeInTheDocument();
    expect(within(meeraInvite).getByText('Emergency QR')).toBeInTheDocument();
    expect(within(meeraInvite).queryByText('Download')).not.toBeInTheDocument();

    const raghavInvite = within(invitesSection).getByRole('article', { name: 'Raghav Menon' });
    expect(within(raghavInvite).getByText('Download')).toBeInTheDocument();
    expect(within(raghavInvite).queryByText('View')).not.toBeInTheDocument();

    // Decline inv-2.
    fireEvent.click(within(raghavInvite).getByRole('button', { name: /^decline$/i }));
    await waitFor(() => {
      expect(within(invitesSection).queryByRole('article', { name: 'Raghav Menon' })).not.toBeInTheDocument();
    });
    expect(within(invitesSection).getByText('Invite declined.')).toBeInTheDocument();

    // Accept inv-1: profiles list and header switcher update without reload.
    fireEvent.click(within(meeraInvite).getByRole('button', { name: /^accept$/i }));
    await waitFor(() => {
      expect(screen.getByLabelText(/active profile/i)).toHaveValue('prof-shared-1');
    });
    expect(
      within(invitesSection).queryByRole('article', { name: 'Meera Krishnan' }),
    ).not.toBeInTheDocument();
    expect(screen.getByRole('article', { name: 'Meera Krishnan' })).toBeInTheDocument();
    expect(within(invitesSection).getByText('Invite accepted.')).toBeInTheDocument();
    expect(screen.queryByText(/no profiles yet/i)).not.toBeInTheDocument();
  });

  it('hides share section and Aadhaar line for FAMILY/VIEWER and shows permission error when visits return 404', async () => {
    setTokens('access-1', 'refresh-1');

    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'prof-fam',
              mvId: 'MV-3333CCCC',
              fullName: 'Meera Krishnan',
              dob: '1988-03-20',
              gender: 'FEMALE',
              relation: null,
              status: 'ACTIVE',
              role: 'FAMILY',
              aadhaarMasked: null,
            },
            {
              id: 'prof-view',
              mvId: 'MV-4444DDDD',
              fullName: 'Raghav Menon',
              dob: '1985-07-12',
              gender: 'MALE',
              relation: null,
              status: 'ACTIVE',
              role: 'VIEWER',
              aadhaarMasked: null,
            },
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (
        url === '/api/profiles/prof-fam/visits?page=0&size=10' ||
        url === '/api/profiles/prof-view/visits?page=0&size=10'
      ) {
        return Promise.resolve(jsonResponse(404, { error: 'Visit not found' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const visitsSection = await screen.findByRole('region', { name: 'Visits' });
    expect(
      await within(visitsSection).findByText('You do not have permission to view visits.'),
    ).toBeInTheDocument();

    expect(screen.queryByRole('region', { name: /family access/i })).not.toBeInTheDocument();

    const meeraCard = screen.getByRole('article', { name: 'Meera Krishnan' });
    expect(within(meeraCard).queryByText('Masked Aadhaar')).not.toBeInTheDocument();
    expect(within(meeraCard).queryByText('Not added')).not.toBeInTheDocument();

    const raghavCard = screen.getByRole('article', { name: 'Raghav Menon' });
    expect(within(raghavCard).queryByText('Masked Aadhaar')).not.toBeInTheDocument();
    expect(within(raghavCard).queryByText('Not added')).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/active profile/i), { target: { value: 'prof-view' } });
    expect(
      await within(visitsSection).findByText('You do not have permission to view visits.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: /family access/i })).not.toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalledWith(
      '/api/profiles/prof-fam/access',
      expect.anything(),
    );
    expect(fetchMock).not.toHaveBeenCalledWith(
      '/api/profiles/prof-view/access',
      expect.anything(),
    );
  });

  it('shows clear messages for 400 (own mobile) and 409 (already shared) without logging mobiles or names', async () => {
    setTokens('access-1', 'refresh-1');
    const consoleLogSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
    const consoleInfoSpy = vi.spyOn(console, 'info').mockImplementation(() => {});
    const consoleWarnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});

    const fetchMock = vi.fn((url, init) => {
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
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/profiles/prof-1/access' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/access' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        if (body.mobile === '9876543210') {
          return Promise.resolve(
            jsonResponse(400, { error: 'Cannot share profile with your own mobile' }),
          );
        }
        return Promise.resolve(
          jsonResponse(409, { error: 'Account already has pending or active access to this profile' }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const accessSection = await screen.findByRole('region', { name: /family access/i });
    const mobileInput = within(accessSection).getByLabelText(/mobile number/i);
    const shareButton = within(accessSection).getByRole('button', { name: /share access/i });

    fireEvent.change(mobileInput, { target: { value: '9876543210' } });
    fireEvent.click(shareButton);

    await waitFor(() => {
      expect(within(accessSection).getByRole('alert')).toHaveTextContent(
        'You cannot share a profile with your own mobile number.',
      );
    });

    fireEvent.change(mobileInput, { target: { value: '9876543211' } });
    fireEvent.click(shareButton);

    await waitFor(() => {
      expect(within(accessSection).getByRole('alert')).toHaveTextContent(
        'This mobile number already has pending or active access to this profile.',
      );
    });

    expect(consoleLogSpy).not.toHaveBeenCalled();
    expect(consoleInfoSpy).not.toHaveBeenCalled();
    expect(consoleWarnSpy).not.toHaveBeenCalled();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it('shows small section errors when invites or grants fail to load while keeping the rest of /profiles working', async () => {
    setTokens('access-1', 'refresh-1');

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
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/access/invites') {
        return Promise.resolve(jsonResponse(500, { error: 'Server error' }));
      }
      if (url === '/api/profiles/prof-1/access') {
        return Promise.resolve(jsonResponse(500, { error: 'Server error' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const invitesSection = await screen.findByRole('region', { name: /pending invites/i });
    expect(
      await within(invitesSection).findByText('Unable to load pending invites right now.'),
    ).toBeInTheDocument();

    const accessSection = screen.getByRole('region', { name: /family access/i });
    expect(
      await within(accessSection).findByText('Unable to load family access right now.'),
    ).toBeInTheDocument();

    // Rest of /profiles still works normally.
    expect(screen.getByRole('article', { name: 'Asha Devi' })).toBeInTheDocument();
    expect(screen.getByText('No visits yet')).toBeInTheDocument();
    expect(screen.getByRole('contentinfo')).toHaveTextContent(
      /^Demo environment · Fictional data only · Not medical advice$/,
    );
  });

  it('sends sharedName and sharedRelation when provided, validates max length 100, resets fields, and keeps labels out of logs, storage, and URLs', async () => {
    setTokens('access-1', 'refresh-1');
    const consoleLogSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
    const consoleInfoSpy = vi.spyOn(console, 'info').mockImplementation(() => {});
    const consoleWarnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});

    let grants = [];
    const sharePayloads = [];

    const fetchMock = vi.fn((url, init) => {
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
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/profiles/prof-1/access' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, grants));
      }
      if (url === '/api/profiles/prof-1/access' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        sharePayloads.push(body);
        const created = {
          id: 'grant-labeled-1',
          profileId: 'prof-1',
          mobileMasked: `XXXXXX${body.mobile.slice(-4)}`,
          role: 'FAMILY',
          status: 'PENDING',
          canView: body.canView,
          canDownload: body.canDownload,
          canGenerateQr: body.canGenerateQr,
          sharedName: body.sharedName ?? null,
          sharedRelation: body.sharedRelation ?? null,
          grantedAt: '2026-12-31T10:00:00Z',
        };
        grants = [created];
        return Promise.resolve(jsonResponse(201, created));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const accessSection = await screen.findByRole('region', { name: /family access/i });
    const shareForm = within(accessSection).getByRole('form', { name: /share access/i });

    const nameInput = within(shareForm).getByLabelText(/^name$/i);
    const relationSelect = within(shareForm).getByLabelText(/^relation$/i);

    expect(nameInput).toHaveAttribute('maxlength', '100');
    expect(nameInput).toHaveValue('');
    expect(relationSelect).toHaveValue('');

    const optionData = Array.from(relationSelect.options).map((option) => ({
      value: option.value,
      label: option.textContent,
    }));
    expect(optionData).toEqual([
      { value: '', label: 'Select relation (optional)' },
      { value: 'FATHER', label: 'Father' },
      { value: 'MOTHER', label: 'Mother' },
      { value: 'SPOUSE', label: 'Spouse' },
      { value: 'SON', label: 'Son' },
      { value: 'DAUGHTER', label: 'Daughter' },
      { value: 'BROTHER', label: 'Brother' },
      { value: 'SISTER', label: 'Sister' },
      { value: 'OTHER', label: 'Other' },
    ]);

    // Rejects >100 characters without sending POST.
    fireEvent.change(within(shareForm).getByLabelText(/mobile number/i), {
      target: { value: '9876540301' },
    });
    fireEvent.change(nameInput, { target: { value: 'A'.repeat(101) } });
    fireEvent.click(within(shareForm).getByRole('button', { name: /share access/i }));
    expect(await within(shareForm).findByText(/at most 100 characters/i)).toBeInTheDocument();
    expect(sharePayloads).toHaveLength(0);

    fireEvent.change(nameInput, { target: { value: '  Venkatesan Raman  ' } });
    fireEvent.change(relationSelect, { target: { value: 'FATHER' } });
    fireEvent.click(within(shareForm).getByRole('button', { name: /share access/i }));

    expect(
      await within(accessSection).findByText('Venkatesan Raman · Father · XXXXXX0301'),
    ).toBeInTheDocument();
    expect(sharePayloads).toEqual([
      {
        mobile: '9876540301',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        sharedName: 'Venkatesan Raman',
        sharedRelation: 'FATHER',
      },
    ]);

    expect(nameInput).toHaveValue('');
    expect(relationSelect).toHaveValue('');
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(1);
    expect(window.sessionStorage.getItem('medivault_refresh_token')).toBe('refresh-1');
    expect(window.location.href).not.toContain('Venkatesan');
    expect(window.location.href).not.toContain('FATHER');
    expect(consoleLogSpy).not.toHaveBeenCalled();
    expect(consoleInfoSpy).not.toHaveBeenCalled();
    expect(consoleWarnSpy).not.toHaveBeenCalled();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it('omits sharedName and sharedRelation instead of sending empty strings when both share label fields are empty', async () => {
    setTokens('access-1', 'refresh-1');
    const sharePayloads = [];

    const fetchMock = vi.fn((url, init) => {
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
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/profiles/prof-1/access' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/access' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        sharePayloads.push(body);
        return Promise.resolve(
          jsonResponse(201, {
            id: 'grant-empty-1',
            profileId: 'prof-1',
            mobileMasked: 'XXXXXX0309',
            role: 'FAMILY',
            status: 'PENDING',
            canView: true,
            canDownload: false,
            canGenerateQr: false,
            sharedName: null,
            sharedRelation: null,
            grantedAt: '2026-12-31T10:00:00Z',
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const accessSection = await screen.findByRole('region', { name: /family access/i });
    const shareForm = within(accessSection).getByRole('form', { name: /share access/i });

    fireEvent.change(within(shareForm).getByLabelText(/mobile number/i), {
      target: { value: '9876540309' },
    });
    fireEvent.change(within(shareForm).getByLabelText(/^name$/i), {
      target: { value: '   ' },
    });
    fireEvent.change(within(shareForm).getByLabelText(/^relation$/i), {
      target: { value: '' },
    });
    fireEvent.click(within(shareForm).getByRole('button', { name: /share access/i }));

    expect(await within(accessSection).findByText('Invite sent.')).toBeInTheDocument();
    expect(sharePayloads).toEqual([
      {
        mobile: '9876540309',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
      },
    ]);
    expect(Object.hasOwn(sharePayloads[0], 'sharedName')).toBe(false);
    expect(Object.hasOwn(sharePayloads[0], 'sharedRelation')).toBe(false);
  });

  it('shows full grant label lines for both, only one, neither, and wraps long names without spaces on phone widths', async () => {
    setTokens('access-1', 'refresh-1');
    const longUnbrokenName = 'V'.repeat(100);

    const grants = [
      {
        id: 'grant-both',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX0301',
        role: 'FAMILY',
        status: 'ACTIVE',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        sharedName: 'Venkatesan Raman',
        sharedRelation: 'FATHER',
        grantedAt: '2026-12-31T09:00:00Z',
      },
      {
        id: 'grant-name-only',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX0302',
        role: 'FAMILY',
        status: 'ACTIVE',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        sharedName: 'Kavya Sharma',
        sharedRelation: null,
        grantedAt: '2026-12-31T09:01:00Z',
      },
      {
        id: 'grant-relation-only',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX0303',
        role: 'FAMILY',
        status: 'PENDING',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        sharedName: null,
        sharedRelation: 'MOTHER',
        grantedAt: '2026-12-31T09:02:00Z',
      },
      {
        id: 'grant-neither',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX0304',
        role: 'OWNER',
        status: 'ACTIVE',
        canView: true,
        canDownload: true,
        canGenerateQr: true,
        sharedName: null,
        sharedRelation: null,
        grantedAt: '2026-12-31T09:03:00Z',
      },
      {
        id: 'grant-long-name',
        profileId: 'prof-1',
        mobileMasked: 'XXXXXX0305',
        role: 'FAMILY',
        status: 'ACTIVE',
        canView: true,
        canDownload: false,
        canGenerateQr: false,
        sharedName: longUnbrokenName,
        sharedRelation: 'SISTER',
        grantedAt: '2026-12-31T09:04:00Z',
      },
    ];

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
          ]),
        );
      }
      if (url === '/api/profiles/claimable' || url === '/api/access/invites' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/profiles/prof-1/access') {
        return Promise.resolve(jsonResponse(200, grants));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const grantsList = await screen.findByRole('list', { name: /family access grants/i });

    const bothLabel = within(grantsList).getByText('Venkatesan Raman · Father · XXXXXX0301');
    expect(bothLabel).toHaveTextContent(/^Venkatesan Raman · Father · XXXXXX0301$/);

    const nameOnlyLabel = within(grantsList).getByText('Kavya Sharma · XXXXXX0302');
    expect(nameOnlyLabel).toHaveTextContent(/^Kavya Sharma · XXXXXX0302$/);

    const relationOnlyLabel = within(grantsList).getByText('Mother · XXXXXX0303');
    expect(relationOnlyLabel).toHaveTextContent(/^Mother · XXXXXX0303$/);

    const neitherLabel = within(grantsList).getByText('XXXXXX0304');
    expect(neitherLabel).toHaveTextContent(/^XXXXXX0304$/);
    expect(within(neitherLabel.closest('li')).queryByText(/·/)).not.toBeInTheDocument();

    const longLabel = within(grantsList).getByText(`${longUnbrokenName} · Sister · XXXXXX0305`);
    expect(longLabel).toHaveTextContent(new RegExp(`^${longUnbrokenName} · Sister · XXXXXX0305$`));
    expect(longLabel).toHaveClass('min-w-0', 'max-w-full', 'wrap-anywhere');
    expect(longLabel.parentElement).toHaveClass('min-w-0', 'max-w-full', 'flex-wrap');
    expect(longLabel.closest('li')).toHaveClass('min-w-0');
  });

  it('does not display share labels in pending invites even if present in invite data', async () => {
    setTokens('access-1', 'refresh-1');

    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/claimable' || url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/access/invites') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'inv-label-check',
              profileFullName: 'Meera Krishnan',
              canView: true,
              canDownload: false,
              canGenerateQr: false,
              sharedName: 'Private Sharer Nickname',
              sharedRelation: 'FATHER',
              grantedAt: '2026-12-30T10:00:00Z',
            },
          ]),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const invitesSection = await screen.findByRole('region', { name: /pending invites/i });
    const inviteCard = await within(invitesSection).findByRole('article', {
      name: 'Meera Krishnan',
    });
    expect(within(inviteCard).getByText('View')).toBeInTheDocument();
    expect(within(inviteCard).queryByText(/Private Sharer Nickname/i)).not.toBeInTheDocument();
    expect(within(inviteCard).queryByText(/Father/i)).not.toBeInTheDocument();
    expect(invitesSection).not.toHaveTextContent(/Private Sharer Nickname/i);
    expect(invitesSection).not.toHaveTextContent(/Father/i);
  });
});
