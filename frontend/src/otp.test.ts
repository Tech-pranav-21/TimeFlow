import { test, describe, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { api, authStorage } from './api.js';

// Setup fake localStorage for Node test runner
const createMockStorage = () => {
  const store = new Map<string, string>();
  return {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => store.set(key, value),
    removeItem: (key: string) => store.delete(key),
    clear: () => store.clear(),
  };
};

if (typeof globalThis.localStorage === 'undefined') {
  (globalThis as any).localStorage = createMockStorage();
}

describe('Phase 4: OTP Authentication & Password Recovery API', () => {
  let capturedFetch: { url: string; options: RequestInit } | null = null;
  let mockFetchResponse: { status: number; ok: boolean; json: () => Promise<any> };

  beforeEach(() => {
    capturedFetch = null;
    authStorage.clear();
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({ message: 'Success' }),
    };

    (globalThis as any).fetch = async (url: string, options: RequestInit) => {
      capturedFetch = { url, options };
      return {
        status: mockFetchResponse.status,
        ok: mockFetchResponse.ok,
        json: mockFetchResponse.json,
        text: async () => JSON.stringify(await mockFetchResponse.json()),
        headers: new Headers({ 'content-type': 'application/json' }),
      };
    };
  });

  // ---------------------------------------------------------------------------
  // Registration OTP Tests
  // ---------------------------------------------------------------------------

  test('requestRegistrationOtp sends POST to /auth/register/send-otp with user details', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'Verification code sent to your email.',
        email: 'test@example.com',
        cooldownSeconds: 60,
      }),
    };

    const res = await api.requestRegistrationOtp('test@example.com', 'testuser', 'password123');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/register/send-otp'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.email, 'test@example.com');
    assert.equal(body.username, 'testuser');
    assert.equal(body.password, 'password123');
    assert.equal(res.email, 'test@example.com');
    assert.equal(res.cooldownSeconds, 60);
  });

  test('requestRegistrationOtp handles duplicate username HTTP 409 conflict error', async () => {
    mockFetchResponse = {
      status: 409,
      ok: false,
      json: async () => ({
        error: 'Username is already in use',
      }),
    };

    await assert.rejects(
      async () => {
        await api.requestRegistrationOtp('new@example.com', 'Pranav', 'password123');
      },
      (err: Error) => {
        assert.equal(err.message, 'Username is already in use');
        return true;
      }
    );
  });

  test('requestRegistrationOtp handles Resend restriction HTTP 403 error', async () => {
    mockFetchResponse = {
      status: 403,
      ok: false,
      json: async () => ({
        error: 'Email delivery restricted: Email provider is in testing mode and only permits sending to verified addresses.',
      }),
    };

    await assert.rejects(
      async () => {
        await api.requestRegistrationOtp('new@example.com', 'testuser', 'password123');
      },
      (err: Error) => {
        assert.ok(err.message.includes('Email delivery restricted'));
        return true;
      }
    );
  });

  test('checkUsername queries /auth/check-username for availability', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        available: true,
        message: 'Username is available',
      }),
    };

    const res = await api.checkUsername('newuser');
    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.includes('/auth/check-username?username=newuser'));
    assert.equal(res.available, true);
  });

  test('verifyRegistrationOtp sends POST to /auth/register/verify-otp and stores session', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'Email verified successfully! Registration is complete.',
        token: 'mock-jwt-token-xyz',
        user: {
          id: 'user-uuid-1',
          email: 'test@example.com',
          username: 'testuser',
          createdAt: new Date().toISOString(),
          emailVerified: true,
        },
      }),
    };

    const res = await api.verifyRegistrationOtp('test@example.com', '123456');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/register/verify-otp'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.email, 'test@example.com');
    assert.equal(body.otp, '123456');

    // Asserts session tokens are persisted
    assert.equal(authStorage.getToken(), 'mock-jwt-token-xyz');
    assert.equal(authStorage.getUser()?.email, 'test@example.com');
    assert.equal(authStorage.getUser()?.emailVerified, true);
    assert.equal(res.token, 'mock-jwt-token-xyz');
  });

  test('resendRegistrationOtp sends POST to /auth/register/resend-otp', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'A new verification code has been sent to your email.',
        email: 'test@example.com',
        cooldownSeconds: 60,
      }),
    };

    const res = await api.resendRegistrationOtp('test@example.com');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/register/resend-otp'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.email, 'test@example.com');
    assert.equal(res.cooldownSeconds, 60);
  });

  // ---------------------------------------------------------------------------
  // Password Recovery OTP Tests
  // ---------------------------------------------------------------------------

  test('requestPasswordReset sends POST to /auth/forgot-password', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'If that email is registered, a password reset code has been sent.',
        cooldownSeconds: 60,
      }),
    };

    const res = await api.requestPasswordReset('forgot@example.com');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/forgot-password'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.email, 'forgot@example.com');
    assert.equal(res.message, 'If that email is registered, a password reset code has been sent.');
  });

  test('verifyPasswordResetOtp sends POST to /auth/forgot-password/verify-otp and returns resetToken', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'Code verified successfully.',
        resetToken: 'reset-token-64-hex-characters-xyz',
      }),
    };

    const res = await api.verifyPasswordResetOtp('forgot@example.com', '654321');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/forgot-password/verify-otp'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.email, 'forgot@example.com');
    assert.equal(body.otp, '654321');
    assert.equal(res.resetToken, 'reset-token-64-hex-characters-xyz');
  });

  test('resendPasswordResetOtp sends POST to /auth/forgot-password/resend-otp', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'If that email is registered, a new password reset code has been sent.',
        cooldownSeconds: 60,
      }),
    };

    const res = await api.resendPasswordResetOtp('forgot@example.com');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/forgot-password/resend-otp'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.email, 'forgot@example.com');
    assert.equal(res.cooldownSeconds, 60);
  });

  test('resetPassword sends POST to /auth/reset-password with token and new password', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        message: 'Password has been successfully reset. You may now log in with your new password.',
      }),
    };

    const res = await api.resetPassword('reset-token-64-hex-characters-xyz', 'brandNewPassword123');

    assert.ok(capturedFetch);
    assert.ok(capturedFetch.url.endsWith('/auth/reset-password'));
    assert.equal(capturedFetch.options.method, 'POST');
    const body = JSON.parse(capturedFetch.options.body as string);
    assert.equal(body.token, 'reset-token-64-hex-characters-xyz');
    assert.equal(body.newPassword, 'brandNewPassword123');
    assert.ok(res.message.includes('successfully reset'));
  });

  test('unverified email error handling during login', async () => {
    mockFetchResponse = {
      status: 400,
      ok: false,
      json: async () => ({
        error: 'Email is not verified. Please verify your email before logging in.',
      }),
    };

    await assert.rejects(
      async () => {
        await api.login('unverified@example.com', 'password123');
      },
      (err: Error) => {
        assert.ok(err.message.includes('Email is not verified'));
        return true;
      }
    );
  });

  test('verifyRegistrationOtp handles incorrect OTP error from backend', async () => {
    mockFetchResponse = {
      status: 400,
      ok: false,
      json: async () => ({
        error: 'Invalid verification code. 4 attempts remaining.',
      }),
    };

    await assert.rejects(
      async () => {
        await api.verifyRegistrationOtp('test@example.com', '999999');
      },
      (err: Error) => {
        assert.ok(err.message.includes('Invalid verification code'));
        return true;
      }
    );
    assert.equal(authStorage.getToken(), null);
  });

  test('verifyRegistrationOtp handles expired OTP error from backend', async () => {
    mockFetchResponse = {
      status: 400,
      ok: false,
      json: async () => ({
        error: 'Verification code has expired. Please request a new code.',
      }),
    };

    await assert.rejects(
      async () => {
        await api.verifyRegistrationOtp('test@example.com', '123456');
      },
      (err: Error) => {
        assert.ok(err.message.includes('expired'));
        return true;
      }
    );
    assert.equal(authStorage.getToken(), null);
  });

  test('verifyRegistrationOtp handles maximum attempts exceeded error', async () => {
    mockFetchResponse = {
      status: 400,
      ok: false,
      json: async () => ({
        error: 'Maximum verification attempts exceeded. Please request a new code.',
      }),
    };

    await assert.rejects(
      async () => {
        await api.verifyRegistrationOtp('test@example.com', '123456');
      },
      (err: Error) => {
        assert.ok(err.message.includes('Maximum verification attempts exceeded'));
        return true;
      }
    );
    assert.equal(authStorage.getToken(), null);
  });

  test('resendRegistrationOtp handles rate limit error response', async () => {
    mockFetchResponse = {
      status: 400,
      ok: false,
      json: async () => ({
        error: 'Please wait 45 seconds before requesting a new code.',
      }),
    };

    await assert.rejects(
      async () => {
        await api.resendRegistrationOtp('test@example.com');
      },
      (err: Error) => {
        assert.ok(err.message.includes('Please wait'));
        return true;
      }
    );
  });

  test('existing verified user login succeeds and stores session', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        token: 'login-jwt-token-123',
        user: {
          id: 'user-1',
          email: 'verified@example.com',
          username: 'verifieduser',
          createdAt: new Date().toISOString(),
          emailVerified: true,
        },
      }),
    };

    const res = await api.login('verified@example.com', 'password123');

    assert.equal(res.token, 'login-jwt-token-123');
    assert.equal(authStorage.getToken(), 'login-jwt-token-123');
    assert.equal(authStorage.getUser()?.email, 'verified@example.com');
    assert.equal(authStorage.getUser()?.emailVerified, true);
  });

  test('demo login sets up temporary demo user and token', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        token: 'demo-jwt-token-abc',
        user: {
          id: 'demo-user-id',
          email: 'demo@timeflow.test',
          username: 'Demo User',
          createdAt: new Date().toISOString(),
          emailVerified: true,
        },
      }),
    };

    const res = await api.startDemo();

    assert.equal(res.token, 'demo-jwt-token-abc');
    assert.equal(authStorage.getToken(), 'demo-jwt-token-abc');
    assert.equal(authStorage.getUser()?.email, 'demo@timeflow.test');
  });

  test('persistent login restores session from storage correctly', async () => {
    authStorage.setToken('stored-session-token');
    authStorage.setUser({
      id: 'stored-id',
      email: 'saved@example.com',
      username: 'saveduser',
      createdAt: new Date().toISOString(),
      emailVerified: true,
    });

    assert.equal(authStorage.getToken(), 'stored-session-token');
    assert.equal(authStorage.getUser()?.email, 'saved@example.com');

    // getMe confirms session with backend
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        user: {
          id: 'stored-id',
          email: 'saved@example.com',
          username: 'saveduser',
          createdAt: new Date().toISOString(),
          emailVerified: true,
        },
      }),
    };

    const me = await api.getMe();
    assert.equal(me.user.email, 'saved@example.com');
  });

  // ---------------------------------------------------------------------------
  // Registration OTP Disabled / Feature Flag Tests
  // ---------------------------------------------------------------------------

  test('getAuthConfig retrieves feature flag configuration from /auth/config', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({ registrationOtpEnabled: false }),
    };

    const config = await api.getAuthConfig();
    assert.equal(config.registrationOtpEnabled, false);
    assert.ok(capturedFetch?.url.endsWith('/auth/config'));
  });

  test('signup directly registers user without OTP and saves session with unverified email', async () => {
    mockFetchResponse = {
      status: 200,
      ok: true,
      json: async () => ({
        token: 'direct-jwt-token-xyz',
        user: {
          id: 'new-user-id',
          email: 'direct@example.com',
          username: 'directuser',
          createdAt: new Date().toISOString(),
          emailVerified: false,
        },
        message: 'Registration successful.',
      }),
    };

    const res = await api.signup('direct@example.com', 'directuser', 'password123');
    assert.equal(res.token, 'direct-jwt-token-xyz');
    assert.equal(res.user.emailVerified, false);
    assert.equal(authStorage.getToken(), 'direct-jwt-token-xyz');
    assert.equal(authStorage.getUser()?.email, 'direct@example.com');
    assert.equal(authStorage.getUser()?.emailVerified, false);
    assert.ok(capturedFetch?.url.endsWith('/auth/signup'));
  });
});
