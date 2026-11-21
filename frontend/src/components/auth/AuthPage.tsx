import React, { useState, useEffect } from 'react';
import { Clock, ShieldCheck, CheckCircle2, ArrowRight, ArrowLeft, UserCheck, Compass, Zap, Target, BarChart3, MessageSquare, Mail, RefreshCw } from 'lucide-react';
import { useAuth, isDemoLoginEnabled, isRegistrationOtpEnabled } from '../../context/AuthContext.js';
import { api } from '../../api.js';
import { Alert, Button, Field, Input, PasswordInput, SegmentedControl, OtpInput } from '../ui/index.js';
import { FeedbackModal } from '../modals/FeedbackModal.js';
import { PasswordResetModal } from '../modals/PasswordResetModal.js';

const FEATURES = [
  {
    icon: Target,
    title: 'Smart Daily Planning',
    description: 'Answers "What do I do today?" & "When should I do it?" with your real schedule.',
  },
  {
    icon: Zap,
    title: 'Zero-Fake Tracking',
    description: 'Tracks actual time vs planned time with real timer data — no simulated statistics.',
  },
  {
    icon: BarChart3,
    title: 'Auto-Shifting Roadmap',
    description: 'Locked today timetable & roadmap topics that shift automatically to keep you on track.',
  },
];

export const AuthPage: React.FC = () => {
  const { login, signup, verifyRegistrationOtp, quickDemoLogin, startDemo, demoExpiredMessage, clearDemoExpiredMessage, sessionExpiredMessage, clearSessionExpiredMessage } = useAuth();
  const [isLogin, setIsLogin] = useState(true);
  const [signupStage, setSignupStage] = useState<'form' | 'otp'>('form');
  const [email, setEmail] = useState('');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [registrationOtp, setRegistrationOtp] = useState('');
  const [cooldown, setCooldown] = useState(0);
  const [resending, setResending] = useState(false);
  const [resendSuccess, setResendSuccess] = useState(false);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const [demoLoading, setDemoLoading] = useState(false);
  const [isFeedbackOpen, setIsFeedbackOpen] = useState(false);
  const [isPasswordResetOpen, setIsPasswordResetOpen] = useState(false);
  const [urlResetToken, setUrlResetToken] = useState<string | undefined>(undefined);
  const [otpEnabled, setOtpEnabled] = useState<boolean>(() => isRegistrationOtpEnabled());

  useEffect(() => {
    // If explicitly configured via Vite env, honor it; otherwise probe backend config
    if (import.meta.env.VITE_REGISTRATION_OTP_ENABLED !== undefined && import.meta.env.VITE_REGISTRATION_OTP_ENABLED !== '') {
      setOtpEnabled(import.meta.env.VITE_REGISTRATION_OTP_ENABLED === 'true');
    } else {
      api.getAuthConfig().then(cfg => {
        if (cfg && typeof cfg.registrationOtpEnabled === 'boolean') {
          setOtpEnabled(cfg.registrationOtpEnabled);
        }
      }).catch(() => {});
    }
  }, []);

  useEffect(() => {
    try {
      const params = new URLSearchParams(window.location.search);
      const token = params.get('resetToken');
      if (token) {
        setUrlResetToken(token);
        setIsPasswordResetOpen(true);
      }
    } catch {
      // ignore
    }
  }, []);

  // Cooldown countdown timer for registration OTP resend
  useEffect(() => {
    if (cooldown <= 0) return;
    const interval = setInterval(() => {
      setCooldown(prev => {
        if (prev <= 1) {
          clearInterval(interval);
          return 0;
        }
        return prev - 1;
      });
    }, 1000);
    return () => clearInterval(interval);
  }, [cooldown]);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setResendSuccess(false);
    setLoading(true);
    try {
      if (isLogin) {
        await login(email, password);
      } else {
        if (!email.trim() || !email.includes('@')) {
          setError('Please provide a valid email address');
          setLoading(false);
          return;
        }
        if (!username.trim()) {
          setError('Please provide a username');
          setLoading(false);
          return;
        }
        if (password.length < 8) {
          setError('Password must be at least 8 characters');
          setLoading(false);
          return;
        }
        if (otpEnabled) {
          const res = await api.requestRegistrationOtp(email.trim(), username.trim(), password);
          setCooldown(res.cooldownSeconds || 60);
          setRegistrationOtp('');
          setSignupStage('otp');
        } else {
          await signup(email.trim(), username.trim(), password);
        }
      }
    } catch (err: any) {
      setError(err.message || 'Authentication failed');
    } finally {
      setLoading(false);
    }
  };

  const handleVerifyRegistrationOtp = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setResendSuccess(false);
    const cleanOtp = registrationOtp.trim();
    if (cleanOtp.length !== 6) {
      setError('Please enter the full 6-digit verification code');
      return;
    }

    setLoading(true);
    try {
      await verifyRegistrationOtp(email.trim(), cleanOtp);
    } catch (err: any) {
      setError(err.message || 'Failed to verify verification code. Please check your code and try again.');
    } finally {
      setLoading(false);
    }
  };

  const handleResendRegistrationOtp = async () => {
    if (cooldown > 0 || resending) return;
    setError('');
    setResendSuccess(false);
    setResending(true);
    try {
      const res = await api.resendRegistrationOtp(email.trim());
      setCooldown(res.cooldownSeconds || 60);
      setRegistrationOtp('');
      setResendSuccess(true);
    } catch (err: any) {
      setError(err.message || 'Failed to resend verification code');
    } finally {
      setResending(false);
    }
  };

  const handleBackToRegistration = () => {
    setSignupStage('form');
    setError('');
    setResendSuccess(false);
    setRegistrationOtp('');
  };

  const handleDemo = async () => {
    setError('');
    setLoading(true);
    try {
      await quickDemoLogin();
    } catch (err: any) {
      setError(err.message || 'Failed to start demo');
    } finally {
      setLoading(false);
    }
  };

  const handleTryDemo = async () => {
    setError('');
    setDemoLoading(true);
    try {
      await startDemo();
    } catch (err: any) {
      setError(err.message || 'Failed to start the demo');
    } finally {
      setDemoLoading(false);
    }
  };

  const switchMode = (login: boolean) => {
    setIsLogin(login);
    setSignupStage('form');
    setRegistrationOtp('');
    setCooldown(0);
    setError('');
    setResendSuccess(false);
    clearDemoExpiredMessage();
    clearSessionExpiredMessage();
  };

  const busy = loading || demoLoading;

  return (
    <div className="min-h-dvh bg-canvas lg:grid lg:grid-cols-[minmax(0,5fr)_minmax(0,6fr)]">
      {/* Brand panel (desktop) */}
      <aside
        aria-label="About TimeFlow"
        className="relative hidden flex-col justify-between overflow-hidden bg-brand-950 p-12 text-white lg:flex"
      >
        {/* Decorative circles */}
        <div aria-hidden="true" className="pointer-events-none absolute -right-24 -top-24 h-96 w-96 rounded-full bg-brand-800/30 blur-3xl" />
        <div aria-hidden="true" className="pointer-events-none absolute -bottom-16 -left-16 h-80 w-80 rounded-full bg-brand-900/40 blur-2xl" />

        <div className="relative flex items-center gap-3">
          <span aria-hidden="true" className="flex h-10 w-10 items-center justify-center rounded-card bg-brand-600 shadow-lg">
            <Clock className="h-5 w-5" />
          </span>
          <span className="text-xl font-bold tracking-tight">TimeFlow</span>
        </div>

        <div className="relative max-w-md">
          <p className="text-4xl font-bold leading-tight tracking-tight">
            Plan your time.<br />
            Track your work.<br />
            Improve your day.
          </p>

          <ul className="mt-10 space-y-5">
            {FEATURES.map(({ icon: Icon, title, description }) => (
              <li key={title} className="flex items-start gap-4">
                <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-card bg-brand-800/60 ring-1 ring-brand-700/50">
                  <Icon aria-hidden="true" className="h-4 w-4 text-brand-300" />
                </span>
                <div>
                  <p className="text-sm font-semibold text-white">{title}</p>
                  <p className="mt-0.5 text-sm leading-relaxed text-brand-200">{description}</p>
                </div>
              </li>
            ))}
          </ul>
        </div>

        <p className="relative text-xs font-medium tracking-wider text-brand-400 uppercase">
          Plan → Do → Track → Analyze → Grow
        </p>
      </aside>

      {/* Form panel */}
      <main className="flex min-h-dvh flex-col bg-surface px-4 py-5 sm:px-8 lg:min-h-0">
        <div className="flex justify-end">
          <a
            href="/admin/login"
            className="inline-flex items-center gap-1.5 rounded-control px-3 py-2 text-sm font-medium text-ink-muted hover:bg-surface-sunken hover:text-ink"
          >
            <ShieldCheck aria-hidden="true" className="h-4 w-4" />
            Admin login
          </a>
        </div>

        <div className="mx-auto flex w-full max-w-sm flex-1 flex-col justify-center py-8">
          {/* Brand (mobile / tablet) */}
          <div className="mb-8 flex items-center gap-3 lg:hidden">
            <span aria-hidden="true" className="flex h-10 w-10 items-center justify-center rounded-card bg-brand-600 text-white shadow-sm">
              <Clock className="h-5 w-5" />
            </span>
            <span className="text-xl font-bold tracking-tight text-ink">TimeFlow</span>
          </div>

          {!isLogin && signupStage === 'otp' && otpEnabled ? (
            /* Dedicated OTP Verification Screen */
            <div>
              <h1 className="text-2xl font-bold tracking-tight text-ink">
                Verify Your Email
              </h1>
              <p className="mt-1.5 text-sm text-ink-muted">
                We've sent a 6-digit verification code to your email address.
              </p>

              {/* Display receiving email address & Change Email option */}
              <div className="mt-6 flex items-center justify-between gap-3 rounded-card border border-line bg-surface-sunken p-3.5">
                <div className="flex items-center gap-3 min-w-0">
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-control bg-brand-100 text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                    <Mail className="h-4 w-4" aria-hidden="true" />
                  </span>
                  <div className="min-w-0">
                    <p className="text-xs text-ink-muted">Sent to</p>
                    <p className="truncate text-sm font-semibold text-ink" title={email}>
                      {email}
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={handleBackToRegistration}
                  className="shrink-0 text-xs font-semibold text-brand-600 hover:text-brand-700 hover:underline"
                >
                  Change Email
                </button>
              </div>

              {/* Error and Success Alerts */}
              <div className="mt-4 space-y-2 empty:hidden">
                {resendSuccess && (
                  <Alert tone="success">
                    A new 6-digit verification code has been sent to your email.
                  </Alert>
                )}
                {error && (
                  <Alert tone="danger">
                    {error}
                  </Alert>
                )}
              </div>

              {/* OTP Form */}
              <form className="mt-5 space-y-5" onSubmit={handleVerifyRegistrationOtp}>
                <div>
                  <label className="mb-2 block text-xs font-semibold text-ink">
                    Verification Code <span className="text-rose-500">*</span>
                  </label>
                  <OtpInput
                    value={registrationOtp}
                    onChange={(val) => {
                      setRegistrationOtp(val);
                      if (error) setError('');
                    }}
                    disabled={loading}
                    autoFocus
                  />
                  <p className="mt-2 text-center text-xs text-ink-subtle">
                    Enter the 6 numbers from the email we sent you.
                  </p>
                </div>

                <Button
                  type="submit"
                  size="lg"
                  fullWidth
                  loading={loading}
                  disabled={registrationOtp.trim().length !== 6 || demoLoading}
                  trailingIcon={<ArrowRight aria-hidden="true" className="h-4 w-4" />}
                >
                  {loading ? 'Verifying email…' : 'Verify Email'}
                </Button>

                {/* Resend Section */}
                <div className="pt-1 text-center">
                  {cooldown > 0 ? (
                    <p className="text-xs text-ink-muted">
                      Didn't receive the code?{' '}
                      <span className="font-semibold text-ink">Resend in {cooldown}s</span>
                    </p>
                  ) : (
                    <div className="flex items-center justify-center gap-1.5 text-xs">
                      <span className="text-ink-muted">Didn't receive the code?</span>
                      <button
                        type="button"
                        onClick={handleResendRegistrationOtp}
                        disabled={resending}
                        className="inline-flex items-center gap-1 font-semibold text-brand-600 hover:text-brand-700 hover:underline disabled:opacity-50"
                      >
                        <RefreshCw className={`h-3 w-3 ${resending ? 'animate-spin' : ''}`} aria-hidden="true" />
                        {resending ? 'Sending…' : 'Resend Code'}
                      </button>
                    </div>
                  )}
                </div>

                {/* Back to Registration Option */}
                <div className="border-t border-line pt-4 text-center">
                  <button
                    type="button"
                    onClick={handleBackToRegistration}
                    className="inline-flex items-center gap-1.5 text-xs font-medium text-ink-muted hover:text-ink hover:underline"
                  >
                    <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
                    Back to Registration
                  </button>
                </div>
              </form>
            </div>
          ) : (
            <div>
              <h1 className="text-2xl font-bold tracking-tight text-ink">
                {isLogin ? 'Welcome back' : 'Create your account'}
              </h1>
              <p className="mt-1.5 text-sm text-ink-muted">
                {isLogin
                  ? 'Sign in to pick up where you left off.'
                  : 'Start planning and tracking your time in minutes.'}
              </p>

              <SegmentedControl
                label="Sign in or create an account"
                value={isLogin ? 'signin' : 'signup'}
                onChange={v => switchMode(v === 'signin')}
                options={[
                  { value: 'signin', label: 'Sign In' },
                  { value: 'signup', label: 'Create Account' },
                ]}
                className="mt-6 w-full [&>button]:flex-1"
              />

              <div className="mt-5 space-y-3 empty:hidden">
                {demoExpiredMessage && <Alert tone="warning">{demoExpiredMessage}</Alert>}
                {sessionExpiredMessage && <Alert tone="warning">{sessionExpiredMessage}</Alert>}
                {error && (
                  <Alert tone="danger">
                    <div>{error}</div>
                    {error.includes('Email is not verified') && otpEnabled && (
                      <button
                        type="button"
                        onClick={() => {
                          setIsLogin(false);
                          setSignupStage('otp');
                          setError('');
                          setResendSuccess(false);
                          setRegistrationOtp('');
                        }}
                        className="mt-2 text-xs font-semibold underline hover:no-underline text-rose-700 dark:text-rose-300 block"
                      >
                        Enter verification code for {email}
                      </button>
                    )}
                  </Alert>
                )}
              </div>

              <form className="mt-5 space-y-4" onSubmit={handleSubmit}>
                <Field label={isLogin ? 'Email or username' : 'Email address'} required>
                  <Input
                    type={isLogin ? 'text' : 'email'}
                    autoComplete="username"
                    autoCapitalize="none"
                    spellCheck={false}
                    value={email}
                    onChange={e => setEmail(e.target.value)}
                    placeholder={isLogin ? 'alex@example.com or alex' : 'yourname@example.com'}
                  />
                </Field>

                {!isLogin && (
                  <Field label="Full name / username" required>
                    <Input
                      type="text"
                      autoComplete="name"
                      value={username}
                      onChange={e => setUsername(e.target.value)}
                      placeholder="Alex Rivers"
                    />
                  </Field>
                )}

                <div>
                  <div className="flex items-center justify-between mb-1.5">
                    <label className="block text-xs font-semibold text-ink">
                      Password <span className="text-rose-500">*</span>
                    </label>
                    {isLogin && (
                      <button
                        type="button"
                        onClick={() => {
                          setUrlResetToken(undefined);
                          setIsPasswordResetOpen(true);
                        }}
                        className="text-xs text-brand-600 hover:text-brand-700 font-medium hover:underline"
                      >
                        Forgot password?
                      </button>
                    )}
                  </div>
                  <PasswordInput
                    autoComplete={isLogin ? 'current-password' : 'new-password'}
                    value={password}
                    onChange={e => setPassword(e.target.value)}
                    placeholder="••••••••"
                  />
                  {!isLogin && <p className="mt-1 text-xs text-ink-subtle">Minimum 8 characters</p>}
                </div>

                <Button
                  type="submit"
                  size="lg"
                  fullWidth
                  loading={loading}
                  disabled={demoLoading}
                  trailingIcon={<ArrowRight aria-hidden="true" className="h-4 w-4" />}
                  className="mt-2"
                >
                  {loading ? (isLogin ? 'Signing in…' : (otpEnabled ? 'Sending verification code…' : 'Creating account…')) : isLogin ? 'Sign In' : 'Create TimeFlow Account'}
                </Button>
              </form>

              {/* Try Demo */}
              <div className="my-6 flex items-center gap-3" role="separator" aria-label="or">
                <span aria-hidden="true" className="h-px flex-1 bg-line" />
                <span aria-hidden="true" className="text-xs font-semibold uppercase tracking-wider text-ink-subtle">or</span>
                <span aria-hidden="true" className="h-px flex-1 bg-line" />
              </div>

              <Button
                variant="secondary"
                size="lg"
                fullWidth
                loading={demoLoading}
                disabled={loading}
                onClick={handleTryDemo}
                leadingIcon={<Compass aria-hidden="true" className="h-4 w-4 text-brand-600" />}
              >
                {demoLoading ? 'Setting up your demo…' : 'Try Demo — No Sign-up Required'}
              </Button>
              <p className="mt-2 text-center text-xs text-ink-subtle">Opens a private, temporary workspace with sample data.</p>

              {/* Quick Demo Access (opt-in only) */}
              {isDemoLoginEnabled() && (
                <div className="mt-6 border-t border-line pt-6">
                  <Button
                    variant="subtle"
                    fullWidth
                    disabled={busy}
                    onClick={handleDemo}
                    leadingIcon={<UserCheck aria-hidden="true" className="h-4 w-4" />}
                  >
                    Continue with Demo Account (Instant Login)
                  </Button>
                </div>
              )}
            </div>
          )}

          {/* Highlights (mobile/tablet only) */}
          <ul className="mt-8 space-y-3 lg:hidden">
            {FEATURES.map(({ icon: Icon, title }) => (
              <li key={title} className="flex items-center gap-2.5 text-sm text-ink-muted">
                <Icon aria-hidden="true" className="h-4 w-4 shrink-0 text-brand-600" />
                <span>{title}</span>
              </li>
            ))}
          </ul>

          {/* Public Contact & Feedback */}
          <div className="mt-8 pt-6 border-t border-line text-center">
            <p className="text-xs text-ink-muted">
              Have questions, feedback, or need support?{' '}
              <button
                type="button"
                onClick={() => setIsFeedbackOpen(true)}
                className="font-semibold text-brand-600 hover:text-brand-700 hover:underline"
              >
                Contact Us
              </button>
            </p>
          </div>
        </div>
      </main>

      {/* Contact & Feedback Modal (Public) */}
      {isFeedbackOpen && (
        <FeedbackModal
          isOpen={isFeedbackOpen}
          onClose={() => setIsFeedbackOpen(false)}
        />
      )}

      {/* Password Reset Modal */}
      {isPasswordResetOpen && (
        <PasswordResetModal
          isOpen={isPasswordResetOpen}
          onClose={() => {
            setIsPasswordResetOpen(false);
            setUrlResetToken(undefined);
          }}
          initialToken={urlResetToken}
        />
      )}
    </div>
  );
};
