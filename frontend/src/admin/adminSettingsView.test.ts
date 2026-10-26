import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import type { AdminSettings } from './adminApi.js';
import { AdminAuthProvider } from './AdminAuthContext.js';
import { AdminHeader } from './AdminHeader.js';
import { AdminSettingsPage, AdminSettingsView, type AdminSettingsViewProps } from './AdminSettingsPage.js';
import {
  FIX_FIELDS_MESSAGE,
  INITIAL_SETTINGS_STATE,
  formFromSettings,
  type SettingsForm,
  type SettingsPageState,
} from './adminSettings.js';

/**
 * TIMEFLOW-FIX-30 Stage 10: render tests for the Settings view and its navigation. Same approach as
 * adminSystemHealthView.test.ts: the real components are rendered to HTML with react-dom/server and the assertions are on
 * what an administrator would read; handler wiring is checked on the element tree of the (hook-free) view. Effects and
 * real events cannot run here - the request behaviour (one at a time, no success before the backend confirms, late
 * responses ignored) is the controller's, tested without a DOM in adminSettings.test.ts.
 *
 * Assertions are on words and attributes, not on icons or exact class strings, so they hold whichever icon set renders.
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

/** A loaded page: the saved settings, a form holding them (optionally edited), and whatever else the test sets. */
const ready = (saved: AdminSettings = settings(), over: Partial<Omit<SettingsPageState, 'form'>> & { form?: Partial<SettingsForm> } = {}): SettingsPageState => {
  const { form: formOver, ...rest } = over;
  return {
    load: 'ready',
    loadError: null,
    saved,
    form: { ...formFromSettings(saved.settings), ...formOver },
    fieldErrors: {},
    save: { status: 'idle' },
    ...rest,
  };
};

const noop = () => {};
const props = (state: SettingsPageState, over: Partial<AdminSettingsViewProps> = {}): AdminSettingsViewProps => ({
  state,
  onEdit: noop,
  onSave: noop,
  onCancel: noop,
  onRetry: noop,
  ...over,
});
// react-dom/server separates adjacent text nodes with a comment; the browser shows one string, so remove them first.
const plain = (html: string) => html.replace(/<!-- -->/g, '');
const render = (state: SettingsPageState, over: Partial<AdminSettingsViewProps> = {}) =>
  plain(renderToString(React.createElement(AdminSettingsView, props(state, over))));

const LOADING: SettingsPageState = INITIAL_SETTINGS_STATE;
const LOAD_FAILED: SettingsPageState = { ...INITIAL_SETTINGS_STATE, load: 'error', loadError: 'Unable to connect to TimeFlow. Please check your connection and try again.' };

function button(html: string, label: string): string | undefined {
  return new RegExp(`<button[^>]*>(?:(?!</button>).)*${label}(?:(?!</button>).)*</button>`, 's').exec(html)?.[0];
}
const ariaDisabled = (buttonHtml: string | undefined) => /aria-disabled="true"/.test(buttonHtml ?? '');
const count = (html: string, re: RegExp) => (html.match(re) ?? []).length;
function input(html: string, id: string): string {
  const m = new RegExp(`<input[^>]*id="${id}"[^>]*>`).exec(html);
  assert.ok(m, `input ${id} is rendered`);
  return m![0];
}

// ---- loading ------------------------------------------------------------------------------------

test('loading: a status message, and no controls, values or messages of any kind yet', () => {
  const html = render(LOADING);

  assert.match(html, /role="status"[^>]*>(?:(?!<\/div>).)*Loading settings\.\.\./s);
  assert.doesNotMatch(html, /<input/);
  assert.doesNotMatch(html, /<form/);
  assert.doesNotMatch(html, /Save changes|Cancel/);
  assert.doesNotMatch(html, /role="alert"/);
  assert.doesNotMatch(html, /Settings saved/);
  assert.doesNotMatch(html, /Editable settings|Read-only information/);
});

test('retrying after a failure shows loading again - the failed page is not left on screen', () => {
  const html = render({ ...LOAD_FAILED, load: 'loading', loadError: null });
  assert.match(html, /Loading settings\.\.\./);
  assert.doesNotMatch(html, /Could not load settings/);
});

// ---- load failure -------------------------------------------------------------------------------

test('load failure: an alert with the message and Try again; nothing is shown as a setting and nothing can be edited', () => {
  const html = render(LOAD_FAILED);

  assert.match(html, /role="alert"/);
  assert.match(html, /Could not load settings/);
  assert.match(html, /Unable to connect to TimeFlow\./);
  assert.match(html, /Nothing is shown because the current settings could not be read\./);
  assert.ok(button(html, 'Try again'));
  assert.doesNotMatch(html, /<input/);
  assert.doesNotMatch(html, /Save changes/);
  assert.doesNotMatch(html, /Editable settings|Read-only information/);
});

test('Try again calls onRetry', () => {
  let calls = 0;
  buttonLabelled(tree(LOAD_FAILED, { onRetry: () => void calls++ }), 'Try again').props.onClick();
  assert.equal(calls, 1);
});

// ---- the settings are shown accurately --------------------------------------------------------------

test('the persisted values are shown: the switch, both minute fields, with their labels', () => {
  const html = render(ready(settings({ demoEnabled: false, demoMaxLifetimeMinutes: 90, demoInactivityTimeoutMinutes: 15 })));

  assert.match(html, /Allow new demo sessions: <strong>Off<\/strong>/);
  assert.doesNotMatch(input(html, 'setting-demoEnabled'), /checked/);
  assert.match(input(html, 'setting-demoMaxLifetimeMinutes'), /value="90"/);
  assert.match(input(html, 'setting-demoInactivityTimeoutMinutes'), /value="15"/);
  assert.match(html, /<label[^>]*for="setting-demoMaxLifetimeMinutes"[^>]*>Maximum session lifetime/);
  assert.match(html, /<label[^>]*for="setting-demoInactivityTimeoutMinutes"[^>]*>Inactivity timeout/);
  assert.match(html, /Public demo/);
});

test('enabled shows On and a checked switch', () => {
  const html = render(ready());
  assert.match(html, /Allow new demo sessions: <strong>On<\/strong>/);
  assert.match(input(html, 'setting-demoEnabled'), /checked/);
  assert.match(input(html, 'setting-demoEnabled'), /role="switch"/);
});

test('minute counts are also given in hours, so 120 and 480 read as people say them', () => {
  const html = render(ready(settings({ demoMaxLifetimeMinutes: 480, demoInactivityTimeoutMinutes: 90 })));
  assert.match(html, /= 8 hours/);
  assert.match(html, /= 1 hour 30 minutes/);
});

test('the limits and defaults come from the backend\'s response', () => {
  const html = render(
    ready(
      settings(
        {},
        { limits: { ...LIMITS, demoMaxLifetimeMinutes: { min: 30, max: 240, defaultValue: 90 } } }
      )
    )
  );
  assert.match(html, /Allowed range: 30 to 240 minutes\. Default: 90 minutes \(1 hour 30 minutes\)\./);
  assert.match(html, /Allowed range: 5 to 120 minutes\. Default: 30 minutes\./);
});

test('"Last saved" shows when it was saved - or says plainly that nothing has been saved yet', () => {
  assert.match(render(ready(settings({}, { updatedAt: '2026-10-16T10:00:00Z' }))), /Last saved [^<]*2026/);
  const never = render(ready(settings({}, { updatedAt: null })));
  assert.match(never, /Never saved - the built-in defaults are in use\./);
  assert.doesNotMatch(never, /Last saved/);
});

test('the page says a saved change applies to new demo sessions only', () => {
  const html = render(ready());
  assert.match(html, /applies to demo sessions created from then on/);
  assert.match(html, /already exist keep the limits they were created with/);
});

// ---- editable vs read-only ----------------------------------------------------------------------

test('editable settings and read-only information are separate, labelled sections', () => {
  const html = render(ready());

  assert.match(html, /<section[^>]*aria-labelledby="settings-editable-heading"/);
  assert.match(html, /<h2[^>]*id="settings-editable-heading"[^>]*>Editable settings<\/h2>/);
  assert.match(html, /<section[^>]*aria-labelledby="settings-readonly-heading"/);
  assert.match(html, /<h2[^>]*id="settings-readonly-heading"[^>]*>(?:(?!<\/h2>).)*Read-only information<\/h2>/s);
  assert.ok(html.indexOf('Editable settings') < html.indexOf('Read-only information'));
});

test('read-only information: the backend\'s figures are listed, with no control of any kind among them', () => {
  const html = render(ready());
  const readOnly = html.slice(html.indexOf('settings-readonly-heading'));

  assert.match(readOnly, /cannot be changed here/);
  assert.match(readOnly, /Expired demo sessions are removed every<\/dt><dd[^>]*>5 minutes</);
  assert.match(readOnly, /flagged (?:"|&quot;)expiring soon(?:"|&quot;) when it has<\/dt><dd[^>]*>10 minutes or less left</);
  assert.match(readOnly, /Demo start rate limit<\/dt><dd[^>]*>At most 10 demo starts per 1 hour per visitor address</);
  assert.doesNotMatch(readOnly, /<input|<button|<select|<textarea/);
});

test('read-only information the backend did not report is simply absent', () => {
  const html = render(ready(settings({}, { readOnly: { demoCleanupIntervalMinutes: 5 } })));
  assert.match(html, /Expired demo sessions are removed every/);
  assert.doesNotMatch(html, /expiring soon|rate limit/);

  const none = render(ready(settings({}, { readOnly: undefined })));
  assert.match(none, /No read-only information was reported by the server\./);
});

test('exactly three controls are editable - nothing is offered that the backend cannot change', () => {
  const html = render(ready());
  const inputs = html.match(/<input[^>]*>/g) ?? [];
  assert.equal(inputs.length, 3);
  assert.deepEqual(
    inputs.map(i => /id="([^"]+)"/.exec(i)?.[1]).sort(),
    ['setting-demoEnabled', 'setting-demoInactivityTimeoutMinutes', 'setting-demoMaxLifetimeMinutes']
  );
  assert.doesNotMatch(html, /<select|<textarea/);
  // Nothing that is not a setting here: no maintenance mode, no secrets, no environment, no configuration editor.
  const lower = html.toLowerCase();
  for (const word of ['maintenance', 'password', 'secret', 'jwt', 'token', 'environment', 'jdbc', 'api key', 'credential']) {
    assert.ok(!lower.includes(word), `page mentions ${word}`);
  }
});

// ---- Save / Cancel ------------------------------------------------------------------------------

test('untouched: Save and Cancel signal "disabled", no unsaved-changes note, no success message', () => {
  const html = render(ready());

  assert.ok(ariaDisabled(button(html, 'Save changes')));
  assert.ok(ariaDisabled(button(html, 'Cancel')));
  assert.doesNotMatch(html, /You have unsaved changes\./);
  assert.doesNotMatch(html, /Settings saved/);
});

test('edited: Save and Cancel are available and the page says there are unsaved changes', () => {
  const html = render(ready(settings(), { form: { demoMaxLifetimeMinutes: '90' } }));

  assert.ok(!ariaDisabled(button(html, 'Save changes')));
  assert.ok(!ariaDisabled(button(html, 'Cancel')));
  assert.match(html, /You have unsaved changes\./);
  assert.match(input(html, 'setting-demoMaxLifetimeMinutes'), /value="90"/);
});

test('saving: the button reads "Saving...", Save/Cancel/fields are inert without losing focus, and no success is shown', () => {
  const html = render(ready(settings(), { form: { demoMaxLifetimeMinutes: '90' }, save: { status: 'saving' } }));

  assert.ok(ariaDisabled(button(html, 'Saving\\.\\.\\.')));
  assert.doesNotMatch(html, />Save changes</);
  assert.ok(ariaDisabled(button(html, 'Cancel')));
  assert.match(html, /Saving your changes\.\.\./);
  assert.match(html, /aria-busy="true"/);
  assert.doesNotMatch(html, /Settings saved/);
  assert.match(input(html, 'setting-demoMaxLifetimeMinutes'), /readOnly=""/);
  assert.match(input(html, 'setting-demoMaxLifetimeMinutes'), /aria-disabled="true"/);
  assert.match(input(html, 'setting-demoEnabled'), /aria-disabled="true"/);
  // aria-disabled / readOnly, not the disabled attribute: a disabled control drops keyboard focus mid-save.
  assert.doesNotMatch(button(html, 'Saving\\.\\.\\.') ?? '', /\sdisabled=""/);
  assert.doesNotMatch(input(html, 'setting-demoMaxLifetimeMinutes'), /\sdisabled=""/);
});

test('saved: "Settings saved." is shown - only for a save the backend confirmed - and nothing is left to save', () => {
  const html = render(ready(settings({ demoMaxLifetimeMinutes: 90 }), { save: { status: 'saved' } }));

  assert.match(html, /Settings saved\./);
  assert.match(input(html, 'setting-demoMaxLifetimeMinutes'), /value="90"/);
  assert.ok(ariaDisabled(button(html, 'Save changes')));
  assert.doesNotMatch(html, /You have unsaved changes\./);
  assert.doesNotMatch(html, /role="alert"/);
});

test('"Settings saved." never appears in any other state', () => {
  const others = [
    LOADING,
    LOAD_FAILED,
    ready(),
    ready(settings(), { form: { demoEnabled: false } }),
    ready(settings(), { save: { status: 'saving' } }),
    ready(settings(), { save: { status: 'error', message: 'x' } }),
  ];
  for (const state of others) assert.doesNotMatch(render(state), /Settings saved/);
});

test('Save calls onSave when there is something to save, and does nothing while saving or when untouched', () => {
  let calls = 0;
  const onSave = () => void calls++;
  const submit = (state: SettingsPageState) => findAll(tree(state, { onSave }), n => n.type === 'form')[0].props.onSubmit({ preventDefault() {} });
  const click = (state: SettingsPageState) => {
    let prevented = false;
    buttonLabelled(tree(state, { onSave }), state.save.status === 'saving' ? 'Saving' : 'Save changes').props.onClick({ preventDefault: () => (prevented = true) });
    return prevented;
  };

  const edited = ready(settings(), { form: { demoEnabled: false } });
  submit(edited);
  assert.equal(calls, 1, 'Enter / submit saves');

  submit(ready(settings(), { form: { demoEnabled: false }, save: { status: 'saving' } }));
  submit(ready());
  assert.equal(calls, 1, 'no save while saving or when nothing changed');

  assert.equal(click(edited), false, 'a click on an available Save is allowed to submit');
  assert.equal(click(ready()), true, 'a click on Save with nothing to save is cancelled');
  assert.equal(click(ready(settings(), { form: { demoEnabled: false }, save: { status: 'saving' } })), true, 'a click while saving is cancelled');
});

test('Cancel calls onCancel only when there are changes and nothing is saving', () => {
  let calls = 0;
  const onCancel = () => void calls++;
  buttonLabelled(tree(ready(settings(), { form: { demoEnabled: false } }), { onCancel }), 'Cancel').props.onClick();
  assert.equal(calls, 1);

  buttonLabelled(tree(ready(), { onCancel }), 'Cancel').props.onClick();
  buttonLabelled(tree(ready(settings(), { form: { demoEnabled: false }, save: { status: 'saving' } }), { onCancel }), 'Cancel').props.onClick();
  assert.equal(calls, 1, 'no cancel when untouched or while saving');
});

test('typing in a field and flipping the switch call onEdit with the setting and the new value', () => {
  const edits: Array<[string, unknown]> = [];
  const root = tree(ready(), { onEdit: (k, v) => void edits.push([k, v]) });

  findAll(root, n => n.type === 'input' && n.props.id === 'setting-demoMaxLifetimeMinutes')[0].props.onChange({ target: { value: '90' } });
  findAll(root, n => n.type === 'input' && n.props.id === 'setting-demoInactivityTimeoutMinutes')[0].props.onChange({ target: { value: '20' } });
  findAll(root, n => n.type === 'input' && n.props.id === 'setting-demoEnabled')[0].props.onChange({ target: { checked: false } });

  assert.deepEqual(edits, [
    ['demoMaxLifetimeMinutes', '90'],
    ['demoInactivityTimeoutMinutes', '20'],
    ['demoEnabled', false],
  ]);
});

test('edits made while a save runs are ignored by the view as well', () => {
  const edits: unknown[] = [];
  const root = tree(ready(settings(), { form: { demoEnabled: false }, save: { status: 'saving' } }), { onEdit: (...a) => void edits.push(a) });

  findAll(root, n => n.type === 'input' && n.props.id === 'setting-demoMaxLifetimeMinutes')[0].props.onChange({ target: { value: '1' } });
  findAll(root, n => n.type === 'input' && n.props.id === 'setting-demoEnabled')[0].props.onChange({ target: { checked: true } });

  assert.deepEqual(edits, []);
});

// ---- validation and server errors -----------------------------------------------------------------

test('validation errors: shown next to the offending field in words, with an icon, and tied to the field for assistive technology', () => {
  const html = render(
    ready(settings(), {
      form: { demoMaxLifetimeMinutes: '9999' },
      fieldErrors: { demoMaxLifetimeMinutes: 'Maximum session lifetime must be a whole number of minutes between 15 and 480' },
      save: { status: 'error', message: FIX_FIELDS_MESSAGE },
    })
  );

  assert.match(html, /<p id="setting-demoMaxLifetimeMinutes-error"[^>]*>(?:(?!<\/p>).)*Maximum session lifetime must be a whole number of minutes between 15 and 480/s);
  const field = input(html, 'setting-demoMaxLifetimeMinutes');
  assert.match(field, /aria-invalid="true"/);
  assert.match(field, /aria-describedby="[^"]*setting-demoMaxLifetimeMinutes-error/);
  assert.match(field, /value="9999"/, 'what was typed is kept');
  // The other fields are not marked.
  assert.doesNotMatch(input(html, 'setting-demoInactivityTimeoutMinutes'), /aria-invalid/);
  assert.doesNotMatch(input(html, 'setting-demoInactivityTimeoutMinutes'), /-error/);
  // And a summary alert says nothing was saved.
  assert.match(html, /role="alert"/);
  assert.match(html, /Settings were not saved/);
  assert.match(html, new RegExp(FIX_FIELDS_MESSAGE.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')));
  assert.doesNotMatch(html, /Settings saved/);
});

test('a server failure on save: the message is shown in an alert, the typed values stay, and the administrator can try again', () => {
  const html = render(
    ready(settings(), { form: { demoEnabled: false }, save: { status: 'error', message: 'Something went wrong. Please try again later.' } })
  );

  assert.match(html, /role="alert"/);
  assert.match(html, /Settings were not saved/);
  assert.match(html, /Something went wrong\. Please try again later\./);
  assert.doesNotMatch(input(html, 'setting-demoEnabled'), /checked/, 'the typed (unsaved) choice is still shown');
  assert.ok(!ariaDisabled(button(html, 'Save changes')), 'Save is available again');
  assert.doesNotMatch(html, /Settings saved/);
});

test('an error on the demo switch is tied to it', () => {
  const html = render(ready(settings(), { fieldErrors: { demoEnabled: 'must be true or false' } }));
  assert.match(input(html, 'setting-demoEnabled'), /aria-invalid="true"/);
  assert.match(html, /id="setting-demoEnabled-error"[^>]*>(?:(?!<\/p>).)*must be true or false/s);
});

test('a field with no error is not marked invalid, and has no error element', () => {
  const html = render(ready());
  assert.doesNotMatch(html, /aria-invalid/);
  assert.doesNotMatch(html, /-error"/);
});

test('server-supplied text is escaped, never interpreted as HTML', () => {
  const html = render(
    ready(settings(), {
      form: { demoMaxLifetimeMinutes: '"><img src=x onerror=alert(1)>' },
      fieldErrors: { demoMaxLifetimeMinutes: '<img src=x onerror=alert(1)>' },
      save: { status: 'error', message: '<script>alert(1)</script>' },
    })
  );
  assert.doesNotMatch(html, /<img src=x/);
  assert.doesNotMatch(html, /<script>alert/);
  assert.match(html, /&lt;img src=x/);
  assert.match(html, /&lt;script&gt;/);
});

// ---- accessibility ------------------------------------------------------------------------------

test('every control has a visible label, a description and its range hint wired with aria-describedby', () => {
  const html = render(ready());

  for (const id of ['setting-demoMaxLifetimeMinutes', 'setting-demoInactivityTimeoutMinutes']) {
    assert.match(html, new RegExp(`<label[^>]*for="${id}"`), `${id} has a label`);
    const field = input(html, id);
    assert.match(field, new RegExp(`aria-describedby="${id}-description ${id}-hint"`));
    assert.match(html, new RegExp(`<p id="${id}-description"`));
    assert.match(html, new RegExp(`<p id="${id}-hint"`));
    assert.match(field, /inputMode="numeric"/);
    assert.match(field, /autoComplete="off"/);
  }
  assert.match(input(html, 'setting-demoEnabled'), /aria-describedby="setting-demoEnabled-hint"/);
  assert.match(html, /<legend[^>]*>Public demo<\/legend>/);
});

test('the form has a live status region and decorative icons are hidden from assistive technology', () => {
  const html = render(ready(settings(), { save: { status: 'saved' } }));

  assert.match(html, /role="status"[^>]*aria-live="polite"/);
  const svgs = html.match(/<svg[^>]*>/g) ?? [];
  assert.ok(svgs.length > 0);
  for (const svg of svgs) assert.match(svg, /aria-hidden="true"/, svg);
});

test('the layout is responsive: wrapping controls and a stacked label/value list on a phone', () => {
  const html = render(ready());
  assert.match(html, /flex-wrap/);
  assert.match(html, /flex-col sm:flex-row/);
  assert.match(html, /w-full sm:w-40/);
});

// ---- navigation and the page shell --------------------------------------------------------------

const inProvider = (child: React.ReactElement) => plain(renderToString(React.createElement(AdminAuthProvider, null, child)));
const header = (section: any) => inProvider(React.createElement(AdminHeader, { title: 'X', section, onNavigate: noop }));

test('"Settings" is in the admin navigation, after System Health, and every existing item is still there', () => {
  const html = header('dashboard');

  assert.match(html, /<a href="\/admin\/settings"[^>]*>(?:(?!<\/a>).)*Settings<\/a>/s);
  for (const href of ['/admin', '/admin/users', '/admin/demos', '/admin/audit-logs', '/admin/system-health']) {
    assert.ok(html.includes(`href="${href}"`), `${href} is still in the navigation`);
  }
  assert.ok(html.indexOf('/admin/system-health') < html.indexOf('/admin/settings'));
  assert.equal(count(html, /<a href="\/admin[^"]*"/g), 6, 'exactly six section links');
});

test('on the Settings section its item is the current page and the others are not', () => {
  const html = header('settings');

  assert.match(html, /href="\/admin\/settings"[^>]*aria-current="page"/);
  assert.equal(count(html, /aria-current="page"/g), 1);
  assert.doesNotMatch(html, /href="\/admin"[^>]*aria-current/);
  assert.doesNotMatch(html, /href="\/admin\/system-health"[^>]*aria-current/);
});

test('every other section is still reachable and marks itself current (existing pages preserved)', () => {
  for (const [section, href] of [
    ['dashboard', '/admin'],
    ['users', '/admin/users'],
    ['demos', '/admin/demos'],
    ['audit-logs', '/admin/audit-logs'],
    ['system-health', '/admin/system-health'],
  ] as const) {
    const html = header(section);
    assert.match(html, new RegExp(`href="${href.replace(/\//g, '\\/')}"[^>]*aria-current="page"`), section);
    assert.equal(count(html, /aria-current="page"/g), 1, section);
    assert.doesNotMatch(html, /href="\/admin\/settings"[^>]*aria-current/, section);
  }
});

test('the page renders inside the admin shell: titled header, Settings current, loading first', () => {
  const html = inProvider(React.createElement(AdminSettingsPage, { onNavigate: noop }));

  assert.match(html, /<h1[^>]*>Settings<\/h1>/);
  assert.match(html, /href="\/admin\/settings"[^>]*aria-current="page"/);
  assert.match(html, /Loading settings\.\.\./);
  assert.match(html, /Sign out/, 'the shared header (sign out) is there');
  assert.match(html, /<main/);
});

// ---- element-tree helpers (same approach as adminSystemHealthView.test.ts) -------------------------

type Node = any;
function expand(node: Node): Node {
  return node && typeof node === 'object' && typeof node.type === 'function' ? expand(node.type(node.props)) : node;
}
function findAll(node: Node, pred: (n: Node) => boolean, out: Node[] = []): Node[] {
  const n = expand(node);
  if (Array.isArray(n)) n.forEach(c => findAll(c, pred, out));
  else if (n && typeof n === 'object') {
    if (pred(n)) out.push(n);
    findAll(n.props?.children, pred, out);
  }
  return out;
}
const textOf = (n: Node): string => (typeof n === 'string' ? n : Array.isArray(n) ? n.map(textOf).join('') : n?.props ? textOf(expand(n).props?.children) : '');
function tree(state: SettingsPageState, over: Partial<AdminSettingsViewProps> = {}) {
  return AdminSettingsView(props(state, over));
}
const buttonLabelled = (root: Node, label: string) => {
  const found = findAll(root, n => n.type === 'button' && textOf(n.props.children).includes(label))[0];
  assert.ok(found, `button "${label}" exists`);
  return found;
};
