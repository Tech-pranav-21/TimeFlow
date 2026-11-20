import React, { useState, useEffect, useCallback } from 'react';
import {
  Bell,
  Mail,
  Globe,
  Clock,
  Sparkles,
  Calendar,
  CheckSquare,
  Milestone,
  Save,
  Check,
  AlertCircle
} from 'lucide-react';
import { api } from '../../api.js';
import type { NotificationPreference } from '../../types.js';
import { Card, SectionHeading, Switch, Select, Button, Spinner, cn } from '../ui/index.js';
import {
  isPushNotificationSupported,
  subscribeToPushNotifications,
  unsubscribeFromPushNotifications
} from '../../lib/pushNotifications.js';

interface NotificationSettingsSectionProps {
  onOpenCustomReminders?: () => void;
}

export const NotificationSettingsSection: React.FC<NotificationSettingsSectionProps> = ({
  onOpenCustomReminders,
}) => {
  const [pref, setPref] = useState<NotificationPreference | null>(null);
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
      setPref(data);
    } catch (err: any) {
      setError(err?.message || 'Failed to load notification preferences');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchPreferences();
  }, [fetchPreferences]);

  const handleSave = async (updates?: Partial<NotificationPreference>) => {
    if (!pref) return;
    const payload = updates ? { ...pref, ...updates } : pref;

    setSaving(true);
    setError(null);
    setSavedSuccess(false);

    try {
      const updated = await api.updateNotificationPreferences(payload);
      setPref(updated);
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

  if (loading) {
    return (
      <Card as="section" className="shadow-card p-6 flex flex-col items-center justify-center gap-2 text-ink-muted">
        <Spinner size="sm" />
        <span className="text-xs">Loading notification preferences...</span>
      </Card>
    );
  }

  if (!pref) return null;

  return (
    <Card as="section" aria-labelledby="notification-settings-heading" className="shadow-card space-y-6">
      <SectionHeading
        id="notification-settings-heading"
        icon={<Bell className="h-5 w-5 text-blue-600" />}
        title="Notification & Reminder Center"
        description="Configure in-app alerts, email updates, and smart productivity triggers."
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

      {/* Delivery Channels */}
      <div className="space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-ink-muted">Delivery Channels</h3>
        <div className="divide-y divide-line rounded-xl border border-line bg-surface-sunken/40 px-4 py-1">
          <Switch
            checked={pref.inAppEnabled}
            onChange={v => setPref({ ...pref, inAppEnabled: v })}
            label="In-App Notification Center"
            description="Display reminders and alerts in the TimeFlow top bar bell and drawer."
          />
          <Switch
            checked={pref.emailEnabled}
            onChange={v => setPref({ ...pref, emailEnabled: v })}
            label="Email Notifications"
            description="Receive important deadline alerts and daily briefings at your registered email."
          />
          {pushSupported && (
            <Switch
              checked={pref.pushEnabled}
              onChange={handleTogglePush}
              label="Browser Push Notifications"
              description="Get real-time push alerts on your desktop even when TimeFlow is closed."
            />
          )}
        </div>
      </div>

      {/* Smart Productivity Reminders */}
      <div className="space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-ink-muted">Smart Productivity Triggers</h3>
        <div className="divide-y divide-line rounded-xl border border-line bg-surface-sunken/40 px-4 py-1">
          <Switch
            checked={pref.taskReminders}
            onChange={v => setPref({ ...pref, taskReminders: v })}
            disabled={!pref.inAppEnabled && !pref.emailEnabled && !pref.pushEnabled}
            label="Upcoming Task Reminders"
            description="Alerts when scheduled tasks are approaching their designated time."
          />
          <Switch
            checked={pref.deadlineReminders}
            onChange={v => setPref({ ...pref, deadlineReminders: v })}
            disabled={!pref.inAppEnabled && !pref.emailEnabled && !pref.pushEnabled}
            label="Task Deadline Warnings"
            description="Alerts before task deadlines expire."
          />
          <Switch
            checked={pref.overdueReminders}
            onChange={v => setPref({ ...pref, overdueReminders: v })}
            disabled={!pref.inAppEnabled && !pref.emailEnabled && !pref.pushEnabled}
            label="Overdue Task Alerts"
            description="Notify when tasks are past their scheduled date and remain pending."
          />
          <Switch
            checked={pref.timetableReminders}
            onChange={v => setPref({ ...pref, timetableReminders: v })}
            disabled={!pref.inAppEnabled && !pref.emailEnabled && !pref.pushEnabled}
            label="Timetable Block Reminders"
            description="Notify before an upcoming scheduled timetable block begins."
          />
          <Switch
            checked={pref.roadmapReminders}
            onChange={v => setPref({ ...pref, roadmapReminders: v })}
            disabled={!pref.inAppEnabled && !pref.emailEnabled && !pref.pushEnabled}
            label="Roadmap Milestone Reminders"
            description="Alerts when monthly goals and learning milestones approach completion."
          />
          <Switch
            checked={pref.dailyDigestEnabled}
            onChange={v => setPref({ ...pref, dailyDigestEnabled: v })}
            disabled={!pref.inAppEnabled && !pref.emailEnabled && !pref.pushEnabled}
            label="Daily Productivity Briefing"
            description="Morning summary of today's pending tasks and scheduled events."
          />
        </div>
      </div>

      {/* Timing & Timezone */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4 pt-2">
        <div>
          <label className="block text-xs font-bold text-ink mb-1.5">Reminder Lead Time</label>
          <Select
            value={pref.reminderLeadTimeMinutes}
            onChange={e => setPref({ ...pref, reminderLeadTimeMinutes: Number(e.target.value) })}
          >
            <option value={5}>5 minutes before</option>
            <option value={10}>10 minutes before</option>
            <option value={15}>15 minutes before</option>
            <option value={30}>30 minutes before</option>
            <option value={60}>1 hour before</option>
          </Select>
          <p className="text-[11px] text-ink-subtle mt-1">Lead time for task and timetable alerts</p>
        </div>

        <div>
          <label className="block text-xs font-bold text-ink mb-1.5">Daily Briefing Time</label>
          <input
            type="time"
            value={pref.dailyDigestTime}
            onChange={e => setPref({ ...pref, dailyDigestTime: e.target.value })}
            className="w-full rounded-xl border border-line bg-surface px-3 py-2 text-sm text-ink focus:border-blue-500 focus:outline-none"
          />
          <p className="text-[11px] text-ink-subtle mt-1">Local time for your daily productivity plan</p>
        </div>

        <div>
          <label className="block text-xs font-bold text-ink mb-1.5">User Timezone</label>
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
          <p className="text-[11px] text-ink-subtle mt-1">Timezone for reminder schedule calculation</p>
        </div>
      </div>

      {/* Custom Reminders Link & Save Bar */}
      <div className="flex flex-col sm:flex-row items-center justify-between gap-3 pt-4 border-t border-line">
        {onOpenCustomReminders && (
          <Button
            type="button"
            variant="secondary"
            size="sm"
            icon={<Clock className="h-4 w-4" />}
            onClick={onOpenCustomReminders}
          >
            Manage Custom Reminders
          </Button>
        )}

        <Button
          type="button"
          size="sm"
          disabled={saving}
          icon={saving ? <Spinner size="sm" /> : <Save className="h-4 w-4" />}
          onClick={() => handleSave()}
          className="ml-auto"
        >
          {saving ? 'Saving...' : 'Save Notification Preferences'}
        </Button>
      </div>
    </Card>
  );
};
