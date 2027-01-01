import { afterEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from '../context/AuthContext.jsx';
import { ProfileProvider } from '../context/ProfileContext.jsx';
import { setTokens } from '../api.js';
import App from '../App.jsx';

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
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();
    expect(await within(nav).findByRole('link', { name: 'Hospital' })).toHaveAttribute(
      'href',
      '/hospitals',
    );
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

    const aadhaarInput = screen.getByLabelText(/demo aadhaar \(not verified\)/i);
    expect(aadhaarInput).toHaveAttribute('placeholder', '12 digits starting with 0');
    expect(aadhaarInput.getAttribute('placeholder')).not.toMatch(/optional/i);

    fireEvent.change(screen.getByLabelText(/full name/i), { target: { value: 'Priya Nair' } });
    fireEvent.change(screen.getByLabelText(/date of birth/i), { target: { value: '1992-03-14' } });
    fireEvent.change(screen.getByLabelText(/gender/i), { target: { value: 'FEMALE' } });
    fireEvent.change(screen.getByLabelText(/^mobile$/i), { target: { value: '9876543210' } });
    fireEvent.click(screen.getByRole('button', { name: /add patient/i }));

    expect(await screen.findByText('Demo Aadhaar is required.')).toBeInTheDocument();
    expect(postPayloads).toHaveLength(0);

    fireEvent.change(aadhaarInput, { target: { value: '   ' } });
    fireEvent.click(screen.getByRole('button', { name: /add patient/i }));

    expect(await screen.findByText('Demo Aadhaar is required.')).toBeInTheDocument();
    expect(postPayloads).toHaveLength(0);

    fireEvent.change(aadhaarInput, {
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

  it('shows the Hospital header link to staff only after /api/hospitals/mine finishes loading', async () => {
    setTokens('access-1', 'refresh-1');
    const hospitalsDeferred = deferred();

    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles' || url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return hospitalsDeferred.promise;
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    const nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(within(nav).getByRole('link', { name: 'Patient' })).toHaveAttribute('href', '/profiles');
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();

    hospitalsDeferred.resolve(
      jsonResponse(200, [
        {
          id: 'h-1',
          name: 'City Care Hospital',
          registrationNumber: 'REG-1001',
          city: 'Bengaluru',
          status: 'ACTIVE',
          role: 'DOCTOR',
          createdAt: '2026-12-20T09:00:00Z',
        },
      ]),
    );

    expect(await within(nav).findByRole('link', { name: 'Hospital' })).toHaveAttribute(
      'href',
      '/hospitals',
    );
  });

  it('hides the Hospital header link for non-staff and lets them reach the register form from /profiles and directly', async () => {
    setTokens('access-1', 'refresh-1');

    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles' || url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, []));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    const firstView = renderAtRoute('/profiles');

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith('/api/hospitals/mine', expect.anything());
    });

    const nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(within(nav).getByRole('link', { name: 'Patient' })).toHaveAttribute('href', '/profiles');
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();

    const registerLink = screen.getByRole('link', { name: /register your hospital/i });
    expect(registerLink).toHaveAttribute('href', '/hospitals');
    fireEvent.click(registerLink);

    expect(await screen.findByRole('heading', { name: /^hospitals$/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /register hospital/i })).toBeInTheDocument();
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();

    firstView.unmount();

    renderAtRoute('/hospitals');
    expect(await screen.findByRole('heading', { name: /^hospitals$/i })).toBeInTheDocument();
    expect(await screen.findByText(/no hospitals yet/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /register hospital/i })).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: /main navigation/i })).queryByRole('link', {
        name: 'Hospital',
      }),
    ).not.toBeInTheDocument();
  });

  it('shows the Hospital header link without a page reload after registering a hospital', async () => {
    setTokens('access-1', 'refresh-1');
    let hospitals = [];

    const fetchMock = vi.fn((url, init) => {
      if (url === '/api/profiles' || url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(200, hospitals));
      }
      if (url === '/api/hospitals' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        const created = {
          id: 'h-new',
          name: body.name,
          registrationNumber: body.registrationNumber,
          city: body.city,
          status: 'PENDING',
          role: 'HOSPITAL_ADMIN',
          createdAt: '2026-12-30T10:00:00Z',
        };
        hospitals = [created];
        return Promise.resolve(jsonResponse(201, created));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const registerLink = await screen.findByRole('link', { name: /register your hospital/i });
    const nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();

    fireEvent.click(registerLink);

    expect(await screen.findByRole('button', { name: /register hospital/i })).toBeInTheDocument();
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/hospital name/i), {
      target: { value: 'Community Health' },
    });
    fireEvent.change(screen.getByLabelText(/registration number \(not verified\)/i), {
      target: { value: 'REG-7070' },
    });
    fireEvent.change(screen.getByLabelText(/^city$/i), {
      target: { value: 'Hyderabad' },
    });
    fireEvent.change(screen.getByLabelText(/my name/i), {
      target: { value: 'Dr. Arjun' },
    });
    fireEvent.click(screen.getByRole('button', { name: /register hospital/i }));

    expect(await within(nav).findByRole('link', { name: 'Hospital' })).toHaveAttribute(
      'href',
      '/hospitals',
    );
    expect(await screen.findByRole('article', { name: 'Community Health' })).toBeInTheDocument();
  });

  it('keeps the Hospital header link hidden and does not break the page when /api/hospitals/mine fails', async () => {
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
      if (url === '/api/hospitals/mine') {
        return Promise.resolve(jsonResponse(500, { error: 'Internal server error' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    expect(await screen.findByRole('article', { name: 'Asha Devi' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /register your hospital/i })).toBeInTheDocument();
    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith('/api/hospitals/mine', expect.anything());
    });

    const nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(within(nav).getByRole('link', { name: 'Patient' })).toHaveAttribute('href', '/profiles');
    expect(within(nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();
  });

  it('does not reuse cached hospital data from the first user after logout and login as a second user', async () => {
    setTokens('access-user-1', 'refresh-user-1');
    const user2HospitalsDeferred = deferred();
    const hospitalRequests = [];

    const fetchMock = vi.fn((url, init) => {
      const authHeader = init?.headers?.get('Authorization');

      if (url === '/api/profiles' || url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/hospitals/mine') {
        hospitalRequests.push(authHeader);
        if (authHeader === 'Bearer access-user-1') {
          return Promise.resolve(
            jsonResponse(200, [
              {
                id: 'h-1',
                name: 'City Care Hospital',
                registrationNumber: 'REG-1001',
                city: 'Bengaluru',
                status: 'ACTIVE',
                role: 'DOCTOR',
                createdAt: '2026-12-20T09:00:00Z',
              },
            ]),
          );
        }
        if (authHeader === 'Bearer access-user-2') {
          return user2HospitalsDeferred.promise;
        }
      }
      if (url === '/api/auth/logout') {
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      if (url === '/api/auth/otp/request') {
        return Promise.resolve(
          jsonResponse(200, {
            message: 'OTP sent',
            expiresInSeconds: 300,
            demoOtp: '123456',
          }),
        );
      }
      if (url === '/api/auth/otp/verify') {
        return Promise.resolve(
          jsonResponse(200, {
            accessToken: 'access-user-2',
            refreshToken: 'refresh-user-2',
            expiresInSeconds: 900,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(await within(nav).findByRole('link', { name: 'Hospital' })).toHaveAttribute(
      'href',
      '/hospitals',
    );

    fireEvent.click(screen.getByRole('button', { name: /logout/i }));

    expect(await screen.findByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/mobile number/i), {
      target: { value: '9876543211' },
    });
    fireEvent.click(screen.getByRole('button', { name: /send otp/i }));

    await waitFor(() => {
      expect(screen.getByLabelText(/^otp$/i)).toBeInTheDocument();
    });
    fireEvent.change(screen.getByLabelText(/^otp$/i), {
      target: { value: '123456' },
    });
    fireEvent.click(screen.getByRole('button', { name: /verify otp/i }));

    expect(await screen.findByRole('heading', { name: /my profiles/i })).toBeInTheDocument();
    const user2Nav = screen.getByRole('navigation', { name: /main navigation/i });
    expect(within(user2Nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();

    await waitFor(() => {
      expect(hospitalRequests).toEqual(['Bearer access-user-1', 'Bearer access-user-2']);
    });

    user2HospitalsDeferred.resolve(jsonResponse(200, []));
    await waitFor(() => {
      expect(screen.getByRole('link', { name: /register your hospital/i })).toBeInTheDocument();
    });
    expect(within(user2Nav).queryByRole('link', { name: 'Hospital' })).not.toBeInTheDocument();
  });

  it('shows the specialization dropdown only for DOCTOR, makes it optional, and displays it on the staff list', async () => {
    setTokens('access-1', 'refresh-1');
    const postPayloads = [];
    let staff = [
      {
        id: 's-admin',
        hospitalId: 'h-1',
        accountId: 'acc-1',
        fullName: 'Meenakshi Admin',
        role: 'HOSPITAL_ADMIN',
        specialization: null,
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
        postPayloads.push(body);
        const added = {
          id: `s-${staff.length + 1}`,
          hospitalId: 'h-1',
          accountId: `acc-${staff.length + 1}`,
          fullName: body.fullName,
          role: body.role,
          specialization: body.specialization ?? null,
          status: 'ACTIVE',
          mobileMasked: `XXXXXX${body.mobile.slice(-4)}`,
          createdAt: '2026-12-24T09:00:00Z',
          removedAt: null,
        };
        staff = [...staff, added];
        return Promise.resolve(jsonResponse(201, added));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1');

    fireEvent.click(await screen.findByRole('tab', { name: 'Staff' }));
    expect(await screen.findByText('Meenakshi Admin')).toBeInTheDocument();

    const roleSelect = screen.getByLabelText(/^role$/i);
    expect(screen.queryByLabelText(/specialization/i)).not.toBeInTheDocument();

    for (const nonDoctorRole of ['FRONT_DESK', 'NURSE', 'LAB_TECH', 'HOSPITAL_ADMIN']) {
      fireEvent.change(roleSelect, { target: { value: nonDoctorRole } });
      expect(screen.queryByLabelText(/specialization/i)).not.toBeInTheDocument();
    }

    fireEvent.change(roleSelect, { target: { value: 'DOCTOR' } });
    const specSelect = screen.getByLabelText(/specialization/i);
    expect(specSelect).toBeInTheDocument();
    expect(specSelect).toHaveValue('');

    fireEvent.change(specSelect, { target: { value: 'Cardiology' } });
    expect(specSelect).toHaveValue('Cardiology');

    // Switching away from DOCTOR hides and resets the specialization selection.
    fireEvent.change(roleSelect, { target: { value: 'NURSE' } });
    expect(screen.queryByLabelText(/specialization/i)).not.toBeInTheDocument();

    fireEvent.change(roleSelect, { target: { value: 'DOCTOR' } });
    expect(screen.getByLabelText(/specialization/i)).toHaveValue('');

    // Add doctor with specialization.
    fireEvent.change(screen.getByLabelText(/^mobile$/i), { target: { value: '9876542222' } });
    fireEvent.change(screen.getByLabelText(/^name$/i), { target: { value: 'Dr. Kavya' } });
    fireEvent.change(screen.getByLabelText(/specialization/i), { target: { value: 'Cardiology' } });
    fireEvent.click(screen.getByRole('button', { name: /add staff/i }));

    expect(await screen.findByText('Dr. Kavya')).toBeInTheDocument();
    const kavyaRow = screen.getByText('Dr. Kavya').closest('li');
    expect(within(kavyaRow).getByText(/DOCTOR · Cardiology ·/)).toBeInTheDocument();

    // Add doctor without specialization (optional).
    fireEvent.change(screen.getByLabelText(/^mobile$/i), { target: { value: '9876543333' } });
    fireEvent.change(screen.getByLabelText(/^name$/i), { target: { value: 'Dr. Arjun' } });
    fireEvent.change(screen.getByLabelText(/^role$/i), { target: { value: 'DOCTOR' } });
    fireEvent.click(screen.getByRole('button', { name: /add staff/i }));

    expect(await screen.findByText('Dr. Arjun')).toBeInTheDocument();
    const arjunRow = screen.getByText('Dr. Arjun').closest('li');
    expect(within(arjunRow).getByText(/DOCTOR ·/)).toHaveTextContent(/^DOCTOR · XXXXXX3333$/);

    expect(postPayloads).toEqual([
      {
        mobile: '9876542222',
        fullName: 'Dr. Kavya',
        role: 'DOCTOR',
        specialization: 'Cardiology',
      },
      {
        mobile: '9876543333',
        fullName: 'Dr. Arjun',
        role: 'DOCTOR',
        specialization: null,
      },
    ]);
  });
});
