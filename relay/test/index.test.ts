import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ALLOWED_HOSTS, handle, resetFallbackLimiter, target, type Env } from '../src/index';

const ORIGIN = 'https://ideaz.example';
const env: Env = { ALLOWED_ORIGINS: `${ORIGIN}, http://localhost:8080`, MAX_BODY_BYTES: '1024', RATE_LIMIT_PER_MINUTE: '3' };

function req(path: string, init: RequestInit & { origin?: string | null } = {}): Request {
  const headers = new Headers(init.headers);
  if (init.origin !== null) headers.set('origin', init.origin ?? ORIGIN);
  headers.set('cf-connecting-ip', '203.0.113.7');
  return new Request(`https://relay.example${path}`, { ...init, headers });
}

function upstreamOk() {
  return vi.fn(async (r: Request) => new Response('{"ok":true}', {
    status: 200,
    headers: { 'content-type': 'application/json', 'set-cookie': 'session=abc', 'access-control-allow-origin': '*' },
  }));
}

beforeEach(() => resetFallbackLimiter());
afterEach(() => vi.restoreAllMocks());

describe('allow-list', () => {
  it('forwards an allowed AI host with path and query', async () => {
    const up = upstreamOk();
    const res = await handle(req('/api.kilo.ai/api/gateway/chat/completions?x=1', { method: 'POST', body: '{}' }), env, up);
    expect(res.status).toBe(200);
    expect(up).toHaveBeenCalledOnce();
    expect(up.mock.calls[0][0].url).toBe('https://api.kilo.ai/api/gateway/chat/completions?x=1');
  });

  it('covers every requested provider', () => {
    for (const h of ['api.openai.com', 'api.anthropic.com', 'generativelanguage.googleapis.com', 'api.groq.com',
      'api.cerebras.ai', 'api.mistral.ai', 'api.deepseek.com', 'router.huggingface.co', 'api.kilo.ai',
      'api.llm7.io', 'oai.endpoints.kepler.ai.cloud.ovh.net', 'github.com']) expect(ALLOWED_HOSTS.has(h)).toBe(true);
  });

  it('refuses hosts that are not listed (no open proxy)', async () => {
    const up = upstreamOk();
    for (const p of ['/evil.example/x', '/api.openai.com.evil.example/v1', '/169.254.169.254/latest', '/localhost/x', '/']) {
      const res = await handle(req(p), env, up);
      expect(res.status, p).toBe(403);
    }
    expect(up).not.toHaveBeenCalled();
  });

  it('allows only git smart-HTTP on github.com', () => {
    const u = (p: string) => target(new URL(`https://relay.example${p}`));
    expect(u('/github.com/owner/repo.git/info/refs?service=git-upload-pack')?.toString())
      .toBe('https://github.com/owner/repo.git/info/refs?service=git-upload-pack');
    expect(u('/github.com/owner/repo.git/git-upload-pack')).not.toBeNull();
    expect(u('/github.com/owner/repo.git/git-receive-pack')).not.toBeNull();
    expect(u('/github.com/owner/repo.git/info/refs')).toBeNull();
    expect(u('/github.com/owner/repo.git/info/refs?service=evil')).toBeNull();
    expect(u('/github.com/login')).toBeNull();
    expect(u('/github.com/owner/repo')).toBeNull();
    expect(u('/github.com/owner/../repo.git/git-upload-pack')).toBeNull();
  });
});

describe('origin check', () => {
  it('rejects a missing or unlisted Origin before contacting upstream', async () => {
    const up = upstreamOk();
    expect((await handle(req('/api.openai.com/v1/models', { origin: null }), env, up)).status).toBe(403);
    expect((await handle(req('/api.openai.com/v1/models', { origin: 'https://other.example' }), env, up)).status).toBe(403);
    expect((await handle(req('/api.openai.com/v1/models'), {}, up)).status).toBe(403); // no ALLOWED_ORIGINS: nothing allowed
    expect(up).not.toHaveBeenCalled();
  });

  it('answers preflight itself for allowed origins', async () => {
    const up = upstreamOk();
    const res = await handle(req('/api.kilo.ai/api/gateway/chat/completions', {
      method: 'OPTIONS', headers: { 'access-control-request-headers': 'content-type,authorization' },
    }), env, up);
    expect(res.status).toBe(204);
    expect(res.headers.get('access-control-allow-origin')).toBe(ORIGIN);
    expect(res.headers.get('access-control-allow-headers')).toBe('content-type,authorization');
    expect(up).not.toHaveBeenCalled();
  });
});

describe('headers', () => {
  it('strips cookies both ways and drops origin/referer/forwarding headers', async () => {
    const up = upstreamOk();
    const res = await handle(req('/api.openai.com/v1/chat/completions', {
      method: 'POST', body: '{}',
      headers: { cookie: 'a=b', referer: 'https://ideaz.example/', authorization: 'Bearer sk-test', 'x-forwarded-for': '1.2.3.4', 'content-type': 'application/json' },
    }), env, up);
    const sent = up.mock.calls[0][0].headers;
    expect(sent.get('cookie')).toBeNull();
    expect(sent.get('origin')).toBeNull();
    expect(sent.get('referer')).toBeNull();
    expect(sent.get('x-forwarded-for')).toBeNull();
    expect(sent.get('cf-connecting-ip')).toBeNull();
    expect(sent.get('authorization')).toBe('Bearer sk-test');
    expect(res.headers.get('set-cookie')).toBeNull();
    expect(res.headers.get('access-control-allow-origin')).toBe(ORIGIN);
  });

  it('never follows or exposes redirects', async () => {
    const up = vi.fn(async (r: Request) => {
      expect(r.redirect).toBe('manual');
      return new Response(null, { status: 302, headers: { location: 'https://evil.example/' } });
    });
    const res = await handle(req('/api.openai.com/v1/models'), env, up);
    expect(res.status).toBe(302);
    expect(res.headers.get('location')).toBeNull();
  });
});

describe('logging', () => {
  it('never logs bodies, query strings or Authorization', async () => {
    const log = vi.spyOn(console, 'log').mockImplementation(() => {});
    const err = vi.spyOn(console, 'error').mockImplementation(() => {});
    await handle(req('/generativelanguage.googleapis.com/v1beta/models/x:generateContent?key=AIzaSECRET', {
      method: 'POST', body: '{"prompt":"PRIVATE-BODY"}', headers: { authorization: 'Bearer sk-SECRET' },
    }), env, upstreamOk());
    const all = [...log.mock.calls, ...err.mock.calls].flat().map(String).join('\n');
    expect(all).toContain('generativelanguage.googleapis.com');
    expect(all).not.toContain('SECRET');
    expect(all).not.toContain('PRIVATE-BODY');
  });
});

describe('limits', () => {
  it('rejects bodies over the cap, by header and by stream', async () => {
    const up = upstreamOk();
    const big = 'x'.repeat(2048);
    expect((await handle(req('/api.openai.com/v1/chat/completions', { method: 'POST', body: big }), env, up)).status).toBe(413);
    const stream = new ReadableStream({ start(c) { c.enqueue(new TextEncoder().encode(big)); c.close(); } });
    const chunked = req('/api.openai.com/v1/chat/completions', { method: 'POST', body: stream, duplex: 'half' } as RequestInit);
    expect((await handle(chunked, env, up)).status).toBe(413);
    expect(up).not.toHaveBeenCalled();
  });

  it('rate limits per IP with the fallback limiter', async () => {
    const up = upstreamOk();
    const codes = [];
    for (let i = 0; i < 4; i++) codes.push((await handle(req('/api.openai.com/v1/models'), env, up, 1000)).status);
    expect(codes).toEqual([200, 200, 200, 429]);
    // A minute later the window resets.
    expect((await handle(req('/api.openai.com/v1/models'), env, up, 62_000)).status).toBe(200);
  });

  it('uses the Workers rate-limit binding when present', async () => {
    const limiter = { limit: vi.fn(async ({ key }: { key: string }) => ({ success: key !== '203.0.113.7' })) };
    const res = await handle(req('/api.openai.com/v1/models'), { ...env, RATE_LIMITER: limiter }, upstreamOk());
    expect(res.status).toBe(429);
    expect(limiter.limit).toHaveBeenCalledWith({ key: '203.0.113.7' });
  });

  it('refuses other methods', async () => {
    expect((await handle(req('/api.openai.com/v1/models', { method: 'DELETE' }), env, upstreamOk())).status).toBe(405);
  });
});
