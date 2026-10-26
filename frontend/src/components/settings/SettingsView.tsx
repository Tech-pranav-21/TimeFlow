import React, { useState, useEffect } from 'react';
import {
  Settings as SettingsIcon,
  Bell,
  Palmtree,
  Tags,
  Save,
  Download,
  Trash2,
  AlertTriangle,
  Clock,
  X,
  Palette,
  Calendar,
  ShieldAlert,
} from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { useAuth } from '../../context/AuthContext.js';
import type { UserSettings } from '../../types.js';
import { THEME_STORAGE_KEY, applyTheme } from '../../lib/userPreferences.js';
import {
  Alert,
  Button,
  Card,
  ErrorState,
  Field,
  Input,
  LoadingState,
  PageHeader,
  SectionHeading,
  SegmentedControl,
  Select,
  Switch,
  cn,
  useConfirm,
} from '../ui/index.js';

const DAYS = [
  { value: 1, label: 'Mon', name: 'Monday' },
  { value: 2, label: 'Tue', name: 'Tuesday' },
  { value: 3, label: 'Wed', name: 'Wednesday' },
  { value: 4, label: 'Thu', name: 'Thursday' },
  { value: 5, label: 'Fri', name: 'Friday' },
  { value: 6, label: 'Sat', name: 'Saturday' },
  { value: 0, label: 'Sun', name: 'Sunday' },
];

const REMINDER_TIMING_OPTIONS = [5, 10, 15, 30];
const DEADLINE_TIMING_OPTIONS = ['1 hour before', '1 day before', '2 days before'];

export const SettingsView: React.FC = () => {
  const { settings, settingsStatus, settingsError, refreshSettings, setIsCategoriesModalOpen, showToast } = useTimeFlow();
  const { logout } = useAuth();
  const confirm = useConfirm();

  const [defaultDuration, setDefaultDuration] = useState(settings?.defaultWorkDurationMinutes || 45);
  const [notifications, setNotifications] = useState(settings?.notificationsEnabled ?? true);
  const [workingDays, setWorkingDays] = useState<number[]>(settings?.workingDays || [1, 2, 3, 4, 5]);
  const [holidayDates, setHolidayDates] = useState<string[]>(settings?.holidayDates || []);
  const [newHolidayInput, setNewHolidayInput] = useState('');
  const [askBeforeHoliday, setAskBeforeHoliday] = useState(settings?.askBeforeApplyingHolidaySchedule ?? true);
  const [theme, setTheme] = useState<UserSettings['theme']>(settings?.theme || 'system');
  const [timeFormat, setTimeFormat] = useState<UserSettings['timeFormat']>(settings?.timeFormat || '24h');
  const [firstDayOfWeek, setFirstDayOfWeek] = useState<UserSettings['firstDayOfWeek']>(settings?.firstDayOfWeek || 'monday');
  const [timetableReminders, setTimetableReminders] = useState(settings?.timetableReminders ?? true);
  const [taskReminders, setTaskReminders] = useState(settings?.taskReminders ?? true);
  const [deadlineReminders, setDeadlineReminders] = useState(settings?.deadlineReminders ?? true);
  const [incompleteReminders, setIncompleteReminders] = useState(settings?.incompleteReminders ?? true);
  const [reminderTimingMinutes, setReminderTimingMinutes] = useState(settings?.reminderTimingMinutes ?? 15);
  const [deadlineReminderTiming, setDeadlineReminderTiming] = useState(settings?.deadlineReminderTiming || '1 day before');
  const [loading, setLoading] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [resetting, setResetting] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [deleteConfirmOpen, setDeleteConfirmOpen] = useState(false);
  const [deleteConfirmText, setDeleteConfirmText] = useState('');

  useEffect(() => {
    if (settings) {
      setDefaultDuration(settings.defaultWorkDurationMinutes || 45);
      setNotifications(settings.notificationsEnabled ?? true);
      setWorkingDays(settings.workingDays || [1, 2, 3, 4, 5]);
      setHolidayDates(settings.holidayDates || []);
      setAskBeforeHoliday(settings.askBeforeApplyingHolidaySchedule ?? true);
      setTheme(settings.theme || 'system');
      setTimeFormat(settings.timeFormat || '24h');
      setFirstDayOfWeek(settings.firstDayOfWeek || 'monday');
      setTimetableReminders(settings.timetableReminders ?? true);
      setTaskReminders(settings.taskReminders ?? true);
      setDeadlineReminders(settings.deadlineReminders ?? true);
      setIncompleteReminders(settings.incompleteReminders ?? true);
      setReminderTimingMinutes(settings.reminderTimingMinutes ?? 15);
      setDeadlineReminderTiming(settings.deadlineReminderTiming || '1 day before');
    }
  }, [settings]);

  const handleToggleDay = (day: number) => {
    if (workingDays.includes(day)) {
      setWorkingDays(workingDays.filter(d => d !== day));
    } else {
      setWorkingDays([...workingDays, day].sort());
    }
  };

  const handleAddHoliday = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newHolidayInput) return;
    if (holidayDates.includes(newHolidayInput)) {
      showToast('Date already added as holiday', 'warning');
      return;
    }
    setHolidayDates([...holidayDates, newHolidayInput].sort());
    setNewHolidayInput('');
  };

  const handleRemoveHoliday = (date: string) => {
    setHolidayDates(holidayDates.filter(d => d !== date));
  };

  const handleSaveSettings = async () => {
    setLoading(true);
    try {
      await api.updateSettings({
        defaultWorkDurationMinutes: Number(defaultDuration),
        notificationsEnabled: notifications,
        workingDays,
        holidayDates,
        askBeforeApplyingHolidaySchedule: askBeforeHoliday,
        theme,
        timeFormat,
        firstDayOfWeek,
        timetableReminders,
        taskReminders,
        deadlineReminders,
        incompleteReminders,
        reminderTimingMinutes: Number(reminderTimingMinutes),
        deadlineReminderTiming,
      });
      localStorage.setItem(THEME_STORAGE_KEY, theme);
      await refreshSettings();
      showToast('Settings saved successfully', 'success');
    } catch (e: any) {
      showToast(e.message || 'Failed to save settings', 'error');
    } finally {
      setLoading(false);
    }
  };

  const handleExportData = async () => {
    setExporting(true);
    try {
      await api.exportData();
      showToast('Data exported to JSON file', 'success');
    } catch (e: any) {
      showToast(e.message || 'Failed to export data', 'error');
    } finally {
      setExporting(false);
    }
  };

  const handleResetData = async () => {
    const confirmed = await confirm({
      title: 'Reset your productivity data?',
      message: 'This will permanently delete the following. This cannot be undone.',
      details: ['Tasks', 'Time tracking history', 'Roadmaps', 'Learning items'],
      confirmLabel: 'Reset data',
      tone: 'danger',
    });
    if (!confirmed) return;
    setResetting(true);
    try {
      await api.resetAllData();
      showToast('Your productivity data has been reset', 'success');
      setTimeout(() => window.location.reload(), 1200);
    } catch (e: any) {
      showToast(e.message || 'Failed to reset data', 'error');
      setResetting(false);
    }
  };

  const handleDeleteAccountClick = async () => {
    const confirmed = await confirm({
      title: 'Delete your TimeFlow account?',
      message:
        'This permanently deletes your account and all associated data: tasks, timetable, settings, categories, holidays, roadmaps, learning, and time tracking history. This cannot be undone and your data cannot be recovered afterward.',
      confirmLabel: 'Continue',
      tone: 'danger',
    });
    if (confirmed) {
      setDeleteConfirmOpen(true);
      setDeleteConfirmText('');
    }
  };

  const handleConfirmDeleteAccount = async () => {
    if (deleteConfirmText !== 'DELETE') return;
    setDeleting(true);
    try {
      await api.deleteAccount();
      showToast('Your account has been permanently deleted', 'success');
      await logout();
    } catch (e: any) {
      showToast(e.message || 'Failed to delete account', 'error');
      setDeleting(false);
    }
  };

  if (!settings) {
    return (
      <div className="space-y-6">
        <PageHeader title="Settings" description="Configure working schedules, holiday trigger dates, and default timer intervals." />
        {settingsStatus === 'error' ? (
          <ErrorState
            title="We couldn't load your settings"
            description={`${settingsError || 'Something went wrong while fetching your settings.'} Your saved working days and holiday dates are safe: nothing will be changed until settings load successfully.`}
            onRetry={() => refreshSettings()}
            retryLabel="Retry"
          />
        ) : (
          <LoadingState label="Loading your settings…" />
        )}
      </div>
    );
  }

  return (
    <div className="space-y-6 pb-12">
      <PageHeader
        title="Settings"
        description="Configure working schedules, holiday trigger dates, appearance themes, and notifications."
        actions={
          <Button loading={loading} leadingIcon={<Save aria-hidden="true" className="h-4 w-4" />} onClick={handleSaveSettings}>
            {loading ? 'Saving…' : 'Save settings'}
          </Button>
        }
      />

      {/* Categories Banner Card */}
      <Card className="flex flex-col justify-between gap-4 sm:flex-row sm:items-center shadow-card">
        <div className="flex items-center gap-3">
          <span aria-hidden="true" className="flex h-11 w-11 shrink-0 items-center justify-center rounded-control bg-brand-50 text-brand-700">
            <Tags className="h-5 w-5" />
          </span>
          <div>
            <h2 className="text-base font-semibold text-ink">Custom categories</h2>
            <p className="text-sm text-ink-muted">Customize colors, names, and tags for work, study, health, and personal blocks.</p>
          </div>
        </div>

        <Button variant="secondary" className="shrink-0 self-start sm:self-center" onClick={() => setIsCategoriesModalOpen(true)}>
          Manage categories
        </Button>
      </Card>

      {/* Main Settings Grid: 2 balanced columns on desktop */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        {/* Left Column: Appearance & Schedule */}
        <div className="space-y-6">
          {/* Appearance & Format */}
          <Card as="section" aria-labelledby="appearance-title" className="space-y-5 shadow-card">
            <SectionHeading id="appearance-title" icon={<Palette />} title="Appearance & format" description="Personalize theme display and time representation." />

            <div>
              <p id="theme-label" className="mb-2 text-sm font-semibold text-ink">
                Theme
              </p>
              <SegmentedControl<NonNullable<UserSettings['theme']>>
                label="Theme"
                value={theme}
                onChange={newTheme => {
                  setTheme(newTheme);
                  applyTheme(newTheme, window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false);
                }}
                options={[
                  { value: 'light', label: 'Light' },
                  { value: 'dark', label: 'Dark' },
                  { value: 'system', label: 'System' },
                ]}
              />
            </div>

            <div>
              <p className="mb-2 text-sm font-semibold text-ink">Time format</p>
              <SegmentedControl<NonNullable<UserSettings['timeFormat']>>
                label="Time format"
                value={timeFormat}
                onChange={setTimeFormat}
                options={[
                  { value: '12h', label: '12-hour' },
                  { value: '24h', label: '24-hour' },
                ]}
              />
            </div>

            <div>
              <p className="mb-2 text-sm font-semibold text-ink">First day of week</p>
              <SegmentedControl<NonNullable<UserSettings['firstDayOfWeek']>>
                label="First day of week"
                value={firstDayOfWeek}
                onChange={setFirstDayOfWeek}
                options={[
                  { value: 'monday', label: 'Monday' },
                  { value: 'sunday', label: 'Sunday' },
                ]}
              />
            </div>
          </Card>

          {/* Work schedule & default timer */}
          <Card as="section" aria-labelledby="work-schedule-title" className="space-y-5 shadow-card">
            <SectionHeading id="work-schedule-title" icon={<Clock />} title="Work schedule & session defaults" description="Define your standard working days and timer duration." />

            <fieldset>
              <legend className="mb-2 text-sm font-semibold text-ink">Designated working days</legend>
              <div className="flex flex-wrap items-center gap-2">
                {DAYS.map(d => {
                  const isSelected = workingDays.includes(d.value);
                  return (
                    <button
                      key={d.value}
                      type="button"
                      aria-pressed={isSelected}
                      aria-label={d.name}
                      onClick={() => handleToggleDay(d.value)}
                      className={cn(
                        'h-10 min-w-12 rounded-control px-3 text-sm font-semibold transition-colors pointer-coarse:h-11',
                        isSelected
                          ? 'bg-brand-600 text-white shadow-card hover:bg-brand-700'
                          : 'border border-line-strong bg-surface text-ink-muted hover:bg-surface-sunken hover:text-ink'
                      )}
                    >
                      {d.label}
                    </button>
                  );
                })}
              </div>
            </fieldset>

            <Field label="Default focus session (minutes)" className="max-w-xs">
              <Input
                type="number"
                min={15}
                step={5}
                inputMode="numeric"
                className="tabular-nums"
                value={defaultDuration}
                onChange={e => setDefaultDuration(Number(e.target.value))}
              />
            </Field>
          </Card>

          {/* Data export & backup */}
          <Card as="section" aria-labelledby="backup-title" className="flex flex-col justify-between gap-4 sm:flex-row sm:items-center shadow-card">
            <div>
              <h2 id="backup-title" className="text-base font-semibold text-ink">
                Data backup &amp; portability
              </h2>
              <p className="mt-0.5 text-sm text-ink-muted">Download your full productivity configuration and logs for personal archive.</p>
            </div>

            <Button
              variant="secondary"
              className="shrink-0 self-start sm:self-center"
              loading={exporting}
              leadingIcon={<Download aria-hidden="true" className="h-4 w-4" />}
              onClick={handleExportData}
            >
              {exporting ? 'Exporting…' : 'Export JSON'}
            </Button>
          </Card>
        </div>

        {/* Right Column: Notifications & Holidays */}
        <div className="space-y-6">
          {/* Notifications & reminders */}
          <Card as="section" aria-labelledby="notifications-title" className="shadow-card">
            <SectionHeading id="notifications-title" icon={<Bell />} title="Notifications & reminders" description="Configure when and how TimeFlow alerts you." />

            <div className="mt-4 divide-y divide-line">
              <Switch checked={notifications} onChange={setNotifications} label="Enable notifications" description="Master switch for all TimeFlow notifications." />

              <div className="pt-2">
                <Switch checked={timetableReminders} onChange={setTimetableReminders} disabled={!notifications} label="Timetable reminders" description="Get notified about upcoming scheduled blocks." />
                <Switch checked={taskReminders} onChange={setTaskReminders} disabled={!notifications} label="Task reminders" description="Get notified about upcoming tasks." />
                <Switch checked={deadlineReminders} onChange={setDeadlineReminders} disabled={!notifications} label="Deadline reminders" description="Get notified as task deadlines approach." />
                <Switch checked={incompleteReminders} onChange={setIncompleteReminders} disabled={!notifications} label="Incomplete task reminders" description="Get reminded about tasks left incomplete." />

                <div className="grid grid-cols-1 gap-4 pt-4 sm:grid-cols-2">
                  <Field label="Reminder timing">
                    <Select disabled={!notifications} value={reminderTimingMinutes} onChange={e => setReminderTimingMinutes(Number(e.target.value))}>
                      {REMINDER_TIMING_OPTIONS.map(mins => (
                        <option key={mins} value={mins}>
                          {mins} minutes before
                        </option>
                      ))}
                    </Select>
                  </Field>

                  <Field label="Deadline reminder timing">
                    <Select disabled={!notifications} value={deadlineReminderTiming} onChange={e => setDeadlineReminderTiming(e.target.value)}>
                      {DEADLINE_TIMING_OPTIONS.map(opt => (
                        <option key={opt} value={opt}>
                          {opt}
                        </option>
                      ))}
                    </Select>
                  </Field>
                </div>
              </div>
            </div>
          </Card>

          {/* Holiday dates */}
          <Card as="section" aria-labelledby="holidays-title" className="space-y-4 shadow-card">
            <SectionHeading
              id="holidays-title"
              icon={<Palmtree />}
              title="Designated holiday dates"
              description="Configure dates for holiday schedule triggers."
            />

            <p className="text-sm leading-relaxed text-ink-muted">
              Add specific calendar dates that are official holidays or vacation days. TimeFlow will proactively check tomorrow&apos;s date against this list and prompt you with the Holiday schedule switch.
            </p>

            <Switch checked={askBeforeHoliday} onChange={setAskBeforeHoliday} label="Ask before applying holiday schedule" description="Show a confirmation prompt instead of switching automatically." />

            <form onSubmit={handleAddHoliday} className="flex max-w-sm items-end gap-2">
              <Field label="Holiday date" className="flex-1">
                <Input type="date" value={newHolidayInput} onChange={e => setNewHolidayInput(e.target.value)} />
              </Field>
              <Button type="submit" variant="secondary" disabled={!newHolidayInput}>
                Add date
              </Button>
            </form>

            {holidayDates.length === 0 ? (
              <p className="text-sm italic text-ink-muted">No specific holiday dates registered.</p>
            ) : (
              <ul aria-label="Registered holiday dates" className="flex flex-wrap gap-2 pt-1">
                {holidayDates.map(date => (
                  <li key={date} className="inline-flex items-center gap-1 rounded-control bg-amber-50 py-1 pl-3 pr-1 text-sm font-semibold tabular-nums text-amber-900 ring-1 ring-inset ring-amber-200">
                    {date}
                    <button
                      type="button"
                      onClick={() => handleRemoveHoliday(date)}
                      aria-label={`Remove holiday ${date}`}
                      className="flex h-7 w-7 items-center justify-center rounded text-amber-900 hover:bg-amber-100 hover:text-rose-700"
                    >
                      <X aria-hidden="true" className="h-4 w-4" />
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      </div>

      {/* Danger Zone: Full Width */}
      <Card as="section" aria-labelledby="danger-title" tone="danger" className="space-y-5 shadow-card">
        <SectionHeading id="danger-title" icon={<AlertTriangle />} title="Danger zone" description="These actions permanently delete data. You will be asked to confirm each one." />

        {/* Reset data */}
        <div className="flex flex-col justify-between gap-3 border-t border-rose-200 pt-4 sm:flex-row sm:items-center sm:gap-6">
          <div>
            <p className="text-sm font-semibold text-ink">Reset productivity data</p>
            <p className="mt-0.5 text-sm text-ink-muted">
              Permanently deletes your Tasks, Time Tracking history, Roadmaps, and Learning items. Your Settings, Timetable, Categories, and Holiday configuration are not affected, and your account
              remains active.
            </p>
          </div>
          <Button
            variant="danger-subtle"
            className="shrink-0 self-start border border-rose-300 sm:self-center"
            loading={resetting}
            leadingIcon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
            onClick={handleResetData}
          >
            {resetting ? 'Resetting…' : 'Reset data'}
          </Button>
        </div>

        {/* Delete account */}
        <div className="space-y-3 border-t border-rose-200 pt-4">
          <div className="flex flex-col justify-between gap-3 sm:flex-row sm:items-center sm:gap-6">
            <div>
              <p className="text-sm font-semibold text-ink">Delete account</p>
              <p className="mt-0.5 text-sm text-ink-muted">
                Permanently deletes your account and everything in it: tasks, timetable, settings, categories, holidays, roadmaps, learning, and time tracking history. This cannot be undone and nothing
                can be recovered afterward.
              </p>
            </div>
            {!deleteConfirmOpen && (
              <Button
                variant="danger"
                className="shrink-0 self-start sm:self-center"
                leadingIcon={<AlertTriangle aria-hidden="true" className="h-4 w-4" />}
                onClick={handleDeleteAccountClick}
              >
                Delete account
              </Button>
            )}
          </div>

          {deleteConfirmOpen && (
            <Alert tone="danger" role="status" title="Type DELETE below to permanently delete your account.">
              <div className="mt-2 flex flex-col gap-2 sm:flex-row sm:items-end">
                <Field label="Confirmation text" className="flex-1">
                  <Input
                    value={deleteConfirmText}
                    onChange={e => setDeleteConfirmText(e.target.value)}
                    placeholder="DELETE"
                    disabled={deleting}
                    autoComplete="off"
                    autoCapitalize="off"
                    spellCheck={false}
                  />
                </Field>
                <div className="flex gap-2">
                  <Button variant="danger" loading={deleting} disabled={deleteConfirmText !== 'DELETE'} onClick={handleConfirmDeleteAccount}>
                    {deleting ? 'Deleting…' : 'Confirm deletion'}
                  </Button>
                  <Button
                    variant="secondary"
                    disabled={deleting}
                    onClick={() => {
                      setDeleteConfirmOpen(false);
                      setDeleteConfirmText('');
                    }}
                  >
                    Cancel
                  </Button>
                </div>
              </div>
            </Alert>
          )}
        </div>
      </Card>
    </div>
  );
};
