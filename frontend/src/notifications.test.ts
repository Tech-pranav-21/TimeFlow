import test from 'node:test';
import assert from 'node:assert/strict';
import { api } from './api.js';
import type { AppNotification, NotificationPreference, CustomReminder } from './types.js';

test('Phase 6: Notifications & Reminders API and State', async t => {
  // Mock global fetch for testing
  const originalFetch = globalThis.fetch;

  t.afterEach(() => {
    globalThis.fetch = originalFetch;
  });

  await t.test('listNotifications sends GET to /api/notifications with query parameters', async () => {
    let capturedUrl = '';
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      capturedUrl = input.toString();
      return new Response(
        JSON.stringify({
          items: [
            {
              id: 'n-1',
              userId: 'u-1',
              title: 'Task Due Soon: Review PR',
              message: 'Your task is scheduled for 14:30 today.',
              category: 'TASK',
              priority: 'NORMAL',
              read: false,
              referenceType: 'task',
              referenceId: 't-123',
              createdAt: '2026-11-20T10:00:00Z',
            },
          ],
          totalElements: 1,
          totalPages: 1,
          currentPage: 0,
          pageSize: 20,
          unreadCount: 1,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    }) as any;

    const res = await api.listNotifications(true, 0, 10);
    assert.ok(capturedUrl.includes('/notifications?unreadOnly=true&page=0&size=10'));
    assert.equal(res.items.length, 1);
    assert.equal(res.items[0].title, 'Task Due Soon: Review PR');
    assert.equal(res.unreadCount, 1);
  });

  await t.test('getUnreadNotificationCount queries /api/notifications/unread-count', async () => {
    let capturedUrl = '';
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      capturedUrl = input.toString();
      return new Response(JSON.stringify({ unreadCount: 3 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as any;

    const res = await api.getUnreadNotificationCount();
    assert.ok(capturedUrl.includes('/notifications/unread-count'));
    assert.equal(res.unreadCount, 3);
  });

  await t.test('markNotificationAsRead sends PATCH to /api/notifications/:id/read', async () => {
    let capturedMethod = '';
    let capturedUrl = '';
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      capturedUrl = input.toString();
      capturedMethod = init?.method || '';
      return new Response(JSON.stringify({ success: true, unreadCount: 2 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as any;

    const res = await api.markNotificationAsRead('notif-456');
    assert.equal(capturedMethod, 'PATCH');
    assert.ok(capturedUrl.endsWith('/notifications/notif-456/read'));
    assert.equal(res.success, true);
    assert.equal(res.unreadCount, 2);
  });

  await t.test('markAllNotificationsAsRead sends POST to /api/notifications/mark-all-read', async () => {
    let capturedMethod = '';
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      capturedMethod = init?.method || '';
      return new Response(JSON.stringify({ success: true, updatedCount: 5, unreadCount: 0 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as any;

    const res = await api.markAllNotificationsAsRead();
    assert.equal(capturedMethod, 'POST');
    assert.equal(res.updatedCount, 5);
    assert.equal(res.unreadCount, 0);
  });

  await t.test('deleteNotification sends DELETE to /api/notifications/:id', async () => {
    let capturedMethod = '';
    let capturedUrl = '';
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      capturedUrl = input.toString();
      capturedMethod = init?.method || '';
      return new Response(JSON.stringify({ success: true, unreadCount: 1 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as any;

    const res = await api.deleteNotification('notif-789');
    assert.equal(capturedMethod, 'DELETE');
    assert.ok(capturedUrl.endsWith('/notifications/notif-789'));
    assert.equal(res.success, true);
  });

  await t.test('notification preferences get and update', async () => {
    const samplePref: NotificationPreference = {
      userId: 'user-1',
      inAppEnabled: true,
      emailEnabled: true,
      pushEnabled: false,
      taskReminders: true,
      deadlineReminders: true,
      overdueReminders: true,
      timetableReminders: true,
      roadmapReminders: true,
      dailyDigestEnabled: true,
      dailyDigestTime: '08:30',
      customRemindersEnabled: true,
      reminderLeadTimeMinutes: 20,
      timezone: 'America/New_York',
      updatedAt: '2026-11-20T10:00:00Z',
    };

    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      if (init?.method === 'PUT') {
        const body = JSON.parse(init.body as string);
        return new Response(JSON.stringify({ ...samplePref, ...body }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response(JSON.stringify(samplePref), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as any;

    const fetched = await api.getNotificationPreferences();
    assert.equal(fetched.dailyDigestTime, '08:30');
    assert.equal(fetched.timezone, 'America/New_York');

    const updated = await api.updateNotificationPreferences({ reminderLeadTimeMinutes: 30, emailEnabled: false });
    assert.equal(updated.reminderLeadTimeMinutes, 30);
    assert.equal(updated.emailEnabled, false);
  });

  await t.test('custom reminders CRUD operations', async () => {
    const sampleReminder: CustomReminder = {
      id: 'rem-1',
      userId: 'user-1',
      title: 'Take vitamins',
      description: 'Vitamin C & Zinc',
      remindAt: '2026-11-20T14:00:00Z',
      repeatOption: 'DAILY',
      active: true,
      deliveryPreference: 'BOTH',
      createdAt: '2026-11-20T08:00:00Z',
      updatedAt: '2026-11-20T08:00:00Z',
    };

    let postBody: any = null;
    let putBody: any = null;

    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = input.toString();
      if (init?.method === 'POST') {
        postBody = JSON.parse(init.body as string);
        return new Response(JSON.stringify({ ...sampleReminder, ...postBody, id: 'rem-new' }), {
          status: 201,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      if (init?.method === 'PUT') {
        putBody = JSON.parse(init.body as string);
        return new Response(JSON.stringify({ ...sampleReminder, ...putBody }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      if (init?.method === 'DELETE') {
        return new Response(JSON.stringify({ success: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response(JSON.stringify([sampleReminder]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as any;

    const list = await api.listCustomReminders();
    assert.equal(list.length, 1);
    assert.equal(list[0].title, 'Take vitamins');

    const created = await api.createCustomReminder({
      title: 'Dentist appointment',
      remindAt: '2026-11-25T11:00:00Z',
      repeatOption: 'NONE',
      deliveryPreference: 'IN_APP',
    });
    assert.equal(created.id, 'rem-new');
    assert.equal(postBody.title, 'Dentist appointment');

    const updated = await api.updateCustomReminder('rem-1', { active: false });
    assert.equal(updated.active, false);
    assert.equal(putBody.active, false);

    const deleted = await api.deleteCustomReminder('rem-1');
    assert.equal(deleted.success, true);
  });
});
