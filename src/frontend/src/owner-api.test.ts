import { describe, it, expect, vi } from 'vitest';
import { OwnerApi, ApiError, registerOwner, loginOwner, unlockOwner, fromBase64 } from './owner-api';
import { unwrapAccountKeyWithRecovery, generateRecoveryKey } from '../../crypto-core/src/index';
import type { components } from './api.generated';

describe('owner API boundary', () => {
  it('calls the default browser fetch without binding it to OwnerApi', async () => {
    const browserFetch = function (this: unknown) {
      expect(this).not.toBeInstanceOf(OwnerApi);
      return Promise.resolve(Response.json({ status: 'UP' }));
    };
    vi.stubGlobal('fetch', browserFetch);
    try {
      await expect(new OwnerApi().request('/health')).resolves.toEqual({ status: 'UP' });
    } finally { vi.unstubAllGlobals(); }
  });
  it('blocks logout without CSRF and sends a cookie-bound token when present', async () => {
    let calls = 0;
    const transport: typeof fetch = async (_url, init) => {
      calls++;
      expect(new Headers(init?.headers).get('X-DL-CSRF')).toBe('token');
      expect(init?.credentials).toBe('same-origin');
      return new Response(null, { status: 204 });
    };
    await expect(new OwnerApi(transport, () => '').logout()).rejects.toMatchObject({ code: 'CSRF_MISSING' });
    expect(calls).toBe(0);
    await new OwnerApi(transport, () => 'other=x; DL_CSRF=token').logout();
    expect(calls).toBe(1);
  });
  it('does not turn server errors into successful registration', async () => {
    const api = new OwnerApi(async () => new Response('{"code":"EMAIL_TAKEN"}', { status: 409 }));
    await expect(api.request('/auth/register', 'POST', {})).rejects.toBeInstanceOf(ApiError);
  });
  it('registers with encrypted keys, logs in and unlocks after reload; wrong password fails', async () => {
    let saved: components['schemas']['RegisterRequest'];
    let session: components['schemas']['OwnerSession'];
    const password = 'test master password 123';
    const transport: typeof fetch = async (url, init) => {
      const body = JSON.parse(String(init?.body));
      expect(String(init?.body)).not.toContain(password);
      if (String(url).endsWith('/register')) {
        saved = body;
        expect(body.ownerId).toMatch(/^[a-f0-9-]{36}$/);
        expect(fromBase64(body.encryptedPrivateKey).length).toBeGreaterThan(64);
        session = { ...body, totpEnabled: false };
        return new Response(null, { status: 201 });
      }
      if (String(url).endsWith('/prelogin')) return Response.json(saved.kdf);
      if (String(url).endsWith('/login')) {
        expect(body.authKey).toBe(saved.authKey);
        return Response.json(session);
      }
      throw Error('Unexpected endpoint');
    };
    const api = new OwnerApi(transport);
    const recovery = await registerOwner(api, 'owner@example.test', password);
    expect(recovery.length).toBeGreaterThan(50);
    const opened = await loginOwner(api, 'owner@example.test', password);
    opened.lock();
    const reloaded = await unlockOwner(session!, password);
    reloaded.lock();
    await expect(unlockOwner(session!, 'wrong password')).rejects.toThrow();
    await expect(unwrapAccountKeyWithRecovery(fromBase64(saved!.encryptedAccountKeyByRecoveryKey), generateRecoveryKey().bytes, saved!.ownerId)).rejects.toThrow();
  }, 30000);
  it('rejects excessive server KDF work before login', async () => {
    let calls = 0;
    const api = new OwnerApi(async () => { calls++; return Response.json({ algorithm: 'argon2id13', opsLimit: 100, memLimitBytes: 2 ** 40, salt: '' }); });
    await expect(loginOwner(api, 'a@b.test', 'password')).rejects.toThrow('Unsupported KDF');
    expect(calls).toBe(1);
  });
});
