import React, { useCallback, useEffect, useRef, useState } from 'react';
import { AlertTriangle, CheckCircle2, Lock, RefreshCw } from 'lucide-react';
import { adminApi, type AdminSettingKey } from './adminApi.js';
import { AdminPage } from './AdminPage.js';
import { formatAuditTimestamp } from './adminAuditLogs.js';
import {
  DEMO_ENABLED_HINT,
  INITIAL_SETTINGS_STATE,
  NEW_SESSIONS_ONLY_NOTE,
  SETTING_LABELS,
  createSettingsController,
  describeMinutes,
  hasUnsavedChanges,
  isSaving,
  lastSavedText,
  rangeHint,
  readOnlyFacts,
  type SettingsController,
  type SettingsForm,
  type SettingsPageState,
} from './adminSettings.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CARD, adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 10: Admin Settings - the three application-level settings an administrator may change, read from
 * and saved to GET / PATCH /api/admin/settings. Everything the page knows comes from the backend's response; it shows
 * no setting the backend did not send and offers no control for anything that cannot be changed (those are listed
 * separately, as read-only information).
 *
 * <ul>
 *   <li><b>Editable</b> and <b>read-only</b> are two separate sections with their own headings; the read-only facts have
 *       no inputs at all.</li>
 *   <li><b>Save</b> sends only what changed, once: while a save runs the controls and both buttons are inert (they keep
 *       keyboard focus - aria-disabled, not disabled - and ignore the click), and the controller refuses a second
 *       request anyway. "Settings saved." appears only after the backend answers with the saved values, and the form then
 *       shows exactly those values.</li>
 *   <li><b>Cancel</b> puts the controls back to the saved values.</li>
 *   <li>A refused update shows the backend's message at the top and next to each offending control; what the administrator
 *       typed is kept so it can be corrected. An expired admin session signs the administrator out like every other
 *       admin page (that happens in the shared API client).</li>
 *   <li>Meaning never relies on colour alone: errors have words and an icon, the demo switch has the word On/Off.</li>
 * </ul>
 *
 * UI/UX pass: the same three settings with the same labels, ranges, hints, validation messages and save behaviour (nothing
 * about defaults, limits or persistence changed). Only the presentation did: the form sits in a readable column, buttons
 * and fields use the shared admin styles, and secondary text is readable on the dark cards.
 */

const INPUT =
  'block h-10 w-full sm:w-40 rounded-control border bg-slate-950 px-3 text-base text-white sm:text-sm ' +
  'placeholder:text-slate-400 hover:border-slate-500 focus-visible:border-brand-400 aria-disabled:opacity-60';

export interface AdminSettingsViewProps {
  state: SettingsPageState;
  onEdit: <K extends AdminSettingKey>(key: K, value: SettingsForm[K]) => void;
  onSave: () => void;
  onCancel: () => void;
  onRetry: () => void;
}

/** Everything below the page header. Pure props in, markup out - the container owns the requests. */
export const AdminSettingsView: React.FC<AdminSettingsViewProps> = ({ state, onEdit, onSave, onCancel, onRetry }) => {
  if (state.load === 'loading' && state.saved === null) {
    return (
      <div role="status" className={`${ADMIN_CARD} max-w-3xl p-4 sm:p-5`}>
        <p className="text-sm font-semibold">Loading settings...</p>
        <p className="mt-1 text-sm text-slate-400">The current settings are being read from the server.</p>
      </div>
    );
  }

  if (state.load === 'error' || state.saved === null || state.form === null) {
    return (
      <div role="alert" className="max-w-3xl rounded-card border border-rose-500/30 bg-rose-500/10 p-4 sm:p-5">
        <p className="flex items-center gap-2 text-sm font-semibold text-rose-200">
          <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
          Could not load settings
        </p>
        <p className="mt-1 text-sm text-rose-200">{state.loadError}</p>
        <p className="mt-2 text-sm text-slate-300">Nothing is shown because the current settings could not be read.</p>
        <button type="button" onClick={onRetry} className={adminButton('secondary', 'md', 'mt-3')}>
          Try again
        </button>
      </div>
    );
  }

  const { saved, form, fieldErrors } = state;
  const saving = isSaving(state);
  const dirty = hasUnsavedChanges(state);
  const facts = readOnlyFacts(saved.readOnly);
  const lifeRange = saved.limits.demoMaxLifetimeMinutes;
  const idleRange = saved.limits.demoInactivityTimeoutMinutes;

  return (
    <div className="max-w-3xl space-y-6">
      <section aria-labelledby="settings-editable-heading" className={`${ADMIN_CARD} p-4 sm:p-6`}>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="settings-editable-heading" className="text-base font-semibold">
            Editable settings
          </h2>
          <p className="text-sm text-slate-400">{lastSavedText(saved.updatedAt, formatAuditTimestamp)}</p>
        </div>
        <p className="mt-1 text-sm text-slate-300">{NEW_SESSIONS_ONLY_NOTE}</p>

        <form
          className="mt-5 space-y-6"
          noValidate
          aria-busy={saving}
          onSubmit={e => {
            // Enter in a field submits the form; it must go through the same single-flight save as the button
            // (and, like the button, does nothing while a save runs or when there is nothing to save).
            e.preventDefault();
            if (!saving && dirty) onSave();
          }}
        >
          {state.save.status === 'error' && (
            <div role="alert" className="flex items-start gap-2.5 rounded-card border border-rose-500/30 bg-rose-500/10 p-3.5">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-rose-200" aria-hidden="true" />
              <div>
                <p className="text-sm font-semibold text-rose-200">Settings were not saved</p>
                <p className="mt-0.5 text-sm text-rose-200">{state.save.message}</p>
              </div>
            </div>
          )}

          {/* ---- Public demo on/off ---- */}
          <fieldset className="space-y-2">
            <legend className="text-sm font-semibold text-slate-100">{SETTING_LABELS.demoEnabled}</legend>
            <label className="flex cursor-pointer items-center gap-3 text-sm">
              <input
                id="setting-demoEnabled"
                type="checkbox"
                role="switch"
                className="h-5 w-5 rounded border-slate-600 bg-slate-950 accent-brand-500"
                checked={form.demoEnabled}
                aria-disabled={saving}
                aria-describedby="setting-demoEnabled-hint"
                aria-invalid={fieldErrors.demoEnabled ? true : undefined}
                onChange={e => {
                  if (!saving) onEdit('demoEnabled', e.target.checked);
                }}
              />
              <span>
                Allow new demo sessions: <strong>{form.demoEnabled ? 'On' : 'Off'}</strong>
              </span>
            </label>
            <p id="setting-demoEnabled-hint" className="text-sm text-slate-400">
              {DEMO_ENABLED_HINT}
            </p>
            {fieldErrors.demoEnabled && <FieldError id="setting-demoEnabled-error" message={fieldErrors.demoEnabled} />}
          </fieldset>

          {/* ---- Maximum lifetime ---- */}
          <MinutesField
            id="setting-demoMaxLifetimeMinutes"
            label={SETTING_LABELS.demoMaxLifetimeMinutes}
            description="The longest a new demo session can last, however active it is."
            hint={rangeHint(lifeRange)}
            value={form.demoMaxLifetimeMinutes}
            error={fieldErrors.demoMaxLifetimeMinutes}
            disabled={saving}
            onChange={value => onEdit('demoMaxLifetimeMinutes', value)}
          />

          {/* ---- Inactivity timeout ---- */}
          <MinutesField
            id="setting-demoInactivityTimeoutMinutes"
            label={SETTING_LABELS.demoInactivityTimeoutMinutes}
            description="How long a new demo session can sit idle before it expires. It cannot be longer than the maximum session lifetime."
            hint={rangeHint(idleRange)}
            value={form.demoInactivityTimeoutMinutes}
            error={fieldErrors.demoInactivityTimeoutMinutes}
            disabled={saving}
            onChange={value => onEdit('demoInactivityTimeoutMinutes', value)}
          />

          <div className="flex flex-wrap items-center gap-3 border-t border-slate-800 pt-5">
            <button
              type="submit"
              // aria-disabled, not disabled: the button keeps keyboard focus while a save runs, and the click is ignored.
              aria-disabled={saving || !dirty}
              className={adminButton('primary')}
              onClick={e => {
                if (saving || !dirty) e.preventDefault();
              }}
            >
              {saving && <RefreshCw className="h-4 w-4 animate-spin" aria-hidden="true" />}
              {saving ? 'Saving...' : 'Save changes'}
            </button>
            <button
              type="button"
              aria-disabled={saving || !dirty}
              className={adminButton('secondary')}
              onClick={() => {
                if (!saving && dirty) onCancel();
              }}
            >
              Cancel
            </button>

            <p className="text-sm text-slate-300" role="status" aria-live="polite">
              {saving && 'Saving your changes...'}
              {!saving && state.save.status === 'saved' && (
                <span className="inline-flex items-center gap-1.5 font-semibold text-emerald-300">
                  <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
                  Settings saved.
                </span>
              )}
              {!saving && state.save.status !== 'saved' && dirty && 'You have unsaved changes.'}
            </p>
          </div>
        </form>
      </section>

      <section aria-labelledby="settings-readonly-heading" className="rounded-card border border-slate-800 bg-slate-900/60 p-4 sm:p-6">
        <h2 id="settings-readonly-heading" className="flex items-center gap-2 text-base font-semibold">
          <Lock className="h-4 w-4 text-slate-400" aria-hidden="true" />
          Read-only information
        </h2>
        <p className="mt-1 text-sm text-slate-300">
          These are fixed by the application and cannot be changed here. They are shown only so the settings above can be understood in context.
        </p>
        {facts.length > 0 ? (
          <dl className="mt-4 space-y-2.5 text-sm">
            {facts.map(fact => (
              <div key={fact.key} className="flex flex-col sm:flex-row sm:gap-2">
                <dt className="text-slate-400">{fact.label}</dt>
                <dd className="text-slate-100">{fact.value}</dd>
              </div>
            ))}
          </dl>
        ) : (
          <p className="mt-3 text-sm text-slate-400">No read-only information was reported by the server.</p>
        )}
      </section>
    </div>
  );
};

const FieldError: React.FC<{ id: string; message: string }> = ({ id, message }) => (
  <p id={id} className="flex items-start gap-1.5 text-sm font-semibold text-rose-300">
    <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
    <span>{message}</span>
  </p>
);

interface MinutesFieldProps {
  id: string;
  label: string;
  description: string;
  hint: string;
  value: string;
  error: string | undefined;
  disabled: boolean;
  onChange: (value: string) => void;
}

const MinutesField: React.FC<MinutesFieldProps> = ({ id, label, description, hint, value, error, disabled, onChange }) => {
  const describedBy = [`${id}-description`, `${id}-hint`, error ? `${id}-error` : null].filter(Boolean).join(' ');
  const minutes = /^\d{1,6}$/.test(value.trim()) ? describeMinutes(Number(value.trim())) : null;
  return (
    <div className="space-y-1.5">
      <label htmlFor={id} className="block text-sm font-semibold text-slate-100">
        {label} <span className="font-normal text-slate-400">(minutes)</span>
      </label>
      <p id={`${id}-description`} className="text-sm text-slate-300">
        {description}
      </p>
      <div className="flex flex-wrap items-center gap-3">
        <input
          id={id}
          type="text"
          inputMode="numeric"
          autoComplete="off"
          className={`${INPUT} ${error ? 'border-rose-500' : 'border-slate-600'}`}
          value={value}
          // readOnly while saving (not disabled): the field keeps focus and the administrator's place.
          readOnly={disabled}
          aria-disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
          onChange={e => {
            if (!disabled) onChange(e.target.value);
          }}
        />
        {minutes && <span className="text-sm text-slate-300">= {minutes}</span>}
      </div>
      <p id={`${id}-hint`} className="text-sm text-slate-400">
        {hint}
      </p>
      {error && <FieldError id={`${id}-error`} message={error} />}
    </div>
  );
};

export interface AdminSettingsPageProps {
  onNavigate: (section: AdminSection) => void;
}

export const AdminSettingsPage: React.FC<AdminSettingsPageProps> = ({ onNavigate }) => {
  const [state, setState] = useState<SettingsPageState>(INITIAL_SETTINGS_STATE);
  const controller = useRef<SettingsController | null>(null);

  // One load when the page opens. The controller allows a single request at a time and ignores a response that arrives
  // after the page was left (no state update on an unmounted page, including React StrictMode's first, discarded mount).
  useEffect(() => {
    const created = createSettingsController({
      load: () => adminApi.getSettings(),
      update: patch => adminApi.updateSettings(patch),
      onChange: setState,
    });
    controller.current = created;
    created.load();
    return () => {
      created.dispose();
      controller.current = null;
    };
  }, []);

  const edit = useCallback(<K extends AdminSettingKey>(key: K, value: SettingsForm[K]) => {
    controller.current?.edit(key, value);
  }, []);
  const save = useCallback(() => {
    controller.current?.save();
  }, []);
  const cancel = useCallback(() => {
    controller.current?.cancel();
  }, []);
  const retry = useCallback(() => {
    controller.current?.load();
  }, []);

  return (
    <AdminPage title="Settings" section="settings" onNavigate={onNavigate}>
      <AdminSettingsView state={state} onEdit={edit} onSave={save} onCancel={cancel} onRetry={retry} />
    </AdminPage>
  );
};
