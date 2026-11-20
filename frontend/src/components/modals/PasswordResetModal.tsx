import React, { useState, useEffect, useRef } from 'react';
import { KeyRound, X, CheckCircle2, AlertCircle, ArrowRight, ArrowLeft, Mail, RefreshCw } from 'lucide-react';
import { api } from '../../api.js';
import { Button, Field, Input, PasswordInput, Spinner, useModalBehavior, OtpInput } from '../ui/index.js';

export interface PasswordResetModalProps {
  isOpen: boolean;
  onClose: () => void;
  initialToken?: string;
}

type ResetStep = 'email' | 'otp' | 'password' | 'success';

export const PasswordResetModal: React.FC<PasswordResetModalProps> = ({
  isOpen,
  onClose,
  initialToken,
}) => {
  const [step, setStep] = useState<ResetStep>(initialToken ? 'password' : 'email');
  const [email, setEmail] = useState('');
  const [otp, setOtp] = useState('');
  const [token, setToken] = useState(initialToken || '');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');

  const [loading, setLoading] = useState(false);
  const [resending, setResending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);
  const [cooldown, setCooldown] = useState(0);

  const modalRef = useRef<HTMLDivElement>(null);
  useModalBehavior(isOpen, modalRef, onClose);

  useEffect(() => {
    if (initialToken) {
      setStep('password');
      setToken(initialToken);
    }
  }, [initialToken]);

  useEffect(() => {
    if (isOpen) {
      setError(null);
      setSuccessMessage(null);
      if (!initialToken) {
        setStep('email');
        setOtp('');
        setNewPassword('');
        setConfirmPassword('');
      }
    }
  }, [isOpen, initialToken]);

  // Cooldown countdown timer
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

  // Step 1: Request OTP for email
  const handleRequestOtp = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!email.trim() || !email.includes('@')) {
      setError('Please provide a valid email address');
      return;
    }

    setLoading(true);
    try {
      const res = await api.requestPasswordReset(email.trim());
      setCooldown(res.cooldownSeconds || 60);
      setStep('otp');
    } catch (err: any) {
      setError(err.message || 'Failed to request password reset code');
    } finally {
      setLoading(false);
    }
  };

  // Resend OTP
  const handleResendOtp = async () => {
    if (cooldown > 0 || resending) return;
    setError(null);
    setResending(true);
    try {
      const res = await api.resendPasswordResetOtp(email.trim());
      setCooldown(res.cooldownSeconds || 60);
      setOtp('');
    } catch (err: any) {
      setError(err.message || 'Failed to resend code');
    } finally {
      setResending(false);
    }
  };

  // Step 2: Verify 6-digit OTP
  const handleVerifyOtp = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (otp.length !== 6) {
      setError('Please enter the full 6-digit verification code');
      return;
    }

    setLoading(true);
    try {
      const res = await api.verifyPasswordResetOtp(email.trim(), otp.trim());
      setToken(res.resetToken);
      setStep('password');
    } catch (err: any) {
      setError(err.message || 'Failed to verify verification code');
    } finally {
      setLoading(false);
    }
  };

  // Step 3: Update password
  const handleUpdatePassword = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    if (!token.trim()) {
      setError('Reset token is missing. Please restart the password reset process.');
      return;
    }
    if (newPassword.length < 8) {
      setError('Password must be at least 8 characters');
      return;
    }
    if (newPassword.length > 128) {
      setError('Password must not exceed 128 characters');
      return;
    }
    if (newPassword !== confirmPassword) {
      setError('Passwords do not match');
      return;
    }

    setLoading(true);
    try {
      const res = await api.resetPassword(token.trim(), newPassword);
      setSuccessMessage(res.message);
      setStep('success');
    } catch (err: any) {
      setError(err.message || 'Failed to reset password');
    } finally {
      setLoading(false);
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/70 backdrop-blur-sm animate-fade-in">
      <div
        ref={modalRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby="passwordResetModalTitle"
        className="w-full max-w-md rounded-dialog border border-line bg-surface p-6 shadow-dialog text-ink"
      >
        <div className="flex items-center justify-between border-b border-line pb-4 mb-4">
          <div className="flex items-center gap-2.5">
            <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-brand-50 text-brand-600 dark:bg-brand-900/30 dark:text-brand-300">
              <KeyRound className="h-4 w-4" />
            </span>
            <div>
              <h2 id="passwordResetModalTitle" className="text-base font-semibold text-ink">
                {step === 'email' && 'Forgot Password'}
                {step === 'otp' && 'Verify Security Code'}
                {step === 'password' && 'Choose New Password'}
                {step === 'success' && 'Password Changed'}
              </h2>
              <p className="text-xs text-ink-muted">
                {step === 'email' && 'Enter your registered email to receive an OTP code'}
                {step === 'otp' && `Enter the 6-digit code sent to ${email}`}
                {step === 'password' && 'Enter and confirm your new secure password'}
                {step === 'success' && 'Your password has been successfully updated'}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close dialog"
            className="flex h-8 w-8 items-center justify-center rounded-control text-ink-muted hover:bg-surface-sunken hover:text-ink"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {error && (
          <div role="alert" className="mb-4 flex items-center gap-2 rounded-control bg-rose-50 border border-rose-200 p-3 text-xs text-rose-800 dark:bg-rose-950/40 dark:border-rose-900 dark:text-rose-200">
            <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" />
            <span>{error}</span>
          </div>
        )}

        {/* Step 1: Email */}
        {step === 'email' && (
          <form onSubmit={handleRequestOtp} className="space-y-4">
            <Field label="Registered Account Email" htmlFor="resetEmail" required>
              <Input
                id="resetEmail"
                type="email"
                value={email}
                onChange={e => setEmail(e.target.value)}
                placeholder="you@example.com"
                required
                autoFocus
              />
            </Field>

            <div className="flex justify-end gap-2.5 pt-2 border-t border-line">
              <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" variant="primary" size="sm" disabled={loading} className="flex items-center gap-1.5">
                {loading ? <Spinner size="sm" /> : <ArrowRight className="h-3.5 w-3.5" />}
                {loading ? 'Sending Code…' : 'Send Code'}
              </Button>
            </div>
          </form>
        )}

        {/* Step 2: 6-digit OTP */}
        {step === 'otp' && (
          <form onSubmit={handleVerifyOtp} className="space-y-4">
            <div className="rounded-lg bg-surface-sunken p-3 text-xs text-ink-muted flex items-center gap-2">
              <Mail className="h-4 w-4 text-brand-600 shrink-0" />
              <span>We've sent a 6-digit recovery code to <strong className="text-ink">{email}</strong>. It expires in 10 minutes.</span>
            </div>

            <div>
              <label className="block text-xs font-semibold text-ink mb-2">
                Verification Code <span className="text-rose-500">*</span>
              </label>
              <OtpInput
                value={otp}
                onChange={setOtp}
                disabled={loading}
                autoFocus
                onComplete={() => {}}
              />
            </div>

            <div className="flex items-center justify-between text-xs pt-1">
              <button
                type="button"
                onClick={() => setStep('email')}
                className="flex items-center gap-1 text-ink-muted hover:text-ink hover:underline"
              >
                <ArrowLeft className="h-3 w-3" />
                Change email
              </button>

              <button
                type="button"
                onClick={handleResendOtp}
                disabled={cooldown > 0 || resending}
                className="flex items-center gap-1 text-brand-600 hover:text-brand-700 disabled:text-ink-subtle disabled:no-underline font-medium hover:underline"
              >
                <RefreshCw className={`h-3 w-3 ${resending ? 'animate-spin' : ''}`} />
                {cooldown > 0 ? `Resend in ${cooldown}s` : 'Resend Code'}
              </button>
            </div>

            <div className="flex justify-end gap-2.5 pt-2 border-t border-line">
              <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                Cancel
              </Button>
              <Button
                type="submit"
                variant="primary"
                size="sm"
                disabled={loading || otp.length !== 6}
                className="flex items-center gap-1.5"
              >
                {loading ? <Spinner size="sm" /> : <ArrowRight className="h-3.5 w-3.5" />}
                {loading ? 'Verifying…' : 'Verify Code'}
              </Button>
            </div>
          </form>
        )}

        {/* Step 3: New Password */}
        {step === 'password' && (
          <form onSubmit={handleUpdatePassword} className="space-y-4">
            <Field label="New Password" htmlFor="newPassword" required hint="Between 8 and 128 characters">
              <PasswordInput
                id="newPassword"
                value={newPassword}
                onChange={e => setNewPassword(e.target.value)}
                placeholder="Enter new password"
                minLength={8}
                maxLength={128}
                required
                autoFocus
              />
            </Field>

            <Field label="Confirm New Password" htmlFor="confirmNewPassword" required>
              <PasswordInput
                id="confirmNewPassword"
                value={confirmPassword}
                onChange={e => setConfirmPassword(e.target.value)}
                placeholder="Confirm new password"
                minLength={8}
                maxLength={128}
                required
              />
            </Field>

            <div className="flex justify-end gap-2.5 pt-2 border-t border-line">
              <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" variant="primary" size="sm" disabled={loading} className="flex items-center gap-1.5">
                {loading ? <Spinner size="sm" /> : <KeyRound className="h-3.5 w-3.5" />}
                {loading ? 'Updating…' : 'Reset Password'}
              </Button>
            </div>
          </form>
        )}

        {/* Step 4: Success */}
        {step === 'success' && (
          <div className="py-6 text-center space-y-3">
            <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-300">
              <CheckCircle2 className="h-6 w-6" />
            </span>
            <p className="text-sm font-semibold text-ink">Password Updated Successfully</p>
            <p className="text-xs text-ink-muted max-w-xs mx-auto">
              {successMessage || 'Your password has been changed. You can now sign in with your new password.'}
            </p>
            <div className="pt-3">
              <Button variant="primary" size="sm" onClick={onClose} className="w-full">
                Sign In Now
              </Button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
