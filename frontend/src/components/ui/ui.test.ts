import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import {
  Alert,
  Badge,
  Button,
  CategoryChip,
  Card,
  ConfirmProvider,
  Dialog,
  EmptyState,
  ErrorState,
  Field,
  IconButton,
  Input,
  LoadingState,
  PageHeader,
  PasswordInput,
  PriorityBadge,
  ProgressBar,
  SearchInput,
  SectionHeading,
  SegmentedControl,
  Select,
  Switch,
  Textarea,
  ToastRegion,
  buttonClasses,
  cn,
  useConfirm,
} from './index.js';

/**
 * UI/UX pass: render tests for the shared component kit. As with the admin view tests, the real components are
 * rendered to HTML with react-dom/server and the assertions are on what a person (or a screen reader) would get:
 * names, roles, states and the relationships between a label and its control. Focus movement, Escape and the Tab
 * trap in Dialog need a real browser; they were exercised in Chromium and are described in UIUX_REPORT.md.
 */

const h = React.createElement;
const html = (el: React.ReactElement) => renderToString(el);
const noop = () => {};
// Field takes its control as children; createElement's third argument is not seen by the typings, so go through a loose alias.
const F = Field as unknown as React.ComponentType<Record<string, unknown>>;

test('cn joins truthy class names only', () => {
  assert.equal(cn('a', false, null, undefined, 'b', ''), 'a b');
});

/* ------------------------------------------------------------------ Button */

test('Button defaults to type="button" so it never submits a form by accident', () => {
  assert.match(html(h(Button, null, 'Save')), /<button[^>]*type="button"/);
  assert.match(html(h(Button, { type: 'submit' }, 'Save')), /type="submit"/);
});

test('Button variants and sizes map to the design tokens', () => {
  assert.match(html(h(Button, null, 'x')), /bg-brand-600/);
  assert.match(html(h(Button, { variant: 'danger' }, 'x')), /bg-rose-700/);
  assert.match(html(h(Button, { variant: 'warning' }, 'x')), /bg-amber-700/);
  assert.match(html(h(Button, { variant: 'secondary' }, 'x')), /border-line-strong/);
  assert.match(html(h(Button, { size: 'sm' }, 'x')), /h-8/);
  assert.match(html(h(Button, { fullWidth: true }, 'x')), /w-full/);
  assert.match(buttonClasses('primary', 'md'), /rounded-control/);
});

test('a loading Button is disabled, announces itself as busy, shows a spinner and keeps its label', () => {
  const out = html(h(Button, { loading: true }, 'Saving…'));
  assert.match(out, /disabled=""/);
  assert.match(out, /aria-busy="true"/);
  assert.match(out, /<svg[^>]*animate-spin/);
  assert.match(out, /Saving…/);
  assert.doesNotMatch(html(h(Button, null, 'x')), /aria-busy/);
});

test('IconButton always has an accessible name and a tooltip', () => {
  const out = html(h(IconButton, { label: 'Delete task', icon: h('svg') }));
  assert.match(out, /aria-label="Delete task"/);
  assert.match(out, /title="Delete task"/);
  assert.match(out, /type="button"/);
});

/* ------------------------------------------------------------------ Field & controls */

test('Field ties the label to the control with matching for / id', () => {
  const out = html(h(F, { label: 'Email' }, h(Input, { type: 'email' })));
  const labelFor = /<label[^>]*for="([^"]+)"/.exec(out)?.[1];
  const inputId = /<input[^>]*id="([^"]+)"/.exec(out)?.[1];
  assert.ok(labelFor, 'label has a for attribute');
  assert.equal(labelFor, inputId);
});

test('Field keeps a control id that was set explicitly', () => {
  const out = html(h(F, { label: 'Name' }, h(Input, { id: 'my-name' })));
  assert.match(out, /<label[^>]*for="my-name"/);
  assert.match(out, /<input[^>]*id="my-name"/);
});

test('Field links a hint and an error to the control and marks it invalid', () => {
  const out = html(h(F, { label: 'Title', hint: 'Keep it short', error: 'Title is required' }, h(Input)));
  const describedBy = /aria-describedby="([^"]+)"/.exec(out)?.[1] ?? '';
  const ids = describedBy.split(' ');
  assert.equal(ids.length, 2);
  for (const id of ids) assert.match(out, new RegExp(`<p id="${id}"`));
  assert.match(out, /aria-invalid="true"/);
  assert.match(out, /role="alert"[^>]*>Title is required/);
  assert.match(out, />Keep it short</);
});

test('Field without hint or error adds neither aria-describedby nor aria-invalid', () => {
  const out = html(h(F, { label: 'Title' }, h(Input)));
  assert.doesNotMatch(out, /aria-describedby/);
  assert.doesNotMatch(out, /aria-invalid/);
});

test('Field marks required (asterisk hidden from screen readers, required on the control) and optional fields', () => {
  const req = html(h(F, { label: 'Title', required: true }, h(Input)));
  assert.match(req, /<span aria-hidden="true"[^>]*>\*<\/span>/);
  assert.match(req, /<input[^>]*required=""/);
  assert.match(html(h(F, { label: 'Notes', optional: true }, h(Input))), /\(optional\)/);
});

test('Field can hide its label visually without removing it', () => {
  assert.match(html(h(F, { label: 'Search tasks', hideLabel: true }, h(Input))), /<label[^>]*class="[^"]*sr-only[^"]*"[^>]*>Search tasks/);
});

test('Field accepts a render function for composite controls', () => {
  const out = html(h(F, { label: 'Password', error: 'Too short', children: (c: Record<string, unknown>) => h(PasswordInput, c) }));
  assert.match(out, /<input[^>]*type="password"/);
  assert.match(out, /aria-invalid="true"/);
});

test('Select renders its options inside a styled wrapper with a decorative chevron', () => {
  const out = html(h(Select, { defaultValue: 'b' }, h('option', { value: 'a' }, 'A'), h('option', { value: 'b' }, 'B')));
  assert.match(out, /<select[^>]*appearance-none/);
  assert.match(out, /<option value="b"[^>]*selected/);
  assert.match(out, /aria-hidden="true"/);
});

test('Textarea and SearchInput render the right element types', () => {
  assert.match(html(h(Textarea, { placeholder: 'Notes' })), /<textarea[^>]*placeholder="Notes"/);
  assert.match(html(h(SearchInput, { 'aria-label': 'Search' })), /<input[^>]*type="search"[^>]*aria-label="Search"|<input[^>]*aria-label="Search"[^>]*type="search"/);
});

test('form controls use 16px text on a phone (no iOS zoom) and the field border token', () => {
  const out = html(h(Input));
  assert.match(out, /text-base sm:text-sm/);
  assert.match(out, /border-field/);
});

test('PasswordInput starts hidden and exposes a named, pressable toggle', () => {
  const out = html(h(PasswordInput));
  assert.match(out, /<input[^>]*type="password"/);
  assert.match(out, /<button[^>]*aria-label="Show password"[^>]*aria-pressed="false"|<button[^>]*aria-pressed="false"[^>]*aria-label="Show password"/);
});

/* ------------------------------------------------------------------ Layout & content */

test('PageHeader renders exactly one h1 with the title, description and actions', () => {
  const out = html(h(PageHeader, { title: 'Tasks', description: 'Everything to do', actions: h('button', null, 'New') }));
  assert.equal((out.match(/<h1/g) ?? []).length, 1);
  assert.match(out, /<h1[^>]*>Tasks<\/h1>/);
  assert.match(out, /Everything to do/);
  assert.match(out, />New</);
});

test('SectionHeading uses the requested heading level', () => {
  assert.match(html(h(SectionHeading, { title: 'A' })), /<h2[^>]*>A<\/h2>/);
  assert.match(html(h(SectionHeading, { title: 'B', level: 3 })), /<h3[^>]*>B<\/h3>/);
});

test('Card uses the card tokens and can render as a section', () => {
  const out = html(h(Card, { as: 'section', 'aria-labelledby': 'x' }, 'body'));
  assert.match(out, /^<section[^>]*rounded-card[^>]*shadow-card/);
});

/* ------------------------------------------------------------------ Badges */

test('Badge tones use readable text/background pairs', () => {
  assert.match(html(h(Badge, { tone: 'danger' }, 'Overdue')), /bg-rose-50 text-rose-700/);
  assert.match(html(h(Badge, { tone: 'success' }, 'Done')), /bg-emerald-50 text-emerald-800/);
  assert.match(html(h(Badge, { tone: 'warning' }, 'Soon')), /bg-amber-50 text-amber-800/);
});

test('CategoryChip shows the name next to a decorative dot and never uses the user colour as text or fill of the chip', () => {
  const out = html(h(CategoryChip, { name: 'Deep Work', color: '#f59e0b' }));
  assert.match(out, />Deep Work</);
  assert.match(out, /<span aria-hidden="true"[^>]*style="background-color:#f59e0b"/);
  assert.doesNotMatch(out, /text-white/);
});

test('PriorityBadge carries the priority as text', () => {
  assert.match(html(h(PriorityBadge, { priority: 'urgent' })), />urgent</);
  assert.match(html(h(PriorityBadge, { priority: 'urgent' })), /bg-rose-50/);
  assert.match(html(h(PriorityBadge, { priority: 'weird' })), />weird</);
});

/* ------------------------------------------------------------------ Feedback */

test('Alert announces errors immediately and other tones politely, with a text title', () => {
  assert.match(html(h(Alert, { tone: 'danger', title: 'Failed' }, 'Could not save')), /role="alert"/);
  assert.match(html(h(Alert, { tone: 'success' }, 'Saved')), /role="status"/);
  assert.match(html(h(Alert, { tone: 'info', role: 'alert' }, 'x')), /role="alert"/);
  assert.match(html(h(Alert, { tone: 'warning', title: 'Heads up' }, 'x')), /Heads up/);
  assert.match(html(h(Alert, { onDismiss: noop }, 'x')), /aria-label="Dismiss message"/);
  assert.doesNotMatch(html(h(Alert, null, 'x')), /Dismiss message/);
});

test('LoadingState is an announced status; the skeleton variant keeps a hidden label', () => {
  const spinner = html(h(LoadingState, { label: 'Loading tasks…' }));
  assert.match(spinner, /role="status"[^>]*aria-busy="true"/);
  assert.match(spinner, /Loading tasks…/);
  const skeleton = html(h(LoadingState, { skeleton: true, label: 'Loading page' }));
  assert.match(skeleton, /<span class="sr-only">Loading page<\/span>/);
  assert.match(skeleton, /animate-pulse/);
});

test('EmptyState shows title, help text and an optional action', () => {
  const out = html(h(EmptyState, { title: 'No tasks yet', description: 'Add your first task.', action: h('button', null, 'Add task') }));
  assert.match(out, /No tasks yet/);
  assert.match(out, /Add your first task\./);
  assert.match(out, />Add task</);
});

test('ErrorState is an alert with a retry button only when there is something to retry', () => {
  const withRetry = html(h(ErrorState, { title: 'Could not load tasks', description: 'Check your connection.', onRetry: noop }));
  assert.match(withRetry, /role="alert"/);
  assert.match(withRetry, /Could not load tasks/);
  assert.match(withRetry, /<button[^>]*>.*Try again/s);
  assert.doesNotMatch(html(h(ErrorState, {})), /<button/);
});

/* ------------------------------------------------------------------ Interactive controls */

test('SegmentedControl names its group and marks only the selected option as pressed', () => {
  const out = html(
    h(SegmentedControl, {
      label: 'Task filter',
      value: 'today',
      onChange: noop,
      options: [
        { value: 'all', label: 'All' },
        { value: 'today', label: 'Today' },
        { value: 'done', label: 'Done' },
      ],
    })
  );
  assert.match(out, /role="group"[^>]*aria-label="Task filter"|aria-label="Task filter"[^>]*role="group"/);
  assert.equal((out.match(/aria-pressed="true"/g) ?? []).length, 1);
  assert.equal((out.match(/aria-pressed="false"/g) ?? []).length, 2);
  assert.match(out, /aria-pressed="true"[^>]*>Today</);
  assert.equal((out.match(/type="button"/g) ?? []).length, 3);
});

test('ProgressBar exposes a named progressbar and clamps its value', () => {
  assert.match(html(h(ProgressBar, { value: 42.4, label: 'Completion' })), /role="progressbar"[^>]*aria-label="Completion"[^>]*aria-valuemin="0"[^>]*aria-valuemax="100"[^>]*aria-valuenow="42"/);
  assert.match(html(h(ProgressBar, { value: 250, label: 'x' })), /aria-valuenow="100"/);
  assert.match(html(h(ProgressBar, { value: -5, label: 'x' })), /aria-valuenow="0"/);
  assert.match(html(h(ProgressBar, { value: Number.NaN, label: 'x' })), /aria-valuenow="0"/);
  assert.match(html(h(ProgressBar, { value: 50, label: 'x', color: '#123456' })), /background-color:#123456/);
});

test('Switch is a labelled role="switch" with its state and description attached', () => {
  const out = html(h(Switch, { checked: true, onChange: noop, label: 'Task reminders', description: 'Remind me before tasks start' }));
  assert.match(out, /role="switch"/);
  assert.match(out, /aria-checked="true"/);
  const labelledBy = /aria-labelledby="([^"]+)"/.exec(out)?.[1];
  assert.ok(labelledBy);
  assert.match(out, new RegExp(`<p id="${labelledBy}"[^>]*>Task reminders<`));
  const describedBy = /aria-describedby="([^"]+)"/.exec(out)?.[1];
  assert.match(out, new RegExp(`<p id="${describedBy}"[^>]*>Remind me before tasks start<`));
  assert.match(html(h(Switch, { checked: false, onChange: noop, label: 'x' })), /aria-checked="false"/);
});

/* ------------------------------------------------------------------ Dialog, confirm, toast */

test('a closed Dialog renders nothing', () => {
  assert.equal(html(h(Dialog, { open: false, onClose: noop, title: 'Hidden' }, 'body')), '');
});

test('an open Dialog is a modal dialog named by its title and described by its description', () => {
  const out = html(h(Dialog, { open: true, onClose: noop, title: 'Create task', description: 'Fill the form.' }, h('input')));
  assert.match(out, /role="dialog"/);
  assert.match(out, /aria-modal="true"/);
  const labelledBy = /aria-labelledby="([^"]+)"/.exec(out)?.[1];
  assert.match(out, new RegExp(`<h2 id="${labelledBy}"[^>]*>Create task</h2>`));
  const describedBy = /aria-describedby="([^"]+)"/.exec(out)?.[1];
  assert.match(out, new RegExp(`<p id="${describedBy}"[^>]*>Fill the form\\.</p>`));
  assert.match(out, /aria-label="Close dialog"/);
  assert.match(out, /tabindex="-1"/);
});

test('Dialog supports alertdialog, hides the close button when it cannot be dismissed, and renders its footer', () => {
  const out = html(h(Dialog, { open: true, onClose: noop, title: 'Delete?', role: 'alertdialog', dismissible: false, footer: h('button', null, 'Delete') }));
  assert.match(out, /role="alertdialog"/);
  assert.doesNotMatch(out, /Close dialog/);
  assert.match(out, />Delete</);
});

test('ConfirmProvider renders its children and no dialog until a question is asked', () => {
  const out = html(h(ConfirmProvider, null, h('p', null, 'app')));
  assert.match(out, /<p>app<\/p>/);
  assert.doesNotMatch(out, /role="alertdialog"/);
});

test('useConfirm outside a provider fails loudly instead of silently skipping a confirmation', () => {
  const Broken: React.FC = () => {
    useConfirm();
    return null;
  };
  assert.throws(() => html(h(Broken)), /ConfirmProvider/);
});

test('ToastRegion always renders both live regions so announcements work, and routes by severity', () => {
  const empty = html(h(ToastRegion, { toast: null, onDismiss: noop }));
  assert.match(empty, /role="status"[^>]*aria-live="polite"/);
  assert.match(empty, /role="alert"/);

  const ok = html(h(ToastRegion, { toast: { text: 'Task created', type: 'success' }, onDismiss: noop }));
  const okStatus = /role="status".*?<\/div><div role="alert"/s.exec(ok)?.[0] ?? '';
  assert.match(okStatus, /Task created/);
  assert.match(ok, /<span class="sr-only">Success: <\/span>/);

  const bad = html(h(ToastRegion, { toast: { text: 'Could not save', type: 'error' }, onDismiss: noop }));
  const badAlert = /role="alert".*$/s.exec(bad)?.[0] ?? '';
  assert.match(badAlert, /Could not save/);
  assert.match(badAlert, /Error: /);
  assert.match(bad, /aria-label="Dismiss notification"/);
});
