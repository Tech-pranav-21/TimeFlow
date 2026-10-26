import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { AdminSettings, AdminSettingsPatch } from './adminApi.js';
import {
  AdminSettingsValidationError,
  FIX_FIELDS_MESSAGE,
  INITIAL_SETTINGS_STATE,
  LOAD_ERROR_FALLBACK,
  NOTHING_TO_SAVE,
  REFUSED_FALLBACK,
  SAVE_ERROR_FALLBACK,
  SETTING_KEYS,
  SETTING_LABELS,
  UNEXPECTED_RESPONSE,
  createSettingsController,
  demoStartLimitText,
  describeMinutes,
  formFromSettings,
  hasUnsavedChanges,
  isDirty,
  isSaving,
  isSettingsResponse,
  lastSavedText,
  parseMinutes,
  patchFromForm,
  rangeHint,
  rangeMessage,
  readOnlyFacts,
  settingsValidationErrorFrom,
  validateForm,
  type SettingsForm,
  type SettingsPageState,
} from './adminSettings.js';

/**
 * TIMEFLOW-FIX-30 Stage 10: the pure logic behind the Admin Settings page, tested without a DOM - the form model, the
 * pre-send checks (which mirror, and never replace, the backend's), the patch that is sent, how a response and a refusal
 * are read, and the controller's "one request at a time" rules.
 */

const LIMITS = {
  demoMaxLifetimeMinutes: { min: 15, max: 480, defaultValue: 120 },
  demoInactivityTimeoutMinutes: { min: 5, max: 120, defaultValue: 30 },
  demoEnabledDefault: true,
};

const settings = (over: Partial<AdminSettings['settings']> = {}, extra: Partial<AdminSettings> = {}): AdminSettings => ({
  settings: { demoEnabled: true, demoMaxLifetimeMinutes: 120, demoInactivityTimeoutMinutes: 30, ...over },
  limits: LIMITS,
  updatedAt: null,
  readOnly: {
    demoCleanupIntervalMinutes: 5,
    demoExpiringSoonThresholdMinutes: 10,
    demoStartMaxPerWindow: 10,
    demoStartWindowMinutes: 60,
  },
  ...extra,
});

const form = (over: Partial<SettingsForm> = {}): SettingsForm => ({
  demoEnabled: true,
  demoMaxLifetimeMinutes: '120',
  demoInactivityTimeoutMinutes: '30',
  ...over,
});

// ---- the editable settings ----------------------------------------------------------------------

test('there are exactly three editable settings, each with a label - nothing invented', () => {
  assert.deepEqual([...SETTING_KEYS], ['demoEnabled', 'demoMaxLifetimeMinutes', 'demoInactivityTimeoutMinutes']);
  assert.deepEqual(Object.keys(SETTING_LABELS).sort(), [...SETTING_KEYS].sort());
  assert.equal(SETTING_LABELS.demoEnabled, 'Public demo');
});

test('formFromSettings shows the saved values exactly, minutes as text', () => {
  assert.deepEqual(formFromSettings(settings().settings), form());
  assert.deepEqual(
    formFromSettings({ demoEnabled: false, demoMaxLifetimeMinutes: 480, demoInactivityTimeoutMinutes: 5 }),
    { demoEnabled: false, demoMaxLifetimeMinutes: '480', demoInactivityTimeoutMinutes: '5' }
  );
});

// ---- parseMinutes -------------------------------------------------------------------------------

test('parseMinutes accepts only plain whole numbers (surrounding spaces are fine)', () => {
  assert.equal(parseMinutes('60'), 60);
  assert.equal(parseMinutes(' 60 '), 60);
  assert.equal(parseMinutes('0'), 0);
  assert.equal(parseMinutes('007'), 7);
  assert.equal(parseMinutes('480'), 480);
});

test('parseMinutes refuses everything else rather than interpreting it', () => {
  for (const bad of ['', '   ', '60.5', '60.0', '1e2', '-5', '+5', '60 min', '6 0', '0x10', 'abc', '١٢٣', '1,000', '1234567', 'NaN', 'Infinity']) {
    assert.equal(parseMinutes(bad), null, JSON.stringify(bad));
  }
});

// ---- dirty ----------------------------------------------------------------------------------------

test('isDirty is false for an untouched form and true for any single change', () => {
  const saved = settings().settings;
  assert.equal(isDirty(form(), saved), false);
  assert.equal(isDirty(form({ demoEnabled: false }), saved), true);
  assert.equal(isDirty(form({ demoMaxLifetimeMinutes: '121' }), saved), true);
  assert.equal(isDirty(form({ demoInactivityTimeoutMinutes: '31' }), saved), true);
});

test('isDirty: "120" and " 120 " and "0120" are all the saved 120; an unparseable entry counts as a change', () => {
  const saved = settings().settings;
  assert.equal(isDirty(form({ demoMaxLifetimeMinutes: ' 120 ' }), saved), false);
  assert.equal(isDirty(form({ demoMaxLifetimeMinutes: '0120' }), saved), false);
  assert.equal(isDirty(form({ demoMaxLifetimeMinutes: '' }), saved), true);
  assert.equal(isDirty(form({ demoMaxLifetimeMinutes: '12x' }), saved), true);
});

// ---- validateForm: the pre-send check ---------------------------------------------------------------

test('a form inside every limit has no problems', () => {
  assert.deepEqual(validateForm(form(), LIMITS), {});
});

test('boundary values are accepted: the minimum and maximum of each range', () => {
  assert.deepEqual(validateForm(form({ demoMaxLifetimeMinutes: '15', demoInactivityTimeoutMinutes: '5' }), LIMITS), {});
  assert.deepEqual(validateForm(form({ demoMaxLifetimeMinutes: '480', demoInactivityTimeoutMinutes: '120' }), LIMITS), {});
  assert.deepEqual(validateForm(form({ demoMaxLifetimeMinutes: '120', demoInactivityTimeoutMinutes: '120' }), LIMITS), {}, 'inactivity equal to lifetime is allowed');
  assert.deepEqual(validateForm(form({ demoMaxLifetimeMinutes: '15', demoInactivityTimeoutMinutes: '15' }), LIMITS), {});
});

test('one past each boundary is refused, with the backend\'s wording', () => {
  assert.equal(
    validateForm(form({ demoMaxLifetimeMinutes: '14' }), LIMITS).demoMaxLifetimeMinutes,
    'Maximum session lifetime must be a whole number of minutes between 15 and 480'
  );
  assert.equal(
    validateForm(form({ demoMaxLifetimeMinutes: '481' }), LIMITS).demoMaxLifetimeMinutes,
    rangeMessage('Maximum session lifetime', 15, 480)
  );
  assert.equal(
    validateForm(form({ demoInactivityTimeoutMinutes: '4' }), LIMITS).demoInactivityTimeoutMinutes,
    'Inactivity timeout must be a whole number of minutes between 5 and 120'
  );
  assert.equal(
    validateForm(form({ demoInactivityTimeoutMinutes: '121' }), LIMITS).demoInactivityTimeoutMinutes,
    rangeMessage('Inactivity timeout', 5, 120)
  );
});

test('empty, decimal and non-numeric entries are refused', () => {
  for (const bad of ['', '  ', '1.5', 'abc', '-30', '1e1']) {
    assert.ok(validateForm(form({ demoMaxLifetimeMinutes: bad }), LIMITS).demoMaxLifetimeMinutes, `lifetime ${JSON.stringify(bad)}`);
    assert.ok(validateForm(form({ demoInactivityTimeoutMinutes: bad }), LIMITS).demoInactivityTimeoutMinutes, `inactivity ${JSON.stringify(bad)}`);
  }
});

test('the inactivity timeout cannot be longer than the lifetime - reported against the inactivity field', () => {
  const errors = validateForm(form({ demoMaxLifetimeMinutes: '60', demoInactivityTimeoutMinutes: '90' }), LIMITS);
  assert.deepEqual(Object.keys(errors), ['demoInactivityTimeoutMinutes']);
  assert.equal(errors.demoInactivityTimeoutMinutes, 'Inactivity timeout cannot be longer than the maximum session lifetime (60 minutes)');
});

test('the cross-field rule is not reported while either field is itself invalid (one clear message per field)', () => {
  const errors = validateForm(form({ demoMaxLifetimeMinutes: '10', demoInactivityTimeoutMinutes: '90' }), LIMITS);
  assert.ok(errors.demoMaxLifetimeMinutes);
  assert.equal(errors.demoInactivityTimeoutMinutes, undefined);
});

test('both fields can be wrong at once', () => {
  const errors = validateForm(form({ demoMaxLifetimeMinutes: 'x', demoInactivityTimeoutMinutes: 'y' }), LIMITS);
  assert.deepEqual(Object.keys(errors).sort(), ['demoInactivityTimeoutMinutes', 'demoMaxLifetimeMinutes']);
});

test('the check uses the limits the backend published, not copies of its own', () => {
  const narrower = { ...LIMITS, demoMaxLifetimeMinutes: { min: 30, max: 60, defaultValue: 45 } };
  assert.ok(validateForm(form({ demoMaxLifetimeMinutes: '120' }), narrower).demoMaxLifetimeMinutes);
  assert.deepEqual(validateForm(form({ demoMaxLifetimeMinutes: '60' }), narrower), {});
  assert.match(validateForm(form({ demoMaxLifetimeMinutes: '120' }), narrower).demoMaxLifetimeMinutes ?? '', /between 30 and 60/);
});

test('the enabled switch has nothing to validate', () => {
  assert.deepEqual(validateForm(form({ demoEnabled: false }), LIMITS), {});
});

// ---- patchFromForm --------------------------------------------------------------------------------

test('the patch carries only what changed', () => {
  const saved = settings().settings;
  assert.deepEqual(patchFromForm(form({ demoEnabled: false }), saved), { demoEnabled: false });
  assert.deepEqual(patchFromForm(form({ demoMaxLifetimeMinutes: '90' }), saved), { demoMaxLifetimeMinutes: 90 });
  assert.deepEqual(patchFromForm(form({ demoInactivityTimeoutMinutes: '20' }), saved), { demoInactivityTimeoutMinutes: 20 });
  assert.deepEqual(
    patchFromForm(form({ demoEnabled: false, demoMaxLifetimeMinutes: '90', demoInactivityTimeoutMinutes: '20' }), saved),
    { demoEnabled: false, demoMaxLifetimeMinutes: 90, demoInactivityTimeoutMinutes: 20 }
  );
});

test('the patch sends minutes as numbers, never as the typed text', () => {
  const patch = patchFromForm(form({ demoMaxLifetimeMinutes: ' 090 ' }), settings().settings);
  assert.deepEqual(patch, { demoMaxLifetimeMinutes: 90 });
  assert.equal(typeof patch?.demoMaxLifetimeMinutes, 'number');
});

test('nothing changed means no patch at all', () => {
  assert.equal(patchFromForm(form(), settings().settings), null);
  assert.equal(patchFromForm(form({ demoMaxLifetimeMinutes: ' 120 ' }), settings().settings), null);
});

test('an unparseable entry never reaches a patch', () => {
  assert.equal(patchFromForm(form({ demoMaxLifetimeMinutes: 'abc' }), settings().settings), null);
});

// ---- wording --------------------------------------------------------------------------------------

test('describeMinutes reads minute counts the way people say them', () => {
  assert.equal(describeMinutes(1), '1 minute');
  assert.equal(describeMinutes(5), '5 minutes');
  assert.equal(describeMinutes(45), '45 minutes');
  assert.equal(describeMinutes(60), '1 hour');
  assert.equal(describeMinutes(90), '1 hour 30 minutes');
  assert.equal(describeMinutes(120), '2 hours');
  assert.equal(describeMinutes(121), '2 hours 1 minute');
  assert.equal(describeMinutes(480), '8 hours');
  assert.equal(describeMinutes(0), '0 minutes');
  assert.equal(describeMinutes(-1), 'unknown');
  assert.equal(describeMinutes(NaN), 'unknown');
  assert.equal(describeMinutes(Infinity), 'unknown');
});

test('rangeHint states the range and default the backend reported', () => {
  assert.equal(rangeHint(LIMITS.demoMaxLifetimeMinutes), 'Allowed range: 15 to 480 minutes. Default: 120 minutes (2 hours).');
  // Under an hour the spelled-out form says nothing new, so it is not repeated in brackets.
  assert.equal(rangeHint(LIMITS.demoInactivityTimeoutMinutes), 'Allowed range: 5 to 120 minutes. Default: 30 minutes.');
});

test('lastSavedText never invents a time: no timestamp means "never saved"', () => {
  const fmt = (iso: string) => `<${iso}>`;
  assert.equal(lastSavedText('2026-10-16T10:00:00Z', fmt), 'Last saved <2026-10-16T10:00:00Z>');
  for (const none of [null, undefined, '']) {
    assert.equal(lastSavedText(none as any, fmt), 'Never saved - the built-in defaults are in use.');
  }
});

test('demoStartLimitText: shown only when the backend reported both figures', () => {
  assert.equal(demoStartLimitText(10, 60), 'At most 10 demo starts per 1 hour per visitor address');
  assert.equal(demoStartLimitText(1, 15), 'At most 1 demo start per 15 minutes per visitor address');
  assert.equal(demoStartLimitText(undefined, 60), null);
  assert.equal(demoStartLimitText(10, undefined), null);
  assert.equal(demoStartLimitText(NaN, 60), null);
});

test('readOnlyFacts lists exactly the facts the backend reported, in a fixed order', () => {
  const facts = readOnlyFacts(settings().readOnly);
  assert.deepEqual(facts.map(f => f.key), ['cleanup', 'expiring-soon', 'start-limit']);
  assert.equal(facts[0].value, '5 minutes');
  assert.equal(facts[1].value, '10 minutes or less left');
  assert.equal(facts[2].value, 'At most 10 demo starts per 1 hour per visitor address');
});

test('readOnlyFacts: a fact the backend did not send is absent - nothing is made up', () => {
  assert.deepEqual(readOnlyFacts(undefined), []);
  assert.deepEqual(readOnlyFacts({}), []);
  assert.deepEqual(readOnlyFacts({ demoCleanupIntervalMinutes: 5 }).map(f => f.key), ['cleanup']);
  assert.deepEqual(readOnlyFacts({ demoStartMaxPerWindow: 10 }), [], 'half of a pair is not enough');
});

// ---- isSettingsResponse ---------------------------------------------------------------------------

test('a complete settings response is recognised', () => {
  assert.equal(isSettingsResponse(settings()), true);
  assert.equal(isSettingsResponse(settings({}, { readOnly: undefined })), true, 'the read-only facts are optional');
  assert.equal(isSettingsResponse(settings({}, { updatedAt: '2026-10-16T10:00:00Z' })), true);
});

test('anything missing what the page needs to edit safely is not a settings response', () => {
  const good = settings();
  const bad: unknown[] = [
    null, undefined, 'OK', 42, [], {},
    { ...good, settings: null },
    { ...good, settings: { ...good.settings, demoEnabled: 'true' } },
    { ...good, settings: { ...good.settings, demoEnabled: 1 } },
    { ...good, settings: { ...good.settings, demoMaxLifetimeMinutes: '120' } },
    { ...good, settings: { ...good.settings, demoMaxLifetimeMinutes: NaN } },
    { ...good, settings: { ...good.settings, demoInactivityTimeoutMinutes: undefined } },
    { ...good, limits: undefined },
    { ...good, limits: { ...good.limits, demoMaxLifetimeMinutes: { min: 15, max: 480 } } },
    { ...good, limits: { ...good.limits, demoInactivityTimeoutMinutes: null } },
  ];
  for (const b of bad) assert.equal(isSettingsResponse(b), false, JSON.stringify(b));
});

// ---- reading a refused update -----------------------------------------------------------------------

const refusal = (body: unknown, raw?: string) => new Response(raw ?? JSON.stringify(body), { status: 400, headers: { 'Content-Type': 'application/json' } });

test('a 400 gives the backend\'s message and the message for each named setting', async () => {
  const e = await settingsValidationErrorFrom(
    refusal({
      error: 'Some settings are not valid',
      fields: {
        demoMaxLifetimeMinutes: 'Maximum session lifetime must be a whole number of minutes between 15 and 480',
        demoInactivityTimeoutMinutes: 'Inactivity timeout cannot be longer than the maximum session lifetime',
      },
    })
  );
  assert.ok(e instanceof AdminSettingsValidationError);
  assert.ok(e instanceof Error);
  assert.equal(e.message, 'Some settings are not valid');
  assert.deepEqual(e.fieldErrors, {
    demoMaxLifetimeMinutes: 'Maximum session lifetime must be a whole number of minutes between 15 and 480',
    demoInactivityTimeoutMinutes: 'Inactivity timeout cannot be longer than the maximum session lifetime',
  });
});

test('a 400: only the three known settings are kept, and only when their message is text', async () => {
  const e = await settingsValidationErrorFrom(
    refusal({
      error: 'x',
      fields: { demoEnabled: 'must be true or false', jwtSecret: 'leaked', demoMaxLifetimeMinutes: 42, demoInactivityTimeoutMinutes: '   ' },
    })
  );
  assert.deepEqual(e.fieldErrors, { demoEnabled: 'must be true or false' });
});

test('a 400 with no usable body still gives a usable error', async () => {
  for (const res of [refusal(undefined, ''), refusal(undefined, '<html>Bad request</html>'), refusal(null), refusal([]), refusal({ error: 5 }), refusal({ error: '   ' })]) {
    const e = await settingsValidationErrorFrom(res);
    assert.equal(e.message, REFUSED_FALLBACK);
    assert.deepEqual(e.fieldErrors, {});
  }
});

test('a 400 whose "fields" is not an object contributes no field messages', async () => {
  const e = await settingsValidationErrorFrom(refusal({ error: 'bad', fields: 'demoEnabled' }));
  assert.equal(e.message, 'bad');
  assert.deepEqual(e.fieldErrors, {});
});

// ---- page state helpers -----------------------------------------------------------------------------

test('the initial state is "loading" with nothing to edit and nothing claimed', () => {
  assert.equal(INITIAL_SETTINGS_STATE.load, 'loading');
  assert.equal(INITIAL_SETTINGS_STATE.saved, null);
  assert.equal(INITIAL_SETTINGS_STATE.form, null);
  assert.deepEqual(INITIAL_SETTINGS_STATE.save, { status: 'idle' });
  assert.equal(hasUnsavedChanges(INITIAL_SETTINGS_STATE), false);
  assert.equal(isSaving(INITIAL_SETTINGS_STATE), false);
});

// ---- the controller ---------------------------------------------------------------------------------

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}
const tick = () => new Promise<void>(resolve => setImmediate(resolve));

function harness() {
  const loads: Array<ReturnType<typeof deferred<AdminSettings>>> = [];
  const updates: Array<{ patch: AdminSettingsPatch; d: ReturnType<typeof deferred<AdminSettings>> }> = [];
  const states: SettingsPageState[] = [];
  const controller = createSettingsController({
    load: () => {
      const d = deferred<AdminSettings>();
      loads.push(d);
      return d.promise;
    },
    update: patch => {
      const d = deferred<AdminSettings>();
      updates.push({ patch, d });
      return d.promise;
    },
    onChange: s => void states.push(s),
  });
  return { controller, loads, updates, states };
}

/** A controller that has finished its first load. */
async function loaded(initial: AdminSettings = settings()) {
  const h = harness();
  h.controller.load();
  h.loads[0].resolve(initial);
  await tick();
  return h;
}

test('load starts exactly one request and shows loading, then the settings and a form holding exactly their values', async () => {
  const h = harness();
  assert.equal(h.controller.load(), true);
  assert.equal(h.loads.length, 1);
  assert.equal(h.states.at(-1)?.load, 'loading');
  assert.equal(h.states.at(-1)?.saved, null, 'nothing is shown as saved yet');

  const data = settings({ demoEnabled: false, demoMaxLifetimeMinutes: 90, demoInactivityTimeoutMinutes: 15 }, { updatedAt: '2026-10-16T10:00:00Z' });
  h.loads[0].resolve(data);
  await tick();

  const s = h.controller.state();
  assert.equal(s.load, 'ready');
  assert.equal(s.loadError, null);
  assert.deepEqual(s.saved, data);
  assert.deepEqual(s.form, { demoEnabled: false, demoMaxLifetimeMinutes: '90', demoInactivityTimeoutMinutes: '15' });
  assert.deepEqual(s.save, { status: 'idle' });
  assert.equal(hasUnsavedChanges(s), false);
});

test('a second load while one is running is ignored', async () => {
  const h = harness();
  assert.equal(h.controller.load(), true);
  for (let i = 0; i < 5; i++) assert.equal(h.controller.load(), false);
  assert.equal(h.loads.length, 1);
});

test('a failed load is an error carrying the message, nothing is editable, and Try again loads once more', async () => {
  const h = harness();
  h.controller.load();
  h.loads[0].reject(new Error('Unable to connect to TimeFlow. Please check your connection and try again.'));
  await tick();

  let s = h.controller.state();
  assert.equal(s.load, 'error');
  assert.equal(s.loadError, 'Unable to connect to TimeFlow. Please check your connection and try again.');
  assert.equal(s.saved, null);
  assert.equal(s.form, null);
  assert.equal(h.controller.edit('demoEnabled', false), false, 'nothing to edit before a successful load');
  assert.equal(h.controller.save(), false);

  assert.equal(h.controller.load(), true, 'retry');
  assert.equal(h.controller.state().load, 'loading');
  assert.equal(h.controller.state().loadError, null);
  h.loads[1].resolve(settings());
  await tick();
  s = h.controller.state();
  assert.equal(s.load, 'ready');
  assert.equal(h.loads.length, 2);
});

test('a load rejection that is not an Error, or has no message, gets the fallback - never "[object Object]"', async () => {
  for (const reason of ['boom', { code: 500 }, undefined, new Error('')]) {
    const h = harness();
    h.controller.load();
    h.loads[0].reject(reason);
    await tick();
    assert.equal(h.controller.state().loadError, LOAD_ERROR_FALLBACK);
  }
});

test('a 200 that is not a settings response is "could not understand", never an editable form', async () => {
  for (const body of [null, undefined, 'OK', 42, {}, { settings: {} }, settings({ demoEnabled: 'yes' as any })]) {
    const h = harness();
    h.controller.load();
    h.loads[0].resolve(body as any);
    await tick();
    const s = h.controller.state();
    assert.equal(s.load, 'error', JSON.stringify(body));
    assert.equal(s.loadError, UNEXPECTED_RESPONSE);
    assert.equal(s.form, null);
  }
});

test('a loader that throws immediately becomes an error and the controller stays usable', async () => {
  let calls = 0;
  const states: SettingsPageState[] = [];
  const controller = createSettingsController({
    load: () => {
      calls++;
      if (calls === 1) throw new Error('sync failure');
      return Promise.resolve(settings());
    },
    update: () => Promise.resolve(settings()),
    onChange: s => void states.push(s),
  });
  assert.equal(controller.load(), true);
  await tick();
  assert.equal(controller.state().load, 'error');
  assert.equal(controller.state().loadError, 'sync failure');
  assert.equal(controller.load(), true, 'not stuck "in flight"');
  await tick();
  assert.equal(controller.state().load, 'ready');
});

test('editing changes the form and nothing else; it is not saved', async () => {
  const h = await loaded();
  assert.equal(h.controller.edit('demoMaxLifetimeMinutes', '90'), true);
  const s = h.controller.state();
  assert.equal(s.form?.demoMaxLifetimeMinutes, '90');
  assert.equal(s.saved?.settings.demoMaxLifetimeMinutes, 120, 'what is saved has not changed');
  assert.equal(hasUnsavedChanges(s), true);
  assert.equal(h.updates.length, 0, 'no request until Save');
});

test('editing a field clears that field\'s error and any earlier outcome message, but not other fields\' errors', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', 'abc');
  h.controller.edit('demoInactivityTimeoutMinutes', 'xyz');
  h.controller.save();
  assert.ok(h.controller.state().fieldErrors.demoMaxLifetimeMinutes);
  assert.ok(h.controller.state().fieldErrors.demoInactivityTimeoutMinutes);
  assert.equal(h.controller.state().save.status, 'error');

  h.controller.edit('demoMaxLifetimeMinutes', '90');
  const s = h.controller.state();
  assert.equal(s.fieldErrors.demoMaxLifetimeMinutes, undefined);
  assert.ok(s.fieldErrors.demoInactivityTimeoutMinutes, 'the other field\'s error stays until it is edited');
  assert.deepEqual(s.save, { status: 'idle' });
});

test('save sends one PATCH with only the changed settings, and shows "saving" while it runs', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  h.controller.edit('demoMaxLifetimeMinutes', '90');

  assert.equal(h.controller.save(), true);
  assert.equal(h.updates.length, 1);
  assert.deepEqual(h.updates[0].patch, { demoEnabled: false, demoMaxLifetimeMinutes: 90 });
  assert.deepEqual(h.controller.state().save, { status: 'saving' });
  assert.equal(isSaving(h.controller.state()), true);
});

test('success is announced only after the backend answers, and the form then shows exactly what the backend confirmed', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', '90');
  h.controller.save();
  assert.notEqual(h.controller.state().save.status, 'saved', 'no success before the backend confirms');
  assert.ok(!h.states.some(s => s.save.status === 'saved'), 'and none was ever emitted');

  // The backend answers with its own values (here deliberately different from what was typed).
  const confirmed = settings({ demoMaxLifetimeMinutes: 95 }, { updatedAt: '2026-10-16T11:00:00Z' });
  h.updates[0].d.resolve(confirmed);
  await tick();

  const s = h.controller.state();
  assert.deepEqual(s.save, { status: 'saved' });
  assert.deepEqual(s.saved, confirmed, 'the displayed settings are refreshed from the response');
  assert.equal(s.form?.demoMaxLifetimeMinutes, '95', 'the form shows what the server holds, not what was typed');
  assert.equal(hasUnsavedChanges(s), false);
  assert.deepEqual(s.fieldErrors, {});
});

test('duplicate submissions: any number of further saves while one runs send nothing', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  assert.equal(h.controller.save(), true);
  const emitted = h.states.length;

  for (let i = 0; i < 10; i++) assert.equal(h.controller.save(), false);

  assert.equal(h.updates.length, 1, 'ten extra saves produced no extra requests');
  assert.equal(h.states.length, emitted, 'and no extra renders');

  h.updates[0].d.resolve(settings({ demoEnabled: false }));
  await tick();
  assert.equal(h.updates.length, 1);
});

test('two saves in the same tick are one request', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  const results = [h.controller.save(), h.controller.save()];
  assert.deepEqual(results, [true, false]);
  assert.equal(h.updates.length, 1);
});

test('while saving, edits, cancel and load are all refused', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', '90');
  h.controller.save();
  const before = h.controller.state();

  assert.equal(h.controller.edit('demoMaxLifetimeMinutes', '200'), false);
  assert.equal(h.controller.cancel(), false);
  assert.equal(h.controller.load(), false);

  assert.equal(h.controller.state(), before, 'state untouched');
  assert.equal(h.loads.length, 1);
});

test('once a save has finished, saving again works (the guard is released)', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  h.controller.save();
  h.updates[0].d.resolve(settings({ demoEnabled: false }));
  await tick();

  h.controller.edit('demoEnabled', true);
  assert.equal(h.controller.save(), true);
  assert.equal(h.updates.length, 2);
  assert.deepEqual(h.updates[1].patch, { demoEnabled: true });
});

test('save with nothing changed sends nothing and says so', async () => {
  const h = await loaded();
  assert.equal(h.controller.save(), false);
  assert.equal(h.updates.length, 0);
  assert.deepEqual(h.controller.state().save, { status: 'error', message: NOTHING_TO_SAVE });
});

test('save with an invalid form sends nothing, marks the offending fields and keeps what was typed', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', '5000');
  h.controller.edit('demoInactivityTimeoutMinutes', '');

  assert.equal(h.controller.save(), false);

  assert.equal(h.updates.length, 0, 'the request was not sent');
  const s = h.controller.state();
  assert.deepEqual(s.save, { status: 'error', message: FIX_FIELDS_MESSAGE });
  assert.match(s.fieldErrors.demoMaxLifetimeMinutes ?? '', /between 15 and 480/);
  assert.match(s.fieldErrors.demoInactivityTimeoutMinutes ?? '', /between 5 and 120/);
  assert.equal(s.form?.demoMaxLifetimeMinutes, '5000');
  assert.equal(s.form?.demoInactivityTimeoutMinutes, '');
});

test('a boundary value is sent (the minimum), as a number', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', '15');
  h.controller.edit('demoInactivityTimeoutMinutes', '5');
  assert.equal(h.controller.save(), true);
  assert.deepEqual(h.updates[0].patch, { demoMaxLifetimeMinutes: 15, demoInactivityTimeoutMinutes: 5 });
});

test('the backend\'s refusal (400) shows its message and the per-setting messages, keeps what was typed, and is not a success', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', '480');
  h.controller.save();

  h.updates[0].d.reject(
    new AdminSettingsValidationError('Some settings are not valid', {
      demoMaxLifetimeMinutes: 'Maximum session lifetime must be a whole number of minutes between 15 and 480',
    })
  );
  await tick();

  const s = h.controller.state();
  assert.deepEqual(s.save, { status: 'error', message: 'Some settings are not valid' });
  assert.equal(s.fieldErrors.demoMaxLifetimeMinutes, 'Maximum session lifetime must be a whole number of minutes between 15 and 480');
  assert.equal(s.form?.demoMaxLifetimeMinutes, '480', 'what was typed is kept so it can be corrected');
  assert.equal(s.saved?.settings.demoMaxLifetimeMinutes, 120, 'the displayed saved settings did not change');
  assert.ok(!h.states.some(x => x.save.status === 'saved'));
  assert.equal(isSaving(s), false, 'the form is usable again');
  assert.equal(h.controller.edit('demoMaxLifetimeMinutes', '240'), true);
});

test('a server failure on save shows its message, keeps what was typed, and allows another try', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  h.controller.save();
  h.updates[0].d.reject(new Error('Something went wrong. Please try again later.'));
  await tick();

  const s = h.controller.state();
  assert.deepEqual(s.save, { status: 'error', message: 'Something went wrong. Please try again later.' });
  assert.equal(s.form?.demoEnabled, false);
  assert.equal(s.saved?.settings.demoEnabled, true);
  assert.deepEqual(s.fieldErrors, {});

  assert.equal(h.controller.save(), true, 'the administrator can try again');
  assert.equal(h.updates.length, 2);
});

test('a save rejection that is not an Error, or has no message, gets the fallback', async () => {
  for (const reason of ['boom', { code: 500 }, undefined, new Error('')]) {
    const h = await loaded();
    h.controller.edit('demoEnabled', false);
    h.controller.save();
    h.updates[0].d.reject(reason);
    await tick();
    assert.deepEqual(h.controller.state().save, { status: 'error', message: SAVE_ERROR_FALLBACK });
  }
});

test('a 200 save response that is not a settings response is NOT reported as saved', async () => {
  for (const body of [null, undefined, {}, 'OK', { settings: { demoEnabled: true } }]) {
    const h = await loaded();
    h.controller.edit('demoEnabled', false);
    h.controller.save();
    h.updates[0].d.resolve(body as any);
    await tick();
    const s = h.controller.state();
    assert.deepEqual(s.save, { status: 'error', message: UNEXPECTED_RESPONSE }, JSON.stringify(body));
    assert.equal(s.form?.demoEnabled, false, 'what was typed is kept');
    assert.ok(!h.states.some(x => x.save.status === 'saved'));
  }
});

test('an update function that throws immediately becomes an error and the controller stays usable', async () => {
  let calls = 0;
  const controller = createSettingsController({
    load: () => Promise.resolve(settings()),
    update: () => {
      calls++;
      if (calls === 1) throw new Error('sync failure');
      return Promise.resolve(settings({ demoEnabled: false }));
    },
    onChange: () => {},
  });
  controller.load();
  await tick();
  controller.edit('demoEnabled', false);
  assert.equal(controller.save(), true);
  await tick();
  assert.deepEqual(controller.state().save, { status: 'error', message: 'sync failure' });
  assert.equal(controller.save(), true, 'not stuck "saving"');
  await tick();
  assert.deepEqual(controller.state().save, { status: 'saved' });
});

test('cancel puts the controls back to the saved values and clears the messages', async () => {
  const h = await loaded(settings({ demoEnabled: false, demoMaxLifetimeMinutes: 90 }));
  h.controller.edit('demoEnabled', true);
  h.controller.edit('demoMaxLifetimeMinutes', 'zzz');
  h.controller.save(); // fails the pre-send check: leaves a field error and an error message behind
  assert.ok(h.controller.state().fieldErrors.demoMaxLifetimeMinutes);

  assert.equal(h.controller.cancel(), true);

  const s = h.controller.state();
  assert.deepEqual(s.form, { demoEnabled: false, demoMaxLifetimeMinutes: '90', demoInactivityTimeoutMinutes: '30' });
  assert.deepEqual(s.fieldErrors, {});
  assert.deepEqual(s.save, { status: 'idle' });
  assert.equal(hasUnsavedChanges(s), false);
  assert.equal(h.updates.length, 0, 'cancel sends nothing');
});

test('cancel after a refused save also restores the saved values (not the rejected ones)', async () => {
  const h = await loaded();
  h.controller.edit('demoMaxLifetimeMinutes', '480');
  h.controller.save();
  h.updates[0].d.reject(new AdminSettingsValidationError('refused', { demoMaxLifetimeMinutes: 'nope' }));
  await tick();

  h.controller.cancel();

  assert.equal(h.controller.state().form?.demoMaxLifetimeMinutes, '120');
  assert.deepEqual(h.controller.state().fieldErrors, {});
});

test('cancel before the first load does nothing', () => {
  const h = harness();
  assert.equal(h.controller.cancel(), false);
});

test('editing after a successful save drops the "saved" confirmation', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  h.controller.save();
  h.updates[0].d.resolve(settings({ demoEnabled: false }));
  await tick();
  assert.deepEqual(h.controller.state().save, { status: 'saved' });

  h.controller.edit('demoEnabled', true);

  assert.deepEqual(h.controller.state().save, { status: 'idle' });
});

test('a reload (Try again after a failed first load) is the only way back from a load error; a refresh keeps nothing stale', async () => {
  const h = harness();
  h.controller.load();
  h.loads[0].reject(new Error('x'));
  await tick();
  h.controller.load();
  h.loads[1].resolve(settings({ demoInactivityTimeoutMinutes: 45 }));
  await tick();
  assert.equal(h.controller.state().form?.demoInactivityTimeoutMinutes, '45');
  assert.equal(h.controller.state().loadError, null);
});

test('after dispose a late load response changes nothing and no new request starts', async () => {
  const h = harness();
  h.controller.load();
  const seen = h.states.length;

  h.controller.dispose();
  h.loads[0].resolve(settings());
  await tick();

  assert.equal(h.states.length, seen, 'the page was left: no state update');
  assert.equal(h.controller.load(), false);
  assert.equal(h.loads.length, 1);
});

test('after dispose a late save response or failure changes nothing', async () => {
  for (const settle of ['resolve', 'reject'] as const) {
    const h = await loaded();
    h.controller.edit('demoEnabled', false);
    h.controller.save();
    const seen = h.states.length;

    h.controller.dispose();
    if (settle === 'resolve') h.updates[0].d.resolve(settings({ demoEnabled: false }));
    else h.updates[0].d.reject(new Error('late'));
    await tick();

    assert.equal(h.states.length, seen, settle);
    assert.equal(h.controller.save(), false);
    assert.equal(h.controller.edit('demoEnabled', true), false);
  }
});

test('the controller never schedules a timer: nothing is loaded or saved unless the administrator asks', async () => {
  const scheduled: string[] = [];
  const realTimeout = globalThis.setTimeout;
  const realInterval = globalThis.setInterval;
  (globalThis as any).setTimeout = (...args: any[]) => (scheduled.push('setTimeout'), (realTimeout as any)(...args));
  (globalThis as any).setInterval = (...args: any[]) => (scheduled.push('setInterval'), (realInterval as any)(...args));
  try {
    const h = await loaded();
    h.controller.edit('demoEnabled', false);
    h.controller.save();
    h.updates[0].d.resolve(settings({ demoEnabled: false }));
    await new Promise<void>(resolve => (realTimeout as any)(resolve, 20));
    h.controller.dispose();
  } finally {
    globalThis.setTimeout = realTimeout;
    globalThis.setInterval = realInterval;
  }
  assert.equal(scheduled.filter(s => s === 'setInterval').length, 0, 'no polling');
});

test('the limits shown come from the latest response: a save that returns new limits replaces them', async () => {
  const h = await loaded();
  h.controller.edit('demoEnabled', false);
  h.controller.save();
  const newLimits = { ...LIMITS, demoMaxLifetimeMinutes: { min: 30, max: 240, defaultValue: 120 } };
  h.updates[0].d.resolve({ ...settings({ demoEnabled: false }), limits: newLimits });
  await tick();

  assert.deepEqual(h.controller.state().saved?.limits.demoMaxLifetimeMinutes, { min: 30, max: 240, defaultValue: 120 });
  h.controller.edit('demoMaxLifetimeMinutes', '20');
  h.controller.save();
  assert.match(h.controller.state().fieldErrors.demoMaxLifetimeMinutes ?? '', /between 30 and 240/);
});
