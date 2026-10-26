import React, { useMemo, useState } from 'react';
import { AlertTriangle, Ban, Check, Trash2 } from 'lucide-react';
import type { AdminUserSummary } from './adminApi.js';
import { BAN_DURATION_PRESETS, customDurationToMinutes, validateBanMinutes } from './banDuration.js';
import { formatDateTime } from './adminFormat.js';
import { Alert } from '../components/ui/Alert.js';
import { buttonClasses } from '../components/ui/Button.js';
import { cn } from '../components/ui/cn.js';
import { Dialog } from '../components/ui/Dialog.js';
import { Field, Input, Select } from '../components/ui/Field.js';
import { Spinner } from '../components/ui/Spinner.js';

// TIMEFLOW-FIX-30 Stage 2: every destructive/state-changing admin action goes through one of
// these - never a bare button click alone - per "Confirmation UI" and "Delete Account".
//
// UI/UX pass: the same three confirmations, with the same wording, buttons and rules (the ban duration is validated, a
// delete needs the username typed exactly). They now sit in the shared Dialog: role="dialog" with a name, focus moves in
// and returns to the button that opened it, Tab stays inside, Escape and the close button cancel (not while the action is
// running), and on a phone they are bottom sheets. A failed action shows its message inside the dialog, where the person
// is looking, instead of in a bar at the bottom of the page.

/**
 * The shared Dialog, wrapped in memo. Dialog uses hooks; admin tests that expand a component into the host elements it
 * renders (to press its Cancel / confirm buttons) can only do that with hook-free components, so the dialog is an opaque
 * boundary for them and the buttons are passed as its children.
 */
const ModalDialog = React.memo(Dialog);

const ACTIONS_ROW = 'mt-5 flex flex-col-reverse gap-2 sm:flex-row sm:justify-end';

const Busy: React.FC = () => <Spinner size="sm" />;

// ---- Ban modal: duration presets + custom, with a live preview of the resulting expiry ----

interface BanModalProps {
  user: AdminUserSummary;
  busy: boolean;
  /** The message from a failed attempt, shown inside the dialog. */
  error?: string;
  onClose: () => void;
  onConfirm: (minutes: number) => void;
}

export const BanModal: React.FC<BanModalProps> = ({ user, busy, error, onClose, onConfirm }) => {
  const [selectedMinutes, setSelectedMinutes] = useState<number | 'custom'>(BAN_DURATION_PRESETS[1].minutes);
  const [customAmount, setCustomAmount] = useState('1');
  const [customUnit, setCustomUnit] = useState<'hours' | 'days'>('days');

  const minutes = selectedMinutes === 'custom'
    ? customDurationToMinutes(Number(customAmount), customUnit)
    : selectedMinutes;

  const validationError = validateBanMinutes(minutes);
  const previewUntil = useMemo(() => new Date(Date.now() + minutes * 60_000), [minutes]);

  const choice = (selected: boolean) =>
    cn(
      'inline-flex h-10 items-center justify-center gap-1.5 rounded-control border px-2 text-sm font-semibold transition-colors',
      selected ? 'border-brand-600 bg-brand-50 text-brand-800 ring-1 ring-brand-600' : 'border-line-strong bg-surface text-ink-soft hover:bg-surface-sunken'
    );

  return (
    <ModalDialog
      open
      onClose={onClose}
      dismissible={!busy}
      size="md"
      icon={<Ban />}
      title={`Temporarily ban ${user.username}?`}
      description="They won't be able to sign in or use their account until the ban expires. You can unban them early at any time."
    >
      {error && <Alert tone="danger" className="mb-4">{error}</Alert>}

      <div role="group" aria-label="Ban duration" className="grid grid-cols-3 gap-2">
        {BAN_DURATION_PRESETS.map(preset => (
          <button key={preset.label} type="button" aria-pressed={selectedMinutes === preset.minutes} onClick={() => setSelectedMinutes(preset.minutes)} className={choice(selectedMinutes === preset.minutes)}>
            {selectedMinutes === preset.minutes && <Check aria-hidden="true" className="h-4 w-4" />}
            {preset.label}
          </button>
        ))}
        <button type="button" aria-pressed={selectedMinutes === 'custom'} onClick={() => setSelectedMinutes('custom')} className={choice(selectedMinutes === 'custom')}>
          {selectedMinutes === 'custom' && <Check aria-hidden="true" className="h-4 w-4" />}
          Custom
        </button>
      </div>

      {selectedMinutes === 'custom' && (
        <div className="mt-3 grid grid-cols-[7rem_1fr] gap-3">
          <Field label="Length">
            <Input type="number" inputMode="numeric" min={1} value={customAmount} onChange={e => setCustomAmount(e.target.value)} />
          </Field>
          <Field label="Unit">
            <Select value={customUnit} onChange={e => setCustomUnit(e.target.value as 'hours' | 'days')}>
              <option value="hours">Hours</option>
              <option value="days">Days</option>
            </Select>
          </Field>
        </div>
      )}

      <p role="status" className="mt-4 rounded-control border border-line bg-surface-sunken px-3 py-2.5 text-sm text-ink-muted">
        {validationError ? (
          <span className="font-medium text-rose-700">{validationError}</span>
        ) : (
          <>Ban will be in effect until <span className="font-semibold text-ink">{formatDateTime(previewUntil.toISOString())}</span>.</>
        )}
      </p>

      <div className={ACTIONS_ROW}>
        <button type="button" onClick={onClose} disabled={busy} className={cn(buttonClasses('secondary'), 'sm:min-w-28')}>
          Cancel
        </button>
        <button type="button" onClick={() => onConfirm(minutes)} disabled={busy || !!validationError} className={cn(buttonClasses('warning'), 'sm:min-w-28')}>
          {busy && <Busy />}
          {busy ? 'Banning...' : 'Confirm ban'}
        </button>
      </div>
    </ModalDialog>
  );
};

// ---- Generic confirm modal: unban / disable / enable (and ending a demo session, cleaning up demos) ----

interface ConfirmModalProps {
  title: string;
  description: string;
  confirmLabel: string;
  tone?: 'default' | 'warning';
  busy: boolean;
  /** The message from a failed attempt, shown inside the dialog. */
  error?: string;
  onClose: () => void;
  onConfirm: () => void;
}

export const ConfirmModal: React.FC<ConfirmModalProps> = ({ title, description, confirmLabel, tone = 'default', busy, error, onClose, onConfirm }) => (
  <ModalDialog
    open
    onClose={onClose}
    dismissible={!busy}
    closeOnBackdrop
    role="alertdialog"
    size="sm"
    icon={tone === 'warning' ? <AlertTriangle /> : undefined}
    title={title}
    description={description}
  >
    {error && <Alert tone="danger" className="mb-4">{error}</Alert>}
    <div className={ACTIONS_ROW}>
      <button type="button" onClick={onClose} disabled={busy} className={cn(buttonClasses('secondary'), 'sm:flex-1')}>
        Cancel
      </button>
      <button type="button" onClick={onConfirm} disabled={busy} className={cn(buttonClasses(tone === 'warning' ? 'warning' : 'primary'), 'sm:flex-1')}>
        {busy && <Busy />}
        {busy ? 'Working...' : confirmLabel}
      </button>
    </div>
  </ModalDialog>
);

// ---- Delete modal: strong, explicit confirmation (type the username) ----

interface DeleteModalProps {
  user: AdminUserSummary;
  busy: boolean;
  /** The message from a failed attempt, shown inside the dialog. */
  error?: string;
  onClose: () => void;
  onConfirm: () => void;
}

export const DeleteModal: React.FC<DeleteModalProps> = ({ user, busy, error, onClose, onConfirm }) => {
  const [typed, setTyped] = useState('');
  const matches = typed.trim() === user.username;

  return (
    <ModalDialog
      open
      onClose={onClose}
      dismissible={!busy}
      role="alertdialog"
      size="md"
      icon={<AlertTriangle />}
      title={`Permanently delete ${user.username}?`}
      description={
        <>
          This <strong className="font-semibold text-rose-700">cannot be undone</strong>. Their account and every
          TimeFlow record they own - tasks, timetable, time records, roadmaps, learning areas, categories,
          holiday schedules and settings - will be permanently deleted. No other user's data is affected.
        </>
      }
    >
      {error && <Alert tone="danger" className="mb-4">{error}</Alert>}

      <Field
        label={
          <>
            Type <span className="rounded bg-surface-sunken px-1 py-0.5 font-mono text-[0.9em] text-ink ring-1 ring-line">{user.username}</span> to confirm
          </>
        }
        hint="This is the same username shown above. It must match exactly."
      >
        <Input value={typed} onChange={e => setTyped(e.target.value)} placeholder={user.username} autoComplete="off" autoCapitalize="none" spellCheck={false} />
      </Field>

      <div className={ACTIONS_ROW}>
        <button type="button" onClick={onClose} disabled={busy} className={cn(buttonClasses('secondary'), 'sm:min-w-28')}>
          Cancel
        </button>
        <button type="button" onClick={onConfirm} disabled={busy || !matches} className={buttonClasses('danger')}>
          {busy ? <Busy /> : <Trash2 aria-hidden="true" className="h-4 w-4" />}
          {busy ? 'Deleting...' : 'Delete permanently'}
        </button>
      </div>
    </ModalDialog>
  );
};
