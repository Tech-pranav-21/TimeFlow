import type { AppNotification, NotificationCategory } from '../../types.js';
import { isWithinQuietHours, type FullNotificationPreference } from './notificationSettings.js';

/**
 * Android Notification Channels planned for Stage 2 Capacitor integration.
 * Kept here so web & future native Android implementations share identical channel IDs and grouping.
 */
export const ANDROID_NOTIFICATION_CHANNELS = [
  { id: 'timeflow_tasks', name: 'Tasks & Deadlines', importance: 'high', group: 'productivity' },
  { id: 'timeflow_timetable', name: 'Timetable & Schedule', importance: 'high', group: 'productivity' },
  { id: 'timeflow_tracking', name: 'Time Tracking', importance: 'default', group: 'productivity' },
  { id: 'timeflow_roadmap', name: 'Roadmap & Learning', importance: 'default', group: 'growth' },
  { id: 'timeflow_daily', name: 'Daily Briefing & AI', importance: 'low', group: 'insights' },
  { id: 'timeflow_system', name: 'System Alerts', importance: 'default', group: 'system' },
] as const;

export function channelForCategory(category: NotificationCategory): string {
  switch (category) {
    case 'TASK':
      return 'timeflow_tasks';
    case 'TIMETABLE':
      return 'timeflow_timetable';
    case 'TRACKING':
      return 'timeflow_tracking';
    case 'ROADMAP':
    case 'LEARNING':
      return 'timeflow_roadmap';
    case 'DAILY':
    case 'AI':
      return 'timeflow_daily';
    default:
      return 'timeflow_system';
  }
}

/**
 * Adapter interface for future Capacitor LocalNotifications / PushNotifications bridge.
 * Not implemented in this web-only stage (no Capacitor dependency added yet).
 */
export interface NativeNotificationBridge {
  isNativeAvailable(): boolean;
  requestPermission(): Promise<'granted' | 'denied' | 'prompt'>;
  scheduleLocal(notification: AppNotification, at: Date): Promise<void>;
  cancelLocal(dedupKey: string): Promise<void>;
}

/**
 * Redacts potentially sensitive text for lock-screen / OS-level browser notifications.
 */
export function buildSafeDeliveryBody(notification: AppNotification): string {
  if (notification.category === 'SYSTEM') {
    return 'You have a new TimeFlow account or system update. Open the app to view details.';
  }
  return notification.message;
}

/**
 * Dispatches a browser Notification if permission is granted, push/browser alerts are enabled,
 * and we are outside quiet hours (unless URGENT).
 * Note: Browser JS cannot schedule notifications when the browser is closed/suspended.
 */
export function deliverBrowserNotification(
  notification: AppNotification,
  preferences: FullNotificationPreference,
  now: Date = new Date()
): boolean {
  if (!preferences.allEnabled || !preferences.pushEnabled) return false;
  if (isWithinQuietHours(preferences, now) && notification.priority !== 'URGENT') return false;
  if (typeof window === 'undefined' || !('Notification' in window)) return false;
  if (window.Notification.permission !== 'granted') return false;

  try {
    new window.Notification(notification.title, {
      body: buildSafeDeliveryBody(notification),
      tag: notification.dedupKey || notification.id,
      silent: !preferences.soundEnabled,
    });
    return true;
  } catch {
    return false;
  }
}
