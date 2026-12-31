import { afterEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from '../context/AuthContext.jsx';
import { ProfileProvider } from '../context/ProfileContext.jsx';
import { setTokens } from '../api.js';
import { getTodayIsoDate } from '../validation.js';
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

describe('Visits UI', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it.each(['FRONT_DESK', 'HOSPITAL_ADMIN'])(
    'hides the Visits button on /hospitals/:id for %s',
    async (role) => {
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
                role,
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
                  profileId: 'p-1',
                  mvId: 'MV-1111AAAA',
                  fullName: 'Asha Devi',
                  status: 'ACTIVE',
                  linkedAt: '2026-12-24T05:30:00Z',
                },
              ],
              page: 0,
              size: 10,
              totalElements: 1,
              totalPages: 1,
            }),
          );
        }
        if (url === '/api/hospitals/h-1/staff') {
          return Promise.resolve(jsonResponse(200, []));
        }
        return Promise.reject(new Error(`Unexpected fetch: ${url}`));
      });
      vi.stubGlobal('fetch', fetchMock);

      renderAtRoute('/hospitals/h-1');

      expect(await screen.findByText('Asha Devi')).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /^visits$/i })).not.toBeInTheDocument();
    },
  );

  it.each(['DOCTOR', 'NURSE'])(
    'shows the Visits button for %s and opens patient visits showing name, MV-ID, and hospital visits',
    async (role) => {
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
                role,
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
                  profileId: 'p-1',
                  mvId: 'MV-1111AAAA',
                  fullName: 'Asha Devi',
                  status: 'ACTIVE',
                  linkedAt: '2026-12-24T05:30:00Z',
                },
              ],
              page: 0,
              size: 10,
              totalElements: 1,
              totalPages: 1,
            }),
          );
        }
        if (url === '/api/hospitals/h-1/patients/p-1/visits?page=0&size=10') {
          return Promise.resolve(
            jsonResponse(200, {
              content: [
                {
                  id: 'v-1',
                  hospitalId: 'h-1',
                  hospitalName: 'City Care Hospital',
                  profileId: 'p-1',
                  doctorName: 'Dr. Kavya',
                  visitDate: '2026-12-24',
                  chiefComplaint: 'Fever and cough',
                  diagnosis: 'Viral upper respiratory infection',
                  advice: 'Rest and warm fluids',
                  vitals: {
                    bpSystolic: 118,
                    bpDiastolic: 76,
                    pulse: 82,
                    temperatureC: 38.2,
                    weightKg: 62,
                    spo2: 98,
                  },
                  prescriptions: [
                    {
                      id: 'rx-1',
                      medicineName: 'Paracetamol',
                      strength: '500 mg',
                      morning: 1.0,
                      afternoon: 0.0,
                      night: 1.0,
                      foodRelation: 'AFTER_FOOD',
                      durationDays: 5,
                      notes: 'Take if fever persists',
                    },
                  ],
                  source: 'HOSPITAL_VERIFIED',
                  createdAt: '2026-12-24T10:00:00Z',
                },
              ],
              page: 0,
              size: 10,
              totalElements: 1,
              totalPages: 1,
            }),
          );
        }
        return Promise.reject(new Error(`Unexpected fetch: ${url}`));
      });
      vi.stubGlobal('fetch', fetchMock);

      renderAtRoute('/hospitals/h-1');

      const visitsButton = await screen.findByRole('button', { name: /^visits$/i });
      fireEvent.click(visitsButton);

      expect(await screen.findByRole('heading', { name: 'Asha Devi' })).toBeInTheDocument();
      expect(screen.getByText('MV-1111AAAA')).toBeInTheDocument();
      expect(await screen.findByText('Fever and cough')).toBeInTheDocument();
      expect(screen.getByText('Paracetamol')).toBeInTheDocument();
      expect(screen.getByText('1-0-1')).toBeInTheDocument();

      if (role === 'DOCTOR') {
        expect(screen.getByRole('heading', { name: /add visit/i })).toBeInTheDocument();
        expect(screen.getByText(/visits cannot be edited or deleted/i)).toBeInTheDocument();
      } else {
        expect(screen.queryByRole('heading', { name: /add visit/i })).not.toBeInTheDocument();
      }
    },
  );

  it('shows Not available when hospital visits API returns 404', async () => {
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
      if (url === '/api/hospitals/h-1/patients/p-1/visits?page=0&size=10') {
        return Promise.resolve(jsonResponse(404, { error: 'Resource not found' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1/patients/p-1');

    expect(await screen.findByText('Not available')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /add visit/i })).not.toBeInTheDocument();
  });

  it('blocks a future visit date and out-of-range vitals in the browser', async () => {
    setTokens('access-1', 'refresh-1');

    const postRequests = [];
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
              role: 'DOCTOR',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits?page=0&size=10') {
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
      if (url === '/api/hospitals/h-1/patients/p-1/visits' && init?.method === 'POST') {
        postRequests.push(JSON.parse(init.body));
        return Promise.resolve(jsonResponse(201, { id: 'v-new' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1/patients/p-1');

    const todayIso = getTodayIsoDate();
    const visitDateInput = await screen.findByLabelText(/visit date/i);
    expect(visitDateInput).toHaveValue(todayIso);
    expect(screen.getByText('No visits yet')).toBeInTheDocument();

    const [y, m, d] = todayIso.split('-').map(Number);
    const tomorrow = new Date(y, m - 1, d + 1);
    const tomorrowIso = `${tomorrow.getFullYear()}-${String(tomorrow.getMonth() + 1).padStart(2, '0')}-${String(tomorrow.getDate()).padStart(2, '0')}`;

    fireEvent.change(visitDateInput, { target: { value: tomorrowIso } });
    fireEvent.change(screen.getByLabelText(/chief complaint/i), { target: { value: 'Headache' } });
    fireEvent.change(screen.getByLabelText(/diagnosis/i), { target: { value: 'Tension headache' } });
    fireEvent.change(screen.getByLabelText(/bp systolic/i), { target: { value: '300' } });
    fireEvent.change(screen.getByLabelText(/bp diastolic/i), { target: { value: '20' } });
    fireEvent.change(screen.getByLabelText(/pulse/i), { target: { value: '260' } });
    fireEvent.change(screen.getByLabelText(/temperature/i), { target: { value: '50' } });
    fireEvent.change(screen.getByLabelText(/weight/i), { target: { value: '450' } });
    fireEvent.change(screen.getByLabelText(/spo2/i), { target: { value: '120' } });

    fireEvent.click(screen.getByRole('button', { name: /save visit/i }));

    expect(await screen.findByText(/visit date cannot be in the future/i)).toBeInTheDocument();
    expect(screen.getByText(/bp systolic must be a whole number between 50 and 260/i)).toBeInTheDocument();
    expect(screen.getByText(/bp diastolic must be a whole number between 30 and 160/i)).toBeInTheDocument();
    expect(screen.getByText(/pulse must be a whole number between 20 and 250/i)).toBeInTheDocument();
    expect(screen.getByText(/temperature must be between 30 and 45/i)).toBeInTheDocument();
    expect(screen.getByText(/weight must be between 1 and 400/i)).toBeInTheDocument();
    expect(screen.getByText(/spo2 must be a whole number between 50 and 100/i)).toBeInTheDocument();
    expect(postRequests).toHaveLength(0);
  });

  it('limits prescriptions to 20 and allows removing rows', async () => {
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
              role: 'DOCTOR',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits?page=0&size=10') {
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

    renderAtRoute('/hospitals/h-1/patients/p-1');

    const addMedicineButton = await screen.findByRole('button', { name: /add medicine/i });
    for (let i = 0; i < 21; i += 1) {
      fireEvent.click(addMedicineButton);
    }

    const rows = screen.getAllByTestId(/^prescription-row-/);
    expect(rows).toHaveLength(20);
    expect(within(rows[0]).getByLabelText(/medicine name/i)).toBeInTheDocument();
    expect(addMedicineButton).toBeDisabled();
    expect(screen.getByText(/20 \/ 20 medicines \(maximum reached\)/i)).toBeInTheDocument();

    fireEvent.click(within(rows[0]).getByRole('button', { name: /^remove$/i }));
    expect(screen.getAllByTestId(/^prescription-row-/)).toHaveLength(19);
    expect(addMedicineButton).toBeEnabled();
  });

  it('pages hospital visits at 10 per page and validates prescription inputs', async () => {
    setTokens('access-1', 'refresh-1');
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
              role: 'DOCTOR',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                id: 'v-1',
                hospitalId: 'h-1',
                hospitalName: 'City Care Hospital',
                profileId: 'p-1',
                doctorName: 'Dr. Kavya',
                visitDate: '2026-12-24',
                chiefComplaint: 'Page 1 complaint',
                diagnosis: 'Diagnosis 1',
                advice: null,
                vitals: null,
                prescriptions: [],
                source: 'HOSPITAL_VERIFIED',
              },
            ],
            page: 0,
            size: 10,
            totalElements: 12,
            totalPages: 2,
          }),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits?page=1&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                id: 'v-11',
                hospitalId: 'h-1',
                hospitalName: 'City Care Hospital',
                profileId: 'p-1',
                doctorName: 'Dr. Kavya',
                visitDate: '2026-12-10',
                chiefComplaint: 'Page 2 complaint',
                diagnosis: 'Diagnosis 2',
                advice: null,
                vitals: null,
                prescriptions: [],
                source: 'HOSPITAL_VERIFIED',
              },
            ],
            page: 1,
            size: 10,
            totalElements: 12,
            totalPages: 2,
          }),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits' && init?.method === 'POST') {
        postPayloads.push(JSON.parse(init.body));
        return Promise.resolve(jsonResponse(201, { id: 'v-new' }));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1/patients/p-1');

    expect(await screen.findByText('Page 1 complaint')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /next/i }));
    expect(await screen.findByText('Page 2 complaint')).toBeInTheDocument();
    expect(screen.getByText('Page 2 of 2')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/chief complaint/i), { target: { value: 'Fever' } });
    fireEvent.change(screen.getByLabelText(/diagnosis/i), { target: { value: 'Flu' } });
    fireEvent.click(screen.getByRole('button', { name: /add medicine/i }));
    fireEvent.change(screen.getByLabelText(/duration \(days\)/i), { target: { value: '400' } });
    fireEvent.click(screen.getByRole('button', { name: /save visit/i }));

    expect(await screen.findByText(/medicine name is required/i)).toBeInTheDocument();
    expect(screen.getByText(/duration must be 1 to 365 days/i)).toBeInTheDocument();
    expect(postPayloads).toHaveLength(0);
  });

  it('shows friendly generic error on 400, clears form on save, shows Visit saved, and refreshes visits list', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(2026, 11, 29));
    setTokens('access-1', 'refresh-1');

    const consoleLogSpy = vi.spyOn(console, 'log').mockImplementation(() => {});
    const consoleInfoSpy = vi.spyOn(console, 'info').mockImplementation(() => {});
    const consoleWarnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    const alertSpy = vi.spyOn(window, 'alert').mockImplementation(() => {});
    const confirmSpy = vi.spyOn(window, 'confirm').mockImplementation(() => true);
    const promptSpy = vi.spyOn(window, 'prompt').mockImplementation(() => '');

    let visits = [];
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
              role: 'DOCTOR',
              createdAt: '2026-12-20T09:00:00Z',
            },
          ]),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: visits,
            page: 0,
            size: 10,
            totalElements: visits.length,
            totalPages: visits.length > 0 ? 1 : 0,
          }),
        );
      }
      if (url === '/api/hospitals/h-1/patients/p-1/visits' && init?.method === 'POST') {
        const body = JSON.parse(init.body);
        postPayloads.push(body);
        if (body.chiefComplaint === 'Trigger 400') {
          return Promise.resolve(jsonResponse(400, { error: 'Invalid request' }));
        }
        const saved = {
          id: 'v-100',
          hospitalId: 'h-1',
          hospitalName: 'City Care Hospital',
          profileId: 'p-1',
          doctorName: 'Dr. Kavya',
          visitDate: body.visitDate,
          chiefComplaint: body.chiefComplaint,
          diagnosis: body.diagnosis,
          advice: body.advice,
          vitals: body.vitals,
          prescriptions: body.prescriptions.map((item, idx) => ({ id: `rx-${idx}`, ...item })),
          source: 'HOSPITAL_VERIFIED',
          createdAt: '2026-12-29T09:00:00Z',
        };
        visits = [saved];
        return Promise.resolve(jsonResponse(201, saved));
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/hospitals/h-1/patients/p-1');

    expect(await screen.findByText('No visits yet')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/chief complaint/i), {
      target: { value: 'Trigger 400' },
    });
    fireEvent.change(screen.getByLabelText(/diagnosis/i), {
      target: { value: 'Mild dehydration' },
    });
    fireEvent.click(screen.getByRole('button', { name: /save visit/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'Please check the visit details and try again.',
      );
    });
    expect(screen.getByLabelText(/chief complaint/i)).toHaveValue('Trigger 400');

    fireEvent.change(screen.getByLabelText(/chief complaint/i), {
      target: { value: 'Sore throat' },
    });
    fireEvent.change(screen.getByLabelText(/diagnosis/i), {
      target: { value: 'Acute pharyngitis' },
    });
    fireEvent.change(screen.getByLabelText(/advice/i), {
      target: { value: 'Warm salt water gargle' },
    });
    fireEvent.change(screen.getByLabelText(/bp systolic/i), { target: { value: '120' } });
    fireEvent.change(screen.getByLabelText(/bp diastolic/i), { target: { value: '80' } });
    fireEvent.change(screen.getByLabelText(/pulse/i), { target: { value: '76' } });
    fireEvent.change(screen.getByLabelText(/temperature/i), { target: { value: '37.4' } });
    fireEvent.change(screen.getByLabelText(/weight/i), { target: { value: '68.5' } });
    fireEvent.change(screen.getByLabelText(/spo2/i), { target: { value: '99' } });

    fireEvent.click(screen.getByRole('button', { name: /add medicine/i }));
    fireEvent.change(screen.getByLabelText(/medicine name/i), { target: { value: 'Azithromycin' } });
    fireEvent.change(screen.getByLabelText(/strength/i), { target: { value: '500 mg' } });
    fireEvent.change(screen.getByLabelText(/morning/i), { target: { value: '1' } });
    fireEvent.change(screen.getByLabelText(/afternoon/i), { target: { value: '0' } });
    fireEvent.change(screen.getByLabelText(/night/i), { target: { value: '1' } });
    fireEvent.change(screen.getByLabelText(/food relation/i), { target: { value: 'AFTER_FOOD' } });
    fireEvent.change(screen.getByLabelText(/duration \(days\)/i), { target: { value: '3' } });
    fireEvent.change(screen.getByLabelText(/^notes$/i), { target: { value: 'Complete course' } });

    fireEvent.click(screen.getByRole('button', { name: /save visit/i }));

    expect(await screen.findByText('Visit saved')).toBeInTheDocument();
    expect(await screen.findByText('Acute pharyngitis')).toBeInTheDocument();
    expect(screen.getByText('Sore throat')).toBeInTheDocument();
    expect(screen.getByText('Azithromycin')).toBeInTheDocument();
    expect(screen.getByText('1-0-1')).toBeInTheDocument();
    expect(screen.getByText('After food')).toBeInTheDocument();
    expect(screen.getByText('3 days')).toBeInTheDocument();
    expect(screen.getByText('BP 120/80 mmHg')).toBeInTheDocument();

    expect(screen.getByLabelText(/visit date/i)).toHaveValue('2026-12-29');
    expect(screen.getByLabelText(/chief complaint/i)).toHaveValue('');
    expect(screen.getByLabelText(/diagnosis/i)).toHaveValue('');
    expect(screen.getByLabelText(/advice/i)).toHaveValue('');
    expect(screen.getByLabelText(/bp systolic/i)).toHaveValue(null);
    expect(screen.queryByLabelText(/medicine name/i)).not.toBeInTheDocument();

    expect(postPayloads[1]).toEqual({
      visitDate: '2026-12-29',
      chiefComplaint: 'Sore throat',
      diagnosis: 'Acute pharyngitis',
      advice: 'Warm salt water gargle',
      vitals: {
        bpSystolic: 120,
        bpDiastolic: 80,
        pulse: 76,
        temperatureC: 37.4,
        weightKg: 68.5,
        spo2: 99,
      },
      prescriptions: [
        {
          medicineName: 'Azithromycin',
          strength: '500 mg',
          morning: 1,
          afternoon: 0,
          night: 1,
          foodRelation: 'AFTER_FOOD',
          durationDays: 3,
          notes: 'Complete course',
        },
      ],
    });

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(1);
    expect(consoleLogSpy).not.toHaveBeenCalled();
    expect(consoleInfoSpy).not.toHaveBeenCalled();
    expect(consoleWarnSpy).not.toHaveBeenCalled();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
    expect(alertSpy).not.toHaveBeenCalled();
    expect(confirmSpy).not.toHaveBeenCalled();
    expect(promptSpy).not.toHaveBeenCalled();
  });

  it('shows patient Visits timeline with hospital name, doctor, Hospital verified badge, vitals chips, medicine table, and empty states', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(2026, 11, 29));
    setTokens('access-1', 'refresh-1');

    let emptyProfiles = false;
    const fetchMock = vi.fn((url) => {
      if (url === '/api/profiles') {
        return Promise.resolve(
          jsonResponse(
            200,
            emptyProfiles
              ? []
              : [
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
                ],
          ),
        );
      }
      if (url === '/api/profiles/claimable') {
        return Promise.resolve(jsonResponse(200, []));
      }
      if (url === '/api/profiles/prof-1/visits?page=0&size=10') {
        return Promise.resolve(
          jsonResponse(200, {
            content: [
              {
                id: 'v-10',
                hospitalId: 'h-1',
                hospitalName: 'City Care Hospital',
                profileId: 'prof-1',
                doctorName: 'Dr. Kavya',
                visitDate: '2026-12-24',
                chiefComplaint: 'Persistent cough',
                diagnosis: 'Bronchitis',
                advice: 'Steam inhalation twice daily',
                vitals: {
                  bpSystolic: 116,
                  bpDiastolic: 74,
                  pulse: 78,
                  temperatureC: 37.1,
                  weightKg: 58,
                  spo2: 98,
                },
                prescriptions: [
                  {
                    id: 'rx-10',
                    medicineName: 'Amoxicillin',
                    strength: '500 mg',
                    morning: 1.0,
                    afternoon: 0.0,
                    night: 1.0,
                    foodRelation: 'BEFORE_FOOD',
                    durationDays: 7,
                    notes: null,
                  },
                ],
                source: 'HOSPITAL_VERIFIED',
                createdAt: '2026-12-24T10:00:00Z',
              },
            ],
            page: 0,
            size: 10,
            totalElements: 1,
            totalPages: 1,
          }),
        );
      }
      if (url === '/api/profiles/prof-2/visits?page=0&size=10') {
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

    const view = renderAtRoute('/profiles');

    const banner = await screen.findByRole('region', { name: /selected profile/i });
    const visitsSection = await screen.findByRole('region', { name: 'Visits' });
    expect(
      banner.compareDocumentPosition(visitsSection) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(await within(visitsSection).findByText('City Care Hospital')).toBeInTheDocument();
    expect(within(visitsSection).getByText('Dr. Kavya')).toBeInTheDocument();
    const verifiedBadge = within(visitsSection).getByText('Hospital verified');
    expect(verifiedBadge).toBeInTheDocument();
    expect(verifiedBadge.className).toContain('bg-emerald-100');
    expect(within(visitsSection).getByText('24 Dec 2026')).toBeInTheDocument();
    expect(within(visitsSection).getByText('Persistent cough')).toBeInTheDocument();
    expect(within(visitsSection).getByText('Bronchitis')).toBeInTheDocument();
    expect(within(visitsSection).getByText('Steam inhalation twice daily')).toBeInTheDocument();
    expect(within(visitsSection).getByText('BP 116/74 mmHg')).toBeInTheDocument();
    expect(within(visitsSection).getByText('SpO2 98%')).toBeInTheDocument();
    expect(within(visitsSection).getByText('Amoxicillin')).toBeInTheDocument();
    expect(within(visitsSection).getByText('500 mg')).toBeInTheDocument();
    expect(within(visitsSection).getByText('1-0-1')).toBeInTheDocument();
    expect(within(visitsSection).getByText('Before food')).toBeInTheDocument();
    expect(within(visitsSection).getByText('7 days')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/active profile/i), { target: { value: 'prof-2' } });
    expect(await within(visitsSection).findByText('No visits yet')).toBeInTheDocument();

    view.unmount();
    emptyProfiles = true;
    renderAtRoute('/profiles');
    expect(await screen.findByText(/no profiles yet/i)).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Visits' })).not.toBeInTheDocument();
  });

  it('shows doctor specialization next to the doctor name on visit cards and renders cleanly without it', async () => {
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
              aadhaarMasked: null,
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
            content: [
              {
                id: 'v-with-spec',
                hospitalId: 'h-1',
                hospitalName: 'City Care Hospital',
                profileId: 'prof-1',
                doctorName: 'Dr. Kavya',
                doctorSpecialization: 'Cardiology',
                visitDate: '2026-12-24',
                chiefComplaint: 'Chest pain',
                diagnosis: 'Observation',
                advice: null,
                vitals: null,
                prescriptions: [],
                source: 'HOSPITAL_VERIFIED',
                createdAt: '2026-12-24T10:00:00Z',
              },
              {
                id: 'v-without-spec',
                hospitalId: 'h-1',
                hospitalName: 'City Care Hospital',
                profileId: 'prof-1',
                doctorName: 'Dr. Vikram',
                doctorSpecialization: null,
                visitDate: '2026-12-20',
                chiefComplaint: 'Fever',
                diagnosis: 'Viral illness',
                advice: null,
                vitals: null,
                prescriptions: [],
                source: 'HOSPITAL_VERIFIED',
                createdAt: '2026-12-20T10:00:00Z',
              },
            ],
            page: 0,
            size: 10,
            totalElements: 2,
            totalPages: 1,
          }),
        );
      }
      return Promise.reject(new Error(`Unexpected fetch: ${url}`));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderAtRoute('/profiles');

    const withSpecCard = await screen.findByRole('article', { name: 'Visit on 24 Dec 2026' });
    const drKavyaNode = within(withSpecCard).getByText('Dr. Kavya');
    expect(drKavyaNode.parentElement).toHaveTextContent('Doctor: Dr. Kavya (Cardiology)');

    const withoutSpecCard = screen.getByRole('article', { name: 'Visit on 20 Dec 2026' });
    const drVikramNode = within(withoutSpecCard).getByText('Dr. Vikram');
    expect(drVikramNode.parentElement).toHaveTextContent(/^Doctor: Dr\. Vikram$/);
    expect(within(withoutSpecCard).queryByText(/\(\)/)).not.toBeInTheDocument();
  });
});
