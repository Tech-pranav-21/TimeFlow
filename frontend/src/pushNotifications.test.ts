import test from 'node:test';
import assert from 'node:assert/strict';

test('push subscription reuses the browser subscription and synchronizes it to the API', async () => {
  const originalFetch = globalThis.fetch;
  const originalWindow = globalThis.window;
  const navigatorDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'navigator');
  const originalNotification = globalThis.Notification;
  const calls: string[] = [];
  const subscription = {
    endpoint: 'https://push.example.test/subscription',
    toJSON: () => ({ keys: { p256dh: 'key', auth: 'auth' } }),
  };

  Object.assign(globalThis, {
    window: { PushManager: class {}, Notification: class {}, atob: globalThis.atob },
    Notification: { requestPermission: async () => 'granted' },
    fetch: async (input: RequestInfo | URL) => {
      calls.push(input.toString());
      if (input.toString().includes('/public-key')) {
        return new Response(JSON.stringify({ publicKey: 'AQ', configured: true }), { status: 200 });
      }
      return new Response(JSON.stringify({ success: true }), { status: 200 });
    },
  });
  Object.defineProperty(globalThis, 'navigator', { configurable: true, value: {
    serviceWorker: { register: async () => ({ pushManager: { getSubscription: async () => subscription } }) },
  } });

  try {
    const { subscribeToPushNotifications } = await import('./lib/pushNotifications.js');
    assert.equal(await subscribeToPushNotifications(), true);
    assert.ok(calls.some(url => url.includes('/notifications/push/subscribe')));
  } finally {
    Object.assign(globalThis, {
      fetch: originalFetch,
      window: originalWindow,
      Notification: originalNotification,
    });
    if (navigatorDescriptor) Object.defineProperty(globalThis, 'navigator', navigatorDescriptor);
  }
});

test('push subscription fails safely when the server has no VAPID configuration', async () => {
  const originalFetch = globalThis.fetch;
  const originalWindow = globalThis.window;
  const navigatorDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'navigator');
  const originalNotification = globalThis.Notification;
  Object.assign(globalThis, {
    window: { PushManager: class {}, Notification: class {}, atob: globalThis.atob },
    Notification: { requestPermission: async () => 'granted' },
    fetch: async () => new Response(JSON.stringify({ publicKey: '', configured: false }), { status: 200 }),
  });
  Object.defineProperty(globalThis, 'navigator', { configurable: true, value: { serviceWorker: { register: async () => ({ pushManager: {} }) } } });

  try {
    const { subscribeToPushNotifications } = await import('./lib/pushNotifications.js');
    await assert.rejects(subscribeToPushNotifications(), /not configured/);
  } finally {
    Object.assign(globalThis, {
      fetch: originalFetch,
      window: originalWindow,
      Notification: originalNotification,
    });
    if (navigatorDescriptor) Object.defineProperty(globalThis, 'navigator', navigatorDescriptor);
  }
});
