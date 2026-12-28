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

describe('Hospital and admin screens', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it.each(['/hospitals', '/hospitals/h-1', '/admin/hospitals'])(
    'redirects %s to /login when unauthenticated',
    async (route) => {
      renderAtRoute(route);

      await waitFor(() => {
        expect(screen.getByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();
      });
    },
  );

  it('shows Patient and Hospital links in header without linking /admin/hospitals, lists hospitals, and registers a hospital', async () => {
    setTokens('access-1', 'refresh-1');
    let hospitals = [
      {
        id: 'h-1',
        name: 'City Care Hospital',
        registrationNumber: 'REG-1001',
        city: 'Bengaluru',
        status: 'PENDING',
        role: 'HOSPITAL_ADMIN',
        createdAt: '2026-12-20T09:00:00Z',
      },
      {
        id: 'h-2',
        name: 'Metro Clinic',
        registrationNumber: 'REG-2002',
        city: 'Pune',
        status: 'ACTIVE',
        role: 'DOCTOR',
        createdAt: '2026-12-18T09:00:00Z',
      },
      {
        id: 'h-3',
        name: 'Old Trust Clinic',
        registrationNumber: 'REG-3003',
        city: 'Jaipur',
        status: 'REJECTED',
        role: 'HOSPITAL_ADMIN',
        createdAt: '2026-12-15T09:00:00Z',
      },
    ];

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, hospitals));
      }
      if (url === '/api/hospitals' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        hospitals = [
          ...hospitals,
          {
            id: 'h-4',
            name: body.name,
            registrationNumber: body.registrationNumber,
            city: body.city,
            status: 'PENDING',
            role: 'HOSPITAL_ADMIN',
            createdAt: '2026-12-24T10:00:00Z',
          },
        ];
        return Promise.resolve(
          jsonResponse(201, {
            id: 'h-4',
            name: body.name,
            registrationNumber: body.registrationNumber,
            city: body.city,
            status: 'PENDING',
            createdAt: '2026-12-24T10:00:00Z',
            decidedAt: null,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals');

    const nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(within(nav).getByRole('link', { name: 'Patient' })).toHaveAttribute('href', '/profiles');
    expect(within(nav).getByRole('link', { name: 'Hospital' })).toHaveAttribute('href', '/hospitals');
    expect(screen.queryByRole('link', { name: /admin/i })).not.toBeInTheDocument();

    const cityCard = await screen.findByRole('article', { name: 'City Care Hospital' });
    expect(within(cityCard).getByText('Bengaluru')).toBeInTheDocument();
    expect(within(cityCard).getByText('HOSPITAL_ADMIN')).toBeInTheDocument();
    expect(within(cityCard).getByText('PENDING')).toBeInTheDocument();
    expect(within(cityCard).getByText('Waiting for approval')).toBeInTheDocument();

    const metroCard = screen.getByRole('article', { name: 'Metro Clinic' });
    expect(within(metroCard).getByText('ACTIVE')).toBeInTheDocument();
    expect(within(metroCard).getByText('DOCTOR')).toBeInTheDocument();
    expect(within(metroCard).queryByText('Waiting for approval')).not.toBeInTheDocument();

    const rejectedCard = screen.getByRole('article', { name: 'Old Trust Clinic' });
    expect(within(rejectedCard).getByText('REJECTED')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/hospital name/i), {
      target: { value: 'Sunrise Hospital' },
    });
    fireEvent.change(screen.getByLabelText(/registration number \(not verified\)/i), {
      target: { value: 'REG-9090' },
    });
    fireEvent.change(screen.getByLabelText(/^city$/i), {
      target: { value: 'Chennai' },
    });
    fireEvent.change(screen.getByLabelText(/my name/i), {
      target: { value: 'Dr. Kavya' },
    });
    fireEvent.click(screen.getByRole('button', { name: /register hospital/i }));

    const sunriseCard = await screen.findByRole('article', { name: 'Sunrise Hospital' });
    expect(within(sunriseCard).getByText('Chennai')).toBeInTheDocument();
    expect(within(sunriseCard).getByText('PENDING')).toBeInTheDocument();
    expect(within(sunriseCard).getByText('Waiting for approval')).toBeInTheDocument();
    expect(screen.getByLabelText(/hospital name/i)).toHaveValue('');
    expect(screen.getByLabelText(/registration number \(not verified\)/i)).toHaveValue('');
  });

  it('shows Hospital not found when the hospital is not in the mine list', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/missing-id');

    expect(await screen.findByRole('heading', { name: /hospital not found/i })).toBeInTheDocument();
  });

  it('hides the Add patient and Staff tabs for a DOCTOR', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'h-doc',
              name: 'Metro Clinic',
              registrationNumber: 'REG-2002',
              city: 'Pune',
              status: 'ACTIVE',
              role: 'DOCTOR',
              createdAt: '2026-12-18T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-doc/patients?page=0&size=10') {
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

    renderAtRoute('/hospitals/h-doc');

    expect(await screen.findByRole('tab', { name: 'Patients' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: 'Add patient' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: 'Staff' })).not.toBeInTheDocument();
  });

  it('hides the Staff tab for FRONT_DESK and hides Add patient when hospital is PENDING', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'h-fd',
              name: 'Active Desk Hospital',
              registrationNumber: 'REG-1',
              city: 'Pune',
              status: 'ACTIVE',
              role: 'FRONT_DESK',
              createdAt: '2026-12-18T09:00:00Z',
            },
            {
              id: 'h-pend',
              name: 'Pending Desk Hospital',
              registrationNumber: 'REG-2',
              city: 'Pune',
              status: 'PENDING',
              role: 'FRONT_DESK',
              createdAt: '2026-12-18T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-fd/patients?page=0&size=10') {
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

    const firstView = renderAtRoute('/hospitals/h-fd');
    expect(await screen.findByRole('tab', { name: 'Patients' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Add patient' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: 'Staff' })).not.toBeInTheDocument();

    firstView.unmount();
    renderAtRoute('/hospitals/h-pend');
    expect(await screen.findByRole('tab', { name: 'Patients' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: 'Add patient' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: 'Staff' })).not.toBeInTheDocument();
  });

  it('validates Aadhaar starting with 0, handles 409 and 400, shows MV-ID card and clears form on create', async () => {
    setTokens('access-1', 'refresh-1');
    const consoleLogSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
    const consoleInfoSpy = vi.spyOn(console, 'info').mockImplementation(() => {});
    const consoleWarnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    const writeTextMock = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: writeTextMock },
      configurable: true,
    });

    const postPayloads = [];
    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'h-1',
              name: 'City Care Hospital',
              registrationNumber: 'REG-1001',
              city: 'Bengaluru',
              status: 'ACTIVE',
              role: 'FRONT_DESK',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients?page=0&size=10') {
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
      if (url === '/api/hospitals/h-1/patients' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        postPayloads.push(body);
        if (body.fullName === 'Duplicate Patient') {
          return Promise.resolve(jsonResponse(409, { error: 'Duplicate record details' }));
        }
        if (body.fullName === 'Bad Input Patient') {
          return Promise.resolve(
            jsonResponse(400, { error: 'Use a demo Aadhaar number that starts with 0' }),
          );
        }
        return Promise.resolve(
          jsonResponse(201, {
            id: 'p-10',
            mvId: 'MV-7788AABB',
            fullName: body.fullName,
            dob: body.dob,
            gender: body.gender,
            status: 'UNCLAIMED',
            aadhaarMasked: 'XXXX XXXX 9012',
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1');

    fireEvent.click(await screen.findByRole('tab', { name: 'Add patient' }));

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Priya Nair' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1992-03-14' } });
    fireEvent.change(screen.getByLabelText(/gender/i), { target: { value: 'FEMALE' } });
    fireEvent.change(screen.getByLabelText(/^mobile$/i), { target: { value: '9876543210' } });
    fireEvent.change(screen.getByLabelText(/demo aadhaar \(not verified\)/i), {
      target: { value: '123456789012' },
    });
    fireEvent.click(screen.getByRole('button', { name: /add patient/i }));

    expect(await screen.findByText(/must be exactly 12 digits and start with 0/i)).toBeInTheDocument();
    expect(postPayloads).toHaveLength(0);

    fireEvent.change(screen.getByLabelText(/demo aadhaar \(not verified\)/i), {
      target: { value: '012345678912' },
    });
    fireEvent.change(screen.getByLabelText(/full name/i), {
      target: { value: 'Duplicate Patient' },
    });
    fireEvent.click(screen.getByRole('button', { name: /add patient/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/^A matching profile already exists$/);
    });

    fireEvent.change(screen.getByLabelText(/full name/i), {
      target: { value: 'Bad Input Patient' },
    });
    fireEvent.click(screen.getByRole('button', { name: /add patient/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'Use a demo Aadhaar number that starts with 0',
      );
    });

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Priya Nair' } });
    fireEvent.click(screen.getByRole('button', { name: /add patient/i }));

    const card = await screen.findByRole('region', { name: /created patient mv-id/i });
    expect(within(card).getByText('MV-7788AABB')).toBeInTheDocument();
    expect(within(card).getByText('Priya Nair')).toBeInTheDocument();
    expect(
      within(card).getByText(
        'Give this MV-ID to the patient. They claim it in the app with the same mobile number.',
      ),
    ).toBeInTheDocument();

    fireEvent.click(within(card).getByRole('button', { name: /copy mv-id/i }));
    await waitFor(() => {
      expect(writeTextMock).toHaveBeenCalledWith('MV-7788AABB');
    });

    expect(screen.getByLabelText(/full name/i)).toHaveValue('');
    expect(screen.getByLabelText(/date of birth/i)).toHaveValue('');
    expect(screen.getByLabelText(/gender/i)).toHaveValue('');
    expect(screen.getByLabelText(/^mobile$/i)).toHaveValue('');
    expect(screen.getByLabelText(/demo aadhaar \(not verified\)/i)).toHaveValue('');

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(1);
    expect(consoleLogSpy).not.toHaveBeenCalled();
    expect(consoleInfoSpy).not.toHaveBeenCalled();
    expect(consoleWarnSpy).not.toHaveBeenCalled();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it('pages the hospital patients list with page size 10 and Next/Previous buttons', async () => {
    setTokens('access-1', 'refresh-1');
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'h-1',
              name: 'City Care Hospital',
              registrationNumber: 'REG-1001',
              city: 'Bengaluru',
              status: 'ACTIVE',
              role: 'FRONT_DESK',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                mvId: 'MV-PAGE0001',
                fullName: 'Asha Devi',
                status: 'UNCLAIMED',
                linkedAt: '2026-12-24T05:30:00Z',
              },
            ],
            page: 0,
            size: 10,
            totalElements: 12,
            totalPages: 2,
          }),
        );
      }
      if (url === '/api/hospitals/h-1/patients?page=1&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                mvId: 'MV-PAGE0011',
                fullName: 'Rohan Das',
                status: 'ACTIVE',
                linkedAt: '2026-12-23T05:30:00Z',
              },
            ],
            page: 1,
            size: 10,
            totalElements: 12,
            totalPages: 2,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1');

    expect(await screen.findByText('MV-PAGE0001')).toBeInTheDocument();
    expect(screen.getByText('Asha Devi')).toBeInTheDocument();
    expect(screen.getByText('UNCLAIMED')).toBeInTheDocument();
    expect(screen.getByText('24 Dec 2026')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();

    const prevButton = screen.getByRole('button', { name: /previous/i });
    const nextButton = screen.getByRole('button', { name: /next/i });
    expect(prevButton).toBeDisabled();
    expect(nextButton).toBeEnabled();

    fireEvent.click(nextButton);

    expect(await screen.findByText('MV-PAGE0011')).toBeInTheDocument();
    const tabPanel = screen.getByRole('tabpanel');
    expect(within(tabPanel).getByText('Rohan Das')).toBeInTheDocument();
    expect(within(tabPanel).getByText('ACTIVE')).toBeInTheDocument();
    expect(within(tabPanel).getByText('23 Dec 2026')).toBeInTheDocument();
    expect(within(tabPanel).getByText('Page 2 of 2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /previous/i })).toBeEnabled();
    expect(screen.getByRole('button', { name: /next/i })).toBeDisabled();

    fireEvent.click(screen.getByRole('button', { name: /previous/i }));
    expect(await screen.findByText('MV-PAGE0001')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();
  });

  it('manages staff for HOSPITAL_ADMIN with in-page confirm and last-admin friendly error', async () => {
    setTokens('access-1', 'refresh-1');
    const confirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true);
    const alertSpy = vi.spyOn(window, 'alert').mockImplementation(() => {});

    let staff = [
      {
        id: 's-admin',
        hospitalId: 'h-1',
        accountId: 'acc-1',
        fullName: 'Dr. Kavya',
        role: 'HOSPITAL_ADMIN',
        status: 'ACTIVE',
        mobileMasked: 'XXXXXX1111',
        createdAt: '2026-12-20T09:00:00Z',
        removedAt: null,
      },
    ];

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(
          jsonResponse(200, [
            {
              id: 'h-1',
              name: 'City Care Hospital',
              registrationNumber: 'REG-1001',
              city: 'Bengaluru',
              status: 'ACTIVE',
              role: 'HOSPITAL_ADMIN',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, { content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
        );
      }
      if (url === '/api/hospitals/h-1/staff' && (!init || !init.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse(200, staff));
      }
      if (url === '/api/hospitals/h-1/staff' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        const added = {
          id: 's-2',
          hospitalId: 'h-1',
          accountId: 'acc-2',
          fullName: body.fullName,
          role: body.role,
          status: 'ACTIVE',
          mobileMasked: `XXXXXX${body.mobile.slice(-4)}`,
          createdAt: '2026-12-24T09:00:00Z',
          removedAt: null,
        };
        staff = [...staff, added];
        return Promise.resolve(jsonResponse(201, added));
      }
      if (url === '/api/hospitals/h-1/staff/s-admin' && init?.method === 'DELETE') {
        return Promise.resolve(
          jsonResponse(409, { error: 'Hospital must keep at least one active admin' }),
        );
      }
      if (url === '/api/hospitals/h-1/staff/s-2' && init?.method === 'DELETE') {
        staff = staff.filter((item) => item.id !== 's-2');
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1');

    fireEvent.click(await screen.findByRole('tab', { name: 'Staff' }));
    expect(await screen.findByText('Dr. Kavya')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Remove' }));
    fireEvent.click(screen.getByRole('button', { name: /confirm remove/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/cannot remove the last hospital admin/i);
    });

    fireEvent.change(screen.getByLabelText(/^mobile$/i), { target: { value: '9988776655' } });
    fireEvent.change(screen.getByLabelText(/^name$/i), { target: { value: 'Nurse Meera' } });
    fireEvent.change(screen.getByLabelText(/^role$/i), { target: { value: 'NURSE' } });
    fireEvent.click(screen.getByRole('button', { name: /add staff/i }));

    expect(await screen.findByText('Nurse Meera')).toBeInTheDocument();

    const nurseRow = screen.getByText('Nurse Meera').closest('li');
    fireEvent.click(within(nurseRow).getByRole('button', { name: 'Remove' }));
    fireEvent.click(within(nurseRow).getByRole('button', { name: /confirm remove/i }));

    await waitFor(() => {
      expect(screen.queryByText('Nurse Meera')).not.toBeInTheDocument();
    });

    expect(confirmSpy).not.toHaveBeenCalled();
    expect(alertSpy).not.toHaveBeenCalled();
  });

  it('shows Not available on 404 and approves or rejects pending hospitals on /admin/hospitals', async () => {
    setTokens('access-1', 'refresh-1');
    let isSuperAdmin = false;
    let pending = [
      {
        id: 'h-1',
        name: 'Pending Care Hospital',
        registrationNumber: 'REG-5555',
        city: 'Kochi',
        status: 'PENDING',
        createdAt: '2026-12-24T09:00:00Z',
        decidedAt: null,
      },
      {
        id: 'h-2',
        name: 'Second Pending Clinic',
        registrationNumber: 'REG-6666',
        city: 'Surat',
        status: 'PENDING',
        createdAt: '2026-12-24T09:30:00Z',
        decidedAt: null,
      },
    ];

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/admin/hospitals?status=PENDING') {
        if (!isSuperAdmin) {
          return Promise.resolve(jsonResponse(404, { error: 'Hospital not found' }));
        }
        return Promise.resolve(jsonResponse(200, pending));
      }
      if (url === '/api/admin/hospitals/h-1/approve' && init?.method === 'POST') {
        pending = pending.filter((item) => item.id !== 'h-1');
        return Promise.resolve(
          jsonResponse(200, {
            id: 'h-1',
            name: 'Pending Care Hospital',
            registrationNumber: 'REG-5555',
            city: 'Kochi',
            status: 'ACTIVE',
            createdAt: '2026-12-24T09:00:00Z',
            decidedAt: '2026-12-24T10:00:00Z',
          }),
        );
      }
      if (url === '/api/admin/hospitals/h-2/reject' && init?.method === 'POST') {
        pending = pending.filter((item) => item.id !== 'h-2');
        return Promise.resolve(
          jsonResponse(200, {
            id: 'h-2',
            name: 'Second Pending Clinic',
            registrationNumber: 'REG-6666',
            city: 'Surat',
            status: 'REJECTED',
            createdAt: '2026-12-24T09:30:00Z',
            decidedAt: '2026-12-24T10:05:00Z',
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    const firstView = renderAtRoute('/admin/hospitals');
    expect(await screen.findByText('Not available')).toBeInTheDocument();

    firstView.unmount();
    isSuperAdmin = true;
    renderAtRoute('/admin/hospitals');

    const card = await screen.findByRole('article', { name: 'Pending Care Hospital' });
    expect(within(card).getByText('Kochi')).toBeInTheDocument();
    fireEvent.click(within(card).getByRole('button', { name: 'Approve' }));

    await waitFor(() => {
      expect(screen.getByText('Hospital approved.')).toBeInTheDocument();
    });

    const secondCard = await screen.findByRole('article', { name: 'Second Pending Clinic' });
    fireEvent.click(within(secondCard).getByRole('button', { name: 'Reject' }));

    await waitFor(() => {
      expect(screen.getByText('Hospital rejected.')).toBeInTheDocument();
    });
    expect(screen.getByText(/no pending hospitals to review/i)).toBeInTheDocument();
  });
});
