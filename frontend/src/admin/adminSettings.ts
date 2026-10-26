import type {
  AdminSettingKey,
  AdminSettings,
  AdminSettingsLimits,
  AdminSettingsPatch,
  AdminSettingsValues,
} from './adminApi.js';

/**
 * TIMEFLOW-FIX-30 Stage 10: the pure, React-free logic behind the Admin Settings page - the form model, the checks that
 * run before a request is sent, how a refused update is read, the view-state shape, and the small controller that owns
 * "one request at a time". Kept out of the component (the same split as adminDemos.ts / adminSystemHealth.ts) so every
 * rule is unit tested without a DOM.
 *
 * <h3>The backend is the authority</h3>
 * {@link validateForm} only saves the administrator a round trip: it applies the limits the backend itself published
 * in its last response, with the backend's own wording, and nothing about it is trusted - the backend validates every
 * update again and its messages are shown when it refuses one. The page never claims a setting was saved until the
 * backend has answered with the saved values, and it re-displays exactly what the backend answered.
 *
 * <h3>Only what exists is shown</h3>
 * There are three editable settings and nothing else. Nothing is invented: the limits, defaults and read-only figures
 * all come from the backend's response, and a response that is missing the parts needed to edit safely is treated as
 * unusable rather than guessed at.
 */

export const SETTING_KEYS: readonly AdminSettingKey[] = ['demoEnabled', 'demoMaxLifetimeMinutes', 'demoInactivityTimeoutMinutes'];

/** The words used for each setting, shared by the form, the messages and the tests. */
export const SETTING_LABELS: Record<AdminSettingKey, string> = {
  demoEnabled: 'Public demo',
  demoMaxLifetimeMinutes: 'Maximum session lifetime',
  demoInactivityTimeoutMinutes: 'Inactivity timeout',
};

export type FieldErrors = Partial<Record<AdminSettingKey, string>>;

// ---- the form ---------------------------------------------------------------------------------

/**
 * What the controls hold. The two minute values are kept as the text the administrator typed - not as numbers - so a
 * half-typed, empty or non-numeric entry can be shown and explained instead of being silently coerced.
 */
export interface SettingsForm {
  demoEnabled: boolean;
  demoMaxLifetimeMinutes: string;
  demoInactivityTimeoutMinutes: string;
}

export function formFromSettings(values: AdminSettingsValues): SettingsForm {
  return {
    demoEnabled: values.demoEnabled,
    demoMaxLifetimeMinutes: String(values.demoMaxLifetimeMinutes),
    demoInactivityTimeoutMinutes: String(values.demoInactivityTimeoutMinutes),
  };
}

/**
 * The whole number of minutes the text stands for, or null. Only plain digits count: no sign, decimal point, exponent,
 * separator or unit, so "60.5", "1e2", "-5", "+5" and "60 min" are all refused rather than interpreted.
 */
export function parseMinutes(text: string): number | null {
  const trimmed = text.trim();
  if (!/^\d{1,6}$/.test(trimmed)) return null;
  return Number(trimmed);
}

function minutesMatch(text: string, saved: number): boolean {
  return parseMinutes(text) === saved;
}

/** True when anything in the form differs from the saved values (an unparseable entry counts as a difference). */
export function isDirty(form: SettingsForm, saved: AdminSettingsValues): boolean {
  return (
    form.demoEnabled !== saved.demoEnabled ||
    !minutesMatch(form.demoMaxLifetimeMinutes, saved.demoMaxLifetimeMinutes) ||
    !minutesMatch(form.demoInactivityTimeoutMinutes, saved.demoInactivityTimeoutMinutes)
  );
}

/** The wording of the backend's range rule - the same sentence, so a message reads the same wherever it comes from. */
export function rangeMessage(label: string, min: number, max: number): string {
  return `${label} must be a whole number of minutes between ${min} and ${max}`;
}

/**
 * What is wrong with the form, using the limits the backend published. Empty when it can be sent. Mirrors the
 * backend's rules and wording (including "the inactivity timeout cannot be longer than the lifetime"), but is only a
 * convenience - the backend decides.
 */
export function validateForm(form: SettingsForm, limits: AdminSettingsLimits): FieldErrors {
  const errors: FieldErrors = {};
  const lifetime = parseMinutes(form.demoMaxLifetimeMinutes);
  const inactivity = parseMinutes(form.demoInactivityTimeoutMinutes);
  const lifeRange = limits.demoMaxLifetimeMinutes;
  const idleRange = limits.demoInactivityTimeoutMinutes;

  const lifetimeOk = lifetime !== null && lifetime >= lifeRange.min && lifetime <= lifeRange.max;
  const inactivityOk = inactivity !== null && inactivity >= idleRange.min && inactivity <= idleRange.max;

  if (!lifetimeOk) {
    errors.demoMaxLifetimeMinutes = rangeMessage(SETTING_LABELS.demoMaxLifetimeMinutes, lifeRange.min, lifeRange.max);
  }
  if (!inactivityOk) {
    errors.demoInactivityTimeoutMinutes = rangeMessage(SETTING_LABELS.demoInactivityTimeoutMinutes, idleRange.min, idleRange.max);
  }
  if (lifetimeOk && inactivityOk && inactivity > lifetime) {
    errors.demoInactivityTimeoutMinutes = `${SETTING_LABELS.demoInactivityTimeoutMinutes} cannot be longer than the maximum session lifetime (${lifetime} minutes)`;
  }
  return errors;
}

/**
 * The partial update for a (valid) form: only the settings that differ from what is saved, so the request never
 * carries - and so can never overwrite - a setting the administrator did not change. Null when nothing differs.
 */
export function patchFromForm(form: SettingsForm, saved: AdminSettingsValues): AdminSettingsPatch | null {
  const patch: AdminSettingsPatch = {};
  if (form.demoEnabled !== saved.demoEnabled) patch.demoEnabled = form.demoEnabled;
  const lifetime = parseMinutes(form.demoMaxLifetimeMinutes);
  if (lifetime !== null && lifetime !== saved.demoMaxLifetimeMinutes) patch.demoMaxLifetimeMinutes = lifetime;
  const inactivity = parseMinutes(form.demoInactivityTimeoutMinutes);
  if (inactivity !== null && inactivity !== saved.demoInactivityTimeoutMinutes) patch.demoInactivityTimeoutMinutes = inactivity;
  return Object.keys(patch).length === 0 ? null : patch;
}

// ---- wording ----------------------------------------------------------------------------------

/** "45 minutes", "1 hour", "2 hours", "1 hour 30 minutes" - the minute counts in the form, read as people say them. */
export function describeMinutes(minutes: number): string {
  if (!Number.isFinite(minutes) || minutes < 0) return 'unknown';
  const whole = Math.floor(minutes);
  const hours = Math.floor(whole / 60);
  const rest = whole % 60;
  const hoursText = hours === 0 ? '' : `${hours} ${hours === 1 ? 'hour' : 'hours'}`;
  const restText = rest === 0 && hours > 0 ? '' : `${rest} ${rest === 1 ? 'minute' : 'minutes'}`;
  return [hoursText, restText].filter(Boolean).join(' ');
}

/** "Allowed range: 15 to 480 minutes. Default: 120 minutes (2 hours)." - the spelled-out form only where it adds something. */
export function rangeHint(range: { min: number; max: number; defaultValue: number }): string {
  const spelled = describeMinutes(range.defaultValue);
  const plain = `${range.defaultValue} ${range.defaultValue === 1 ? 'minute' : 'minutes'}`;
  const def = spelled === plain || spelled === 'unknown' ? plain : `${plain} (${spelled})`;
  return `Allowed range: ${range.min} to ${range.max} minutes. Default: ${def}.`;
}

export const DEMO_ENABLED_HINT =
  'On: visitors can start a new demo session. Off: the server refuses every new demo start; demos that are already running continue until they expire.';

export const NEW_SESSIONS_ONLY_NOTE =
  'A saved change applies to demo sessions created from then on. Demo sessions that already exist keep the limits they were created with.';

/** "Last saved 14 Oct 2026, 09:12:05" / "Never saved - the built-in defaults are in use." */
export function lastSavedText(updatedAt: string | null | undefined, format: (iso: string) => string): string {
  return typeof updatedAt === 'string' && updatedAt !== '' ? `Last saved ${format(updatedAt)}` : 'Never saved - the built-in defaults are in use.';
}

/** "At most 10 demo starts per 60 minutes per visitor address." - the Stage 4 limit, shown read-only. */
export function demoStartLimitText(max: number | undefined, windowMinutes: number | undefined): string | null {
  if (typeof max !== 'number' || typeof windowMinutes !== 'number' || !Number.isFinite(max) || !Number.isFinite(windowMinutes)) return null;
  return `At most ${max} ${max === 1 ? 'demo start' : 'demo starts'} per ${describeMinutes(windowMinutes)} per visitor address`;
}

export interface ReadOnlyFact {
  key: string;
  label: string;
  value: string;
}

/** The read-only facts that the backend actually reported, in a fixed order; a fact it did not send is simply absent. */
export function readOnlyFacts(readOnly: AdminSettings['readOnly']): ReadOnlyFact[] {
  const facts: ReadOnlyFact[] = [];
  if (!readOnly) return facts;
  if (typeof readOnly.demoCleanupIntervalMinutes === 'number') {
    facts.push({
      key: 'cleanup',
      label: 'Expired demo sessions are removed every',
      value: describeMinutes(readOnly.demoCleanupIntervalMinutes),
    });
  }
  if (typeof readOnly.demoExpiringSoonThresholdMinutes === 'number') {
    facts.push({
      key: 'expiring-soon',
      label: 'A demo session is flagged "expiring soon" when it has',
      value: `${describeMinutes(readOnly.demoExpiringSoonThresholdMinutes)} or less left`,
    });
  }
  const startLimit = demoStartLimitText(readOnly.demoStartMaxPerWindow, readOnly.demoStartWindowMinutes);
  if (startLimit) {
    facts.push({ key: 'start-limit', label: 'Demo start rate limit', value: startLimit });
  }
  return facts;
}

// ---- reading a response ---------------------------------------------------------------------------

function isRange(value: unknown): boolean {
  if (value === null || typeof value !== 'object') return false;
  const r = value as { min?: unknown; max?: unknown; defaultValue?: unknown };
  return (
    typeof r.min === 'number' && Number.isFinite(r.min) &&
    typeof r.max === 'number' && Number.isFinite(r.max) &&
    typeof r.defaultValue === 'number' && Number.isFinite(r.defaultValue)
  );
}

/**
 * True only for a body this page can edit safely: the three values with the right types and the two limits the
 * validation messages are built from. Anything else is "a response this page could not understand", not something to guess at.
 */
export function isSettingsResponse(value: unknown): value is AdminSettings {
  if (value === null || typeof value !== 'object') return false;
  const v = value as { settings?: unknown; limits?: unknown };
  if (v.settings === null || typeof v.settings !== 'object') return false;
  const s = v.settings as Record<string, unknown>;
  if (typeof s.demoEnabled !== 'boolean') return false;
  if (typeof s.demoMaxLifetimeMinutes !== 'number' || !Number.isFinite(s.demoMaxLifetimeMinutes)) return false;
  if (typeof s.demoInactivityTimeoutMinutes !== 'number' || !Number.isFinite(s.demoInactivityTimeoutMinutes)) return false;
  if (v.limits === null || typeof v.limits !== 'object') return false;
  const l = v.limits as Record<string, unknown>;
  return isRange(l.demoMaxLifetimeMinutes) && isRange(l.demoInactivityTimeoutMinutes);
}

/**
 * The error a refused update (HTTP 400) is turned into: the backend's message, plus - for the settings it names - the
 * message to show next to that control. Only messages for the three known settings are kept, and only when they are text.
 */
export class AdminSettingsValidationError extends Error {
  readonly fieldErrors: FieldErrors;

  constructor(message: string, fieldErrors: FieldErrors) {
    super(message);
    this.name = 'AdminSettingsValidationError';
    this.fieldErrors = fieldErrors;
  }
}

export const REFUSED_FALLBACK = 'The server did not accept these settings.';

/** Reads a 400 response from the settings endpoint. Never throws; an unreadable body still gives a usable error. */
export async function settingsValidationErrorFrom(res: Response): Promise<AdminSettingsValidationError> {
  let message = REFUSED_FALLBACK;
  const fieldErrors: FieldErrors = {};
  try {
    const data: unknown = await res.json();
    if (data !== null && typeof data === 'object') {
      const body = data as { error?: unknown; fields?: unknown };
      if (typeof body.error === 'string' && body.error.trim() !== '') message = body.error.trim();
      if (body.fields !== null && typeof body.fields === 'object') {
        const fields = body.fields as Record<string, unknown>;
        for (const key of SETTING_KEYS) {
          const text = fields[key];
          if (typeof text === 'string' && text.trim() !== '') fieldErrors[key] = text.trim();
        }
      }
    }
  } catch {
    // No usable JSON body - the fallback message stands.
  }
  return new AdminSettingsValidationError(message, fieldErrors);
}

// ---- page state ---------------------------------------------------------------------------------

export type SaveState =
  | { status: 'idle' }
  | { status: 'saving' }
  /** Only ever set after the backend answered with the saved values. */
  | { status: 'saved' }
  | { status: 'error'; message: string };

export interface SettingsPageState {
  /** loading = the first load (or a retry) is running; error = it failed and nothing can be edited. */
  load: 'loading' | 'ready' | 'error';
  loadError: string | null;
  /** The last response the backend gave - what is actually saved. Null until the first successful load. */
  saved: AdminSettings | null;
  /** The controls. Null until the first successful load. */
  form: SettingsForm | null;
  /** Per-setting problems: from the pre-send check or from the backend's refusal. */
  fieldErrors: FieldErrors;
  save: SaveState;
}

export const INITIAL_SETTINGS_STATE: SettingsPageState = {
  load: 'loading',
  loadError: null,
  saved: null,
  form: null,
  fieldErrors: {},
  save: { status: 'idle' },
};

export const LOAD_ERROR_FALLBACK = 'Failed to load settings';
export const SAVE_ERROR_FALLBACK = 'Failed to save settings';
export const UNEXPECTED_RESPONSE = 'The server sent a response this page could not understand.';
export const FIX_FIELDS_MESSAGE = 'Some settings are not valid. Fix the highlighted settings and try again.';
export const NOTHING_TO_SAVE = 'There are no changes to save.';

export function hasUnsavedChanges(state: SettingsPageState): boolean {
  return state.form !== null && state.saved !== null && isDirty(state.form, state.saved.settings);
}

export function isSaving(state: SettingsPageState): boolean {
  return state.save.status === 'saving';
}

// ---- the controller -----------------------------------------------------------------------------

export interface SettingsControllerDeps {
  /** Performs the one GET. */
  load: () => Promise<AdminSettings>;
  /** Performs one PATCH and resolves with the settings as the backend now holds them. */
  update: (patch: AdminSettingsPatch) => Promise<AdminSettings>;
  /** Called with every new state. */
  onChange: (state: SettingsPageState) => void;
}

export interface SettingsController {
  /** Loads (or reloads) the settings. False - and nothing sent - while a load or a save is running, or once disposed. */
  load(): boolean;
  /** Changes one control. False while saving, before the first load, or once disposed. */
  edit<K extends AdminSettingKey>(key: K, value: SettingsForm[K]): boolean;
  /** Puts the controls back to the saved values and clears the messages. False while saving. */
  cancel(): boolean;
  /**
   * Sends the changed settings. Returns false - and sends nothing - when a save is already running, there is nothing to
   * save, the form fails the pre-send check, or the controller is disposed: a second click, an Enter key press and a
   * second trigger in the same tick can never produce a second request.
   */
  save(): boolean;
  /** After this no request is started and no late response changes anything (the page was left). */
  dispose(): void;
  state(): SettingsPageState;
}

/**
 * Owns the page's rules about requests: at most one is in flight (a load or a save), a failed save keeps what the
 * administrator typed so it can be corrected, a successful save re-displays what the backend confirmed, and a response
 * that arrives after the page was left is ignored. There is no timer: nothing is reloaded or saved unless the
 * administrator asks.
 */
export function createSettingsController(deps: SettingsControllerDeps): SettingsController {
  let current: SettingsPageState = INITIAL_SETTINGS_STATE;
  let busy = false;
  let disposed = false;

  const set = (next: SettingsPageState) => {
    current = next;
    deps.onChange(next);
  };

  const start = <T>(run: () => Promise<T>): Promise<T> => {
    try {
      return run();
    } catch (e) {
      return Promise.reject(e);
    }
  };

  return {
    load() {
      if (disposed || busy) return false;
      busy = true;
      set({ ...current, load: 'loading', loadError: null });
      start(deps.load).then(
        data => {
          busy = false;
          if (disposed) return;
          if (!isSettingsResponse(data)) {
            set({ ...current, load: 'error', loadError: UNEXPECTED_RESPONSE });
            return;
          }
          set({
            load: 'ready',
            loadError: null,
            saved: data,
            form: formFromSettings(data.settings),
            fieldErrors: {},
            save: { status: 'idle' },
          });
        },
        (e: unknown) => {
          busy = false;
          if (disposed) return;
          set({ ...current, load: 'error', loadError: e instanceof Error && e.message ? e.message : LOAD_ERROR_FALLBACK });
        }
      );
      return true;
    },

    edit(key, value) {
      if (disposed || busy || current.load !== 'ready' || current.form === null) return false;
      const fieldErrors = { ...current.fieldErrors };
      delete fieldErrors[key];
      set({
        ...current,
        form: { ...current.form, [key]: value },
        fieldErrors,
        // A confirmation or an error belongs to the attempt that produced it, not to what is being typed now.
        save: { status: 'idle' },
      });
      return true;
    },

    cancel() {
      if (disposed || busy || current.load !== 'ready' || current.saved === null) return false;
      set({ ...current, form: formFromSettings(current.saved.settings), fieldErrors: {}, save: { status: 'idle' } });
      return true;
    },

    save() {
      if (disposed || busy || current.load !== 'ready' || current.form === null || current.saved === null) return false;
      const patch = patchFromForm(current.form, current.saved.settings);
      const dirty = isDirty(current.form, current.saved.settings);
      if (!dirty) {
        set({ ...current, save: { status: 'error', message: NOTHING_TO_SAVE } });
        return false;
      }
      const problems = validateForm(current.form, current.saved.limits);
      if (Object.keys(problems).length > 0 || patch === null) {
        set({ ...current, fieldErrors: problems, save: { status: 'error', message: FIX_FIELDS_MESSAGE } });
        return false;
      }

      busy = true;
      set({ ...current, fieldErrors: {}, save: { status: 'saving' } });
      start(() => deps.update(patch)).then(
        data => {
          busy = false;
          if (disposed) return;
          if (!isSettingsResponse(data)) {
            // The request went through but the answer cannot be trusted: do not claim success, keep the typed values.
            set({ ...current, save: { status: 'error', message: UNEXPECTED_RESPONSE } });
            return;
          }
          set({
            load: 'ready',
            loadError: null,
            saved: data,
            form: formFromSettings(data.settings),
            fieldErrors: {},
            save: { status: 'saved' },
          });
        },
        (e: unknown) => {
          busy = false;
          if (disposed) return;
          if (e instanceof AdminSettingsValidationError) {
            set({ ...current, fieldErrors: e.fieldErrors, save: { status: 'error', message: e.message } });
            return;
          }
          set({
            ...current,
            save: { status: 'error', message: e instanceof Error && e.message ? e.message : SAVE_ERROR_FALLBACK },
          });
        }
      );
      return true;
    },

    dispose() {
      disposed = true;
    },

    state() {
      return current;
    },
  };
}
