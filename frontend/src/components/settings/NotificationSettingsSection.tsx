import React, { useState, useEffect, useCallback } from 'react';
import {
  Bell,
  Clock,
  Save,
  Check,
  AlertCircle,
  Moon,
  Volume2,
} from 'lucide-react';
import { api } from '../../api.js';
import { useAuth } from '../../context/AuthContext.js';
import type { NotificationPreference } from '../../types.js';
import { Card, SectionHeading, Switch, Select, Button, Spinner, cn } from '../ui/index.js';
import {
  isPushNotificationSupported,
  subscribeToPushNotifications,
  unsubscribeFromPushNotifications,
} from '../../lib/pushNotifications.js';
import {
  AVAILABLE_REMINDER_TIMINGS,
  loadExtendedNotificationSettings,
  mergeNotificationPreferences,
  saveExtendedNotificationSettings,
  type FullNotificationPreference,
} from '../../lib/notifications/notificationSettings.js';

interface NotificationSettingsSectionProps {
  onOpenCustomReminders?: () => void;
}

export const NotificationSettingsSection: React.FC<NotificationSettingsSectionProps> = ({
  onOpenCustomReminders,
}) => {
  const { user } = useAuth();
  const userId = user?.id ?? '';

  const [pref, setPref] = useState<FullNotificationPreference | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [savedSuccess, setSavedSuccess] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [pushSupported, setPushSupported] = useState(false);

  useEffect(() => {
    isPushNotificationSupported().then(setPushSupported);
  }, []);

  const fetchPreferences = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await api.getNotificationPreferences();
      const ext = loadExtendedNotificationSettings(userId, window.localStorage);
      setPref(mergeNotificationPreferences(data, ext));
    } catch (err: any) {
      setError(err?.message || 'Failed to load notification preferences');
    } finally {
      setLoading(false);
    }
  }, [userId]);

  useEffect(() => {
    fetchPreferences();
  }, [fetchPreferences]);

  const handleSave = async (updates?: Partial<FullNotificationPreference>) => {
    if (!pref) return;
    const payload: FullNotificationPreference = updates ? { ...pref, ...updates } : pref;

    setSaving(true);
    setError(null);
    setSavedSuccess(false);

    try {
      // Persist extended settings per user locally and send full payload to backend
      saveExtendedNotificationSettings(
        userId,
        {
          allEnabled: payload.allEnabled,
          trackingReminders: payload.trackingReminders,
          learningReminders: payload.learningReminders,
          systemNotifications: payload.systemNotifications,
          aiReminders: payload.aiReminders,
          reminderTimings: payload.reminderTimings,
          quietHoursEnabled: payload.quietHoursEnabled,
          quietHoursStart: payload.quietHoursStart,
          quietHoursEnd: payload.quietHoursEnd,
          soundEnabled: payload.soundEnabled,
          vibrationEnabled: payload.vibrationEnabled,
          snoozeMinutes: payload.snoozeMinutes,
          escalationEnabled: payload.escalationEnabled,
          historyRetentionDays: payload.historyRetentionDays,
        },
        window.localStorage
      );

      const updated = await api.updateNotificationPreferences(payload as Partial<NotificationPreference>);
      setPref(mergeNotificationPreferences(updated, payload));
      setSavedSuccess(true);
      setTimeout(() => setSavedSuccess(false), 3000);
    } catch (err: any) {
      setError(err?.message || 'Failed to save notification preferences');
    } finally {
      setSaving(false);
    }
  };

  const handleTogglePush = async (enable: boolean) => {
    if (!pref) return;
    try {
      if (enable) {
        const granted = await subscribeToPushNotifications();
        if (granted) {
          handleSave({ pushEnabled: true });
        } else {
          setError('Browser notification permission was not granted.');
        }
      } else {
        await unsubscribeFromPushNotifications();
        handleSave({ pushEnabled: false });
      }
    } catch (err: any) {
      setError(err?.message || 'Failed to update push subscription');
    }
  };

  const toggleTiming = (minutes: number) => {
    if (!pref) return;
    const exists = pref.reminderTimings.includes(minutes);
    const next = exists
      ? pref.reminderTimings.filter(m => m !== minutes)
      : [...pref.reminderTimings, minutes].sort((a, b) => a - b);
    setPref({
      ...pref,
      reminderTimings: next.length > 0 ? next : [15],
      reminderLeadTimeMinutes: next.filter(m => m > 0)[0] ?? pref.reminderLeadTimeMinutes,
    });
  };

  if (loading) {
    return (
      <Card as="section" className="flex flex-col items-center justify-center gap-2 p-6 text-ink-muted shadow-card">
        <Spinner size="sm" />
        <span className="text-xs">Loading notification preferences...</span>
      </Card>
    );
  }

  if (!pref) return null;

  const masterDisabled = !pref.allEnabled;

  return (
    <Card as="section" aria-labelledby="notification-settings-heading" className="space-y-6 shadow-card">
      <SectionHeading
        id="notification-settings-heading"
        icon={<Bell className="h-5 w-5 text-blue-600" />}
        title="Notification & Reminder Center"
        description="Configure global alerts, categories, reminder timings, quiet hours, and escalation."
      />

      {error && (
        <div className="flex items-center gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-800 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300">
          <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" />
          <span>{error}</span>
        </div>
      )}

      {savedSuccess && (
        <div className="flex items-center gap-2 rounded-xl border border-emerald-200 bg-emerald-50 p-3 text-xs text-emerald-800 dark:border-emerald-900/50 dark:bg-emerald-950/30 dark:text-emerald-300">
          <Check className="h-4 w-4 shrink-0 text-emerald-600" />
          <span>Notification preferences updated successfully!</span>
        </div>
      )}

      {/* Global & Delivery Channels */}
      <div className="space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-ink-muted">Global &amp; Delivery Channels</h3>
        <div className="divide-y divide-line rounded-xl border border-line bg-surface-sunken/40 px-4 py-1">
          <Switch
            checked={pref.allEnabled}
            onChange={v => setPref({ ...pref, allEnabled: v })}
            label="Enable All Notifications"
            description="Master switch to pause or enable all TimeFlow reminders and alerts."
          />
          <Switch
            checked={pref.inAppEnabled}
            onChange={v => setPref({ ...pref, inAppEnabled: v })}
            disabled={masterDisabled}
            label="In-App Notification Center"
            description="Display reminders and alerts in the TimeFlow top bar bell and drawer."
          />
          <Switch
            checked={pref.emailEnabled}
            onChange={v => setPref({ ...pref, emailEnabled: v })}
            disabled={masterDisabled}
            label="Email Notifications"
            description="Receive important deadline alerts and daily briefings at your registered email."
          />
          {pushSupported && (
            <Switch
              checked={pref.pushEnabled}
              onChange={handleTogglePush}
              disabled={masterDisabled}
              label="Browser Push Notifications"
              description="Get push alerts when browser permission is granted (requires active browser or service worker)."
            />
          )}
        </div>
      </div>

      {/* Category Settings */}
      <div className="space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-ink-muted">Notification Categories</h3>
        <div className="divide-y divide-line rounded-xl border border-line bg-surface-sunken/40 px-4 py-1">
          <Switch
            checked={pref.taskReminders}
            onChange={v => setPref({ ...pref, taskReminders: v })}
            disabled={masterDisabled}
            label="Task Reminders"
            description="Upcoming scheduled tasks, high-priority alerts, and unfinished check-ins."
          />
          <Switch
            checked={pref.deadlineReminders}
            onChange={v => setPref({ ...pref, deadlineReminders: v })}
            disabled={masterDisabled}
            label="Task Deadline Warnings"
            description="Alerts before and at task deadlines."
          />
          <Switch
            checked={pref.overdueReminders}
            onChange={v => setPref({ ...pref, overdueReminders: v })}
            disabled={masterDisabled}
            label="Overdue Task Alerts"
            description="Notify when tasks are past their scheduled date and remain pending."
          />
          <Switch
            checked={pref.timetableReminders}
            onChange={v => setPref({ ...pref, timetableReminders: v })}
            disabled={masterDisabled}
            label="Timetable Notifications"
            description="Upcoming activity alerts, start prompts, and missed-start check-ins."
          />
          <Switch
            checked={pref.trackingReminders}
            onChange={v => setPref({ ...pref, trackingReminders: v })}
            disabled={masterDisabled}
            label="Time Tracking Notifications"
            description="Long-running stopwatch check-ins and session completion reminders."
          />
          <Switch
            checked={pref.roadmapReminders}
            onChange={v => setPref({ ...pref, roadmapReminders: v })}
            disabled={masterDisabled}
            label="Roadmap Notifications"
            description="Alerts for upcoming, delayed, and completed monthly milestones."
          />
          <Switch
            checked={pref.learningReminders}
            onChange={v => setPref({ ...pref, learningReminders: v })}
            disabled={masterDisabled}
            label="Learning Notifications"
            description="Study session reminders, learning goal targets, and study streak alerts."
          />
          <Switch
            checked={pref.dailyDigestEnabled}
            onChange={v => setPref({ ...pref, dailyDigestEnabled: v })}
            disabled={masterDisabled}
            label="Daily Productivity Briefing"
            description="Morning summary of today's pending tasks and scheduled events."
          />
          <Switch
            checked={pref.systemNotifications}
            onChange={v => setPref({ ...pref, systemNotifications: v })}
            disabled={masterDisabled}
            label="System Notifications"
            description="Important account, reminder delivery, and platform notices."
          />
          <Switch
            checked={pref.aiReminders}
            onChange={v => setPref({ ...pref, aiReminders: v })}
            disabled={masterDisabled}
            label="AI Assistant Suggestions"
            description="Smart focus recommendations based on your pending high-priority work."
          />
        </div>
      </div>

      {/* Reminder Timing Multi-Select */}
      <div className="space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-ink-muted">Timetable &amp; Activity Reminder Timings</h3>
        <div className="flex flex-wrap gap-2">
          {AVAILABLE_REMINDER_TIMINGS.map(opt => {
            const active = pref.reminderTimings.includes(opt.minutes);
            return (
              <button
                key={opt.minutes}
                type="button"
                disabled={masterDisabled}
                aria-pressed={active}
                onClick={() => toggleTiming(opt.minutes)}
                className={cn(
                  'min-h-10 rounded-xl border px-3 py-1.5 text-xs font-semibold transition-colors disabled:opacity-50',
                  active
                    ? 'border-brand-600 bg-brand-600 text-white shadow-xs'
                    : 'border-line bg-surface text-ink-muted hover:bg-surface-sunken hover:text-ink'
                )}
              >
                {opt.label}
              </button>
            );
          })}
        </div>
      </div>

      {/* Quiet Hours, Sound, Vibration, Escalation */}
      <div className="space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-ink-muted">Quiet Hours, Escalation &amp; Feedback</h3>
        <div className="divide-y divide-line rounded-xl border border-line bg-surface-sunken/40 px-4 py-1">
          <div className="py-2">
            <Switch
              checked={pref.quietHoursEnabled}
              onChange={v => setPref({ ...pref, quietHoursEnabled: v })}
              disabled={masterDisabled}
              label="Quiet Hours"
              description="Suppress non-urgent reminders during your rest or deep-focus hours."
            />
            {pref.quietHoursEnabled && (
              <div className="mt-3 grid grid-cols-2 gap-3 pb-2 pl-1">
                <div>
                  <label className="mb-1 flex items-center gap-1 text-xs font-semibold text-ink">
                    <Moon className="h-3.5 w-3.5 text-indigo-500" /> Start
                  </label>
                  <input
                    type="time"
                    value={pref.quietHoursStart}
                    onChange={e => setPref({ ...pref, quietHoursStart: e.target.value })}
                    className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-blue-500 focus:outline-none"
                  />
                </div>
                <div>
                  <label className="mb-1 flex items-center gap-1 text-xs font-semibold text-ink">
                    <Moon className="h-3.5 w-3.5 text-indigo-500" /> End
                  </label>
                  <input
                    type="time"
                    value={pref.quietHoursEnd}
                    onChange={e => setPref({ ...pref, quietHoursEnd: e.target.value })}
                    className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-blue-500 focus:outline-none"
                  />
                </div>
              </div>
            )}
          </div>
          <Switch
            checked={pref.escalationEnabled}
            onChange={v => setPref({ ...pref, escalationEnabled: v })}
            disabled={masterDisabled}
            label="Smart Reminder Escalation"
            description="Follow up 10m after a missed start and ask for completion after the block ends."
          />
          <Switch
            checked={pref.soundEnabled}
            onChange={v => setPref({ ...pref, soundEnabled: v })}
            disabled={masterDisabled}
            label="Notification Sound"
            description="Play alert sound for delivered notifications (where supported by device/browser)."
          />
          <Switch
            checked={pref.vibrationEnabled}
            onChange={v => setPref({ ...pref, vibrationEnabled: v })}
            disabled={masterDisabled}
            label="Vibration"
            description="Vibrate on mobile devices for high-priority notifications."
          />
        </div>
      </div>

      {/* Timing, Snooze, History & Timezone */}
      <div className="grid grid-cols-1 gap-4 pt-2 sm:grid-cols-2 lg:grid-cols-4">
        <div>
          <label className="mb-1.5 block text-xs font-bold text-ink">Snooze Duration</label>
          <Select
            value={pref.snoozeMinutes}
            onChange={e => setPref({ ...pref, snoozeMinutes: Number(e.target.value) })}
          >
            <option value={5}>5 minutes</option>
            <option value={10}>10 minutes</option>
            <option value={15}>15 minutes</option>
            <option value={30}>30 minutes</option>
          </Select>
          <p className="mt-1 text-[11px] text-ink-subtle">Default snooze &amp; remind-later delay</p>
        </div>

        <div>
          <label className="mb-1.5 block text-xs font-bold text-ink">Daily Briefing Time</label>
          <input
            type="time"
            value={pref.dailyDigestTime}
            onChange={e => setPref({ ...pref, dailyDigestTime: e.target.value })}
            className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-blue-500 focus:outline-none"
          />
          <p className="mt-1 text-[11px] text-ink-subtle">Local time for your daily plan</p>
        </div>

        <div>
          <label className="mb-1.5 block text-xs font-bold text-ink">Notification History</label>
          <Select
            value={pref.historyRetentionDays}
            onChange={e => setPref({ ...pref, historyRetentionDays: Number(e.target.value) })}
          >
            <option value={7}>Keep 7 days</option>
            <option value={14}>Keep 14 days</option>
            <option value={30}>Keep 30 days</option>
            <option value={90}>Keep 90 days</option>
          </Select>
          <p className="mt-1 text-[11px] text-ink-subtle">Retention window for past alerts</p>
        </div>

        <div>
          <label className="mb-1.5 block text-xs font-bold text-ink">User Timezone</label>
          <Select
            value={pref.timezone}
            onChange={e => setPref({ ...pref, timezone: e.target.value })}
          >
            <option value="Asia/Kolkata">Asia/Kolkata (IST)</option>
            <option value="UTC">UTC (Universal)</option>
            <option value="America/New_York">America/New_York (EST/EDT)</option>
            <option value="America/Los_Angeles">America/Los_Angeles (PST/PDT)</option>
            <option value="America/Chicago">America/Chicago (CST/CDT)</option>
            <option value="Europe/London">Europe/London (GMT/BST)</option>
            <option value="Europe/Berlin">Europe/Berlin (CET/CEST)</option>
            <option value="Asia/Tokyo">Asia/Tokyo (JST)</option>
            <option value="Australia/Sydney">Australia/Sydney (AEST/AEDT)</option>
          </Select>
          <p className="mt-1 text-[11px] text-ink-subtle">Timezone for reminder scheduling</p>
        </div>
      </div>

      {/* Custom Reminders Link & Save Bar */}
      <div className="flex flex-col items-center justify-between gap-3 border-t border-line pt-4 sm:flex-row">
        {onOpenCustomReminders && (
          <Button
            type="button"
            variant="secondary"
            size="sm"
            leadingIcon={<Clock className="h-4 w-4" />}
            onClick={onOpenCustomReminders}
            className="w-full sm:w-auto"
          >
            Manage Custom Reminders
          </Button>
        )}

        <Button
          type="button"
          size="sm"
          disabled={saving}
          leadingIcon={saving ? <Spinner size="sm" /> : <Save className="h-4 w-4" />}
          onClick={() => handleSave()}
          className="w-full sm:ml-auto sm:w-auto"
        >
          {saving ? 'Saving...' : 'Save Notification Preferences'}
        </Button>
      </div>
    </Card>
  );
};
