import React, { useState, useEffect, useRef } from 'react';
import { KeyRound, X, CheckCircle2, AlertCircle, ArrowRight } from 'lucide-react';
import { api } from '../../api.js';
import { Button, Field, Input, PasswordInput, Spinner, useModalBehavior } from '../ui/index.js';

export interface PasswordResetModalProps {
  isOpen: boolean;
  onClose: () => void;
  initialToken?: string;
}

export const PasswordResetModal: React.FC<PasswordResetModalProps> = ({
  isOpen,
  onClose,
  initialToken,
}) => {
  const [mode, setMode] = useState<'request' | 'reset'>(initialToken ? 'reset' : 'request');
  const [email, setEmail] = useState('');
  const [token, setToken] = useState(initialToken || '');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  const modalRef = useRef<HTMLDivElement>(null);
  useModalBehavior(isOpen, modalRef, onClose);

  useEffect(() => {
    if (initialToken) {
      setMode('reset');
      setToken(initialToken);
    }
  }, [initialToken]);

  useEffect(() => {
    if (isOpen) {
      setError(null);
      setSuccessMessage(null);
    }
  }, [isOpen]);

  const handleRequestReset = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!email.trim() || !email.includes('@')) {
      setError('Please provide a valid email address');
      return;
    }

    setLoading(true);
    try {
      const res = await api.requestPasswordReset(email.trim());
      setSuccessMessage(res.message);
    } catch (err: any) {
      setError(err.message || 'Failed to request password reset');
    } finally {
      setLoading(false);
    }
  };

  const handlePerformReset = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    if (!token.trim()) {
      setError('Reset token is required');
      return;
    }
    if (newPassword.length < 8) {
      setError('Password must be at least 8 characters');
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
                {mode === 'request' ? 'Reset Password' : 'Choose New Password'}
              </h2>
              <p className="text-xs text-ink-muted">
                {mode === 'request'
                  ? 'Enter your registered email to receive a reset link'
                  : 'Enter your reset token and new secure password'}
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

        {successMessage ? (
          <div className="py-6 text-center space-y-3">
            <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-300">
              <CheckCircle2 className="h-6 w-6" />
            </span>
            <p className="text-sm font-medium text-ink">{successMessage}</p>
            <div className="pt-3">
              <Button variant="primary" size="sm" onClick={onClose} className="w-full">
                Back to Sign In
              </Button>
            </div>
          </div>
        ) : mode === 'request' ? (
          <form onSubmit={handleRequestReset} className="space-y-4">
            {error && (
              <div role="alert" className="flex items-center gap-2 rounded-control bg-rose-50 border border-rose-200 p-3 text-xs text-rose-800 dark:bg-rose-950/40 dark:border-rose-900 dark:text-rose-200">
                <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" />
                <span>{error}</span>
              </div>
            )}

            <Field label="Account Email" htmlFor="resetEmail" required>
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

            <div className="flex justify-between items-center text-xs pt-1">
              <button
                type="button"
                onClick={() => setMode('reset')}
                className="text-brand-600 hover:text-brand-700 underline font-medium"
              >
                Already have a reset token?
              </button>
            </div>

            <div className="flex justify-end gap-2.5 pt-2 border-t border-line">
              <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" variant="primary" size="sm" disabled={loading} className="flex items-center gap-1.5">
                {loading ? <Spinner size="sm" /> : <ArrowRight className="h-3.5 w-3.5" />}
                {loading ? 'Sending…' : 'Send Reset Link'}
              </Button>
            </div>
          </form>
        ) : (
          <form onSubmit={handlePerformReset} className="space-y-4">
            {error && (
              <div role="alert" className="flex items-center gap-2 rounded-control bg-rose-50 border border-rose-200 p-3 text-xs text-rose-800 dark:bg-rose-950/40 dark:border-rose-900 dark:text-rose-200">
                <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" />
                <span>{error}</span>
              </div>
            )}

            <Field label="Reset Token" htmlFor="resetToken" required>
              <Input
                id="resetToken"
                type="text"
                value={token}
                onChange={e => setToken(e.target.value)}
                placeholder="Paste token received in email"
                required
              />
            </Field>

            <Field label="New Password" htmlFor="newPassword" required hint="At least 8 characters">
              <PasswordInput
                id="newPassword"
                value={newPassword}
                onChange={e => setNewPassword(e.target.value)}
                placeholder="Enter new password"
                minLength={8}
                required
              />
            </Field>

            <Field label="Confirm New Password" htmlFor="confirmNewPassword" required>
              <PasswordInput
                id="confirmNewPassword"
                value={confirmPassword}
                onChange={e => setConfirmPassword(e.target.value)}
                placeholder="Confirm new password"
                minLength={8}
                required
              />
            </Field>

            <div className="flex justify-between items-center text-xs pt-1">
              <button
                type="button"
                onClick={() => setMode('request')}
                className="text-brand-600 hover:text-brand-700 underline font-medium"
              >
                Need a new token?
              </button>
            </div>

            <div className="flex justify-end gap-2.5 pt-2 border-t border-line">
              <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" variant="primary" size="sm" disabled={loading} className="flex items-center gap-1.5">
                {loading ? <Spinner size="sm" /> : <KeyRound className="h-3.5 w-3.5" />}
                {loading ? 'Resetting…' : 'Update Password'}
              </Button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
};
