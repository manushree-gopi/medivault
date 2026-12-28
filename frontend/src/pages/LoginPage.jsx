import { useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { requestOtp, verifyOtp } from '../api.js';
import { useAuth } from '../context/AuthContext.jsx';

function formatOtpRequestError(error) {
  if (error?.status === 429) {
    return 'Too many requests. Please wait a few minutes and try again.';
  }
  if (error?.status === 400) {
    return 'Please enter a valid 10-digit mobile number.';
  }
  return 'Could not send OTP right now. Please try again.';
}

function formatOtpVerifyError(error) {
  if (error?.status === 401) {
    return 'Invalid or expired OTP. Please check the code and try again.';
  }
  if (error?.status === 429) {
    return 'Too many attempts. Please request a new OTP or wait a few minutes.';
  }
  if (error?.status === 400) {
    return 'Please enter a valid 6-digit OTP.';
  }
  return 'Could not verify OTP right now. Please try again.';
}

export function LoginPage() {
  const { isAuthenticated, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();

  const [step, setStep] = useState('mobile');
  const [mobile, setMobile] = useState('');
  const [otp, setOtp] = useState('');
  const [demoOtp, setDemoOtp] = useState(null);
  const [error, setError] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);

  if (isAuthenticated) {
    return <Navigate to="/profiles" replace />;
  }

  const destination = location.state?.from || '/profiles';

  async function handleRequestOtp(event) {
    event.preventDefault();
    const cleanedMobile = mobile.trim();
    if (!/^[0-9]{10}$/.test(cleanedMobile)) {
      setError('Please enter a valid 10-digit mobile number.');
      return;
    }

    setError('');
    setIsSubmitting(true);
    try {
      const response = await requestOtp(cleanedMobile);
      setMobile(cleanedMobile);
      setOtp('');
      setDemoOtp(response?.demoOtp || null);
      setStep('otp');
    } catch (err) {
      setError(formatOtpRequestError(err));
    } finally {
      setIsSubmitting(false);
    }
  }

  async function handleVerifyOtp(event) {
    event.preventDefault();
    const cleanedOtp = otp.trim();
    if (!/^[0-9]{6}$/.test(cleanedOtp)) {
      setError('Please enter a valid 6-digit OTP.');
      return;
    }

    setError('');
    setIsSubmitting(true);
    try {
      const response = await verifyOtp(mobile, cleanedOtp);
      login(response.accessToken, response.refreshToken);
      navigate(destination, { replace: true });
    } catch (err) {
      setError(formatOtpVerifyError(err));
    } finally {
      setIsSubmitting(false);
    }
  }

  async function handleResendOtp() {
    setError('');
    setIsSubmitting(true);
    try {
      const response = await requestOtp(mobile);
      setOtp('');
      setDemoOtp(response?.demoOtp || null);
    } catch (err) {
      setError(formatOtpRequestError(err));
    } finally {
      setIsSubmitting(false);
    }
  }

  function handleChangeMobile() {
    setStep('mobile');
    setOtp('');
    setDemoOtp(null);
    setError('');
  }

  return (
    <div className="mx-auto max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
      <h1 className="text-xl font-semibold text-slate-900">Sign in to MediVault</h1>
      <p className="mt-1 text-sm text-slate-600">
        {step === 'mobile'
          ? 'Enter your 10-digit mobile number to receive a one-time code.'
          : `Enter the 6-digit OTP sent to XXXXXX${mobile.slice(-4)}.`}
      </p>

      {step === 'otp' && demoOtp && (
        <div
          role="status"
          className="mt-4 rounded-lg border border-amber-300 bg-amber-50 px-4 py-3 text-sm font-medium text-amber-900"
        >
          Demo mode: your OTP is {demoOtp}
        </div>
      )}

      {error && (
        <div
          role="alert"
          className="mt-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
        >
          {error}
        </div>
      )}

      {step === 'mobile' ? (
        <form onSubmit={handleRequestOtp} className="mt-5 space-y-4" noValidate>
          <div>
            <label htmlFor="mobile" className="block text-sm font-medium text-slate-700">
              Mobile number
            </label>
            <input
              id="mobile"
              name="mobile"
              type="tel"
              inputMode="numeric"
              maxLength={10}
              value={mobile}
              onChange={(event) => setMobile(event.target.value)}
              placeholder="10-digit mobile number"
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-teal-600 focus:outline-none"
              required
            />
          </div>

          <button
            type="submit"
            disabled={isSubmitting}
            className="w-full rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
          >
            {isSubmitting ? 'Sending OTP...' : 'Send OTP'}
          </button>
        </form>
      ) : (
        <form onSubmit={handleVerifyOtp} className="mt-5 space-y-4" noValidate>
          <div>
            <label htmlFor="otp" className="block text-sm font-medium text-slate-700">
              OTP
            </label>
            <input
              id="otp"
              name="otp"
              type="text"
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              value={otp}
              onChange={(event) => setOtp(event.target.value)}
              placeholder="6-digit OTP"
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm tracking-widest focus:border-teal-600 focus:outline-none"
              required
            />
          </div>

          <button
            type="submit"
            disabled={isSubmitting}
            className="w-full rounded-lg bg-teal-700 px-4 py-2 text-sm font-medium text-white hover:bg-teal-800 disabled:opacity-50"
          >
            {isSubmitting ? 'Verifying...' : 'Verify OTP'}
          </button>

          <div className="flex items-center justify-between text-sm">
            <button
              type="button"
              onClick={handleChangeMobile}
              disabled={isSubmitting}
              className="font-medium text-slate-600 hover:text-slate-900"
            >
              Change number
            </button>
            <button
              type="button"
              onClick={handleResendOtp}
              disabled={isSubmitting}
              className="font-medium text-teal-700 hover:text-teal-800"
            >
              Resend OTP
            </button>
          </div>
        </form>
      )}
    </div>
  );
}
