import { afterEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from '../context/AuthContext.jsx';
import { ProfileProvider } from '../context/ProfileContext.jsx';
import App from '../App.jsx';

function renderLogin() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });

  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <ProfileProvider>
            <App />
          </ProfileProvider>
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('LoginPage', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('shows the demo OTP banner when demoOtp is present', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          message: 'OTP sent',
          expiresInSeconds: 300,
          demoOtp: '123456',
        }),
        {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        },
      ),
    );
    vi.stubGlobal('fetch', fetchMock);

    renderLogin();

    fireEvent.change(screen.getByLabelText(/mobile number/i), {
      target: { value: '9876543210' },
    });
    fireEvent.click(screen.getByRole('button', { name: /send otp/i }));

    await waitFor(() => {
      expect(screen.getByText('Demo mode: your OTP is 123456')).toBeInTheDocument();
    });
  });

  it('does not show the demo OTP banner when demoOtp is omitted and shows friendly errors on wrong OTP', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'OTP sent', expiresInSeconds: 300 }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ error: 'Invalid or expired OTP' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        }),
      );
    vi.stubGlobal('fetch', fetchMock);

    renderLogin();

    fireEvent.change(screen.getByLabelText(/mobile number/i), {
      target: { value: '9876543210' },
    });
    fireEvent.click(screen.getByRole('button', { name: /send otp/i }));

    await waitFor(() => {
      expect(screen.getByLabelText(/^otp$/i)).toBeInTheDocument();
    });
    expect(screen.queryByText(/Demo mode:/i)).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/^otp$/i), {
      target: { value: '111111' },
    });
    fireEvent.click(screen.getByRole('button', { name: /verify otp/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/invalid or expired otp/i);
    });
  });

  it('shows the professional disclaimer in the footer on the login page', () => {
    renderLogin();

    expect(screen.getByRole('heading', { name: /sign in to medivault/i })).toBeInTheDocument();
    const footer = screen.getByRole('contentinfo');
    expect(footer).toHaveTextContent(
      /^Demo environment · Fictional data only · Not medical advice$/,
    );
    expect(footer).toHaveClass('text-center', 'text-xs', 'text-slate-500');
  });
});
