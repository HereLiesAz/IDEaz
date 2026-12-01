/**
 * IDEaz relay: a Cloudflare Worker that forwards browser requests the IDEaz PWA
 * cannot make directly because the destination does not answer CORS.
 *
 *   https://<relay>/<host>/<path>?<query>  ->  https://<host>/<path>?<query>
 *
 * It is deliberately not a general proxy:
 *  - only hosts in ALLOWED_HOSTS, and on github.com only git smart-HTTP paths;
 *  - only requests whose Origin is in the ALLOWED_ORIGINS variable;
 *  - cookies are stripped both ways and redirects are never followed;
 *  - request bodies are capped (MAX_BODY_BYTES) and requests are rate limited
 *    per client IP;
 *  - nothing logs a request body, a query string or an Authorization header.
 */

export interface RateLimiter {
  limit(options: { key: string }): Promise<{ success: boolean }>;
}

export interface Env {
  /** Comma-separated exact origins, e.g. "https://ideaz.example,http://localhost:8080". Required. */
  ALLOWED_ORIGINS?: string;
  /** Request body cap in bytes. Default 8 MiB. */
  MAX_BODY_BYTES?: string;
  /** Workers Rate Limiting binding ([[ratelimits]] in wrangler.toml). Falls back to a per-isolate counter. */
  RATE_LIMITER?: RateLimiter;
  /** Requests per minute per IP for the fallback limiter. Default 60. */
  RATE_LIMIT_PER_MINUTE?: string;
}

/** Must match RelayRouter.RELAY_HOSTS in the app. */
export const ALLOWED_HOSTS: ReadonlySet<string> = new Set([
  'api.openai.com',
  'api.anthropic.com',
  'generativelanguage.googleapis.com',
  'api.groq.com',
  'api.cerebras.ai',
  'api.mistral.ai',
  'api.deepseek.com',
  'router.huggingface.co',
  'api.kilo.ai',
  'api.llm7.io',
  'oai.endpoints.kepler.ai.cloud.ovh.net',
  'github.com',
]);

const GIT_PATH = /^\/[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+\.git\/(info\/refs|git-upload-pack|git-receive-pack)$/;

/** Request headers passed through. Everything else (Cookie, Origin, Referer, cf-*, x-forwarded-*) is dropped. */
const FORWARD_REQUEST_HEADERS = [
  'accept', 'accept-encoding', 'authorization', 'content-type', 'content-encoding', 'user-agent',
  'x-api-key', 'x-goog-api-key', 'anthropic-version', 'anthropic-beta', 'git-protocol',
];

const DEFAULT_MAX_BODY = 8 * 1024 * 1024;

export type Fetcher = (input: Request) => Promise<Response>;

// Fallback limiter: per isolate, so approximate. Use the RATE_LIMITER binding in production.
const windows = new Map<string, { start: number; count: number }>();
export function resetFallbackLimiter(): void { windows.clear(); }

async function allowed(env: Env, ip: string, now: number): Promise<boolean> {
  if (env.RATE_LIMITER) return (await env.RATE_LIMITER.limit({ key: ip })).success;
  const max = Number(env.RATE_LIMIT_PER_MINUTE ?? '60');
  const w = windows.get(ip);
  if (!w || now - w.start >= 60_000) { windows.set(ip, { start: now, count: 1 }); return true; }
  w.count += 1;
  return w.count <= max;
}

function origins(env: Env): Set<string> {
  return new Set((env.ALLOWED_ORIGINS ?? '').split(',').map(s => s.trim()).filter(Boolean));
}

function cors(origin: string, h: Headers = new Headers()): Headers {
  h.set('access-control-allow-origin', origin);
  h.set('vary', 'Origin');
  h.set('access-control-expose-headers', 'content-type, x-request-id, retry-after');
  return h;
}

function reply(status: number, message: string, origin?: string): Response {
  const h = origin ? cors(origin) : new Headers();
  h.set('content-type', 'text/plain; charset=utf-8');
  return new Response(message, { status, headers: h });
}

/** Reads at most [cap] bytes; null when the body is larger. */
async function readCapped(req: Request, cap: number): Promise<ArrayBuffer | null> {
  const declared = req.headers.get('content-length');
  if (declared !== null && Number(declared) > cap) return null;
  if (!req.body) return new ArrayBuffer(0);
  const reader = req.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > cap) { await reader.cancel(); return null; }
    chunks.push(value);
  }
  const out = new Uint8Array(total);
  let at = 0;
  for (const c of chunks) { out.set(c, at); at += c.byteLength; }
  return out.buffer;
}

/** Parses /<host>/<rest>; null when the target is not allowed. */
export function target(url: URL): URL | null {
  const m = url.pathname.match(/^\/([^/]+)(\/.*)?$/);
  if (!m) return null;
  const host = m[1].toLowerCase();
  const path = m[2] ?? '/';
  if (!ALLOWED_HOSTS.has(host)) return null;
  if (path.includes('..') || path.includes('//')) return null;
  if (host === 'github.com') {
    if (!GIT_PATH.test(path)) return null;
    if (path.endsWith('/info/refs')) {
      const service = url.searchParams.get('service');
      if (service !== 'git-upload-pack' && service !== 'git-receive-pack') return null;
    }
  }
  return new URL(`https://${host}${path}${url.search}`);
}

export async function handle(req: Request, env: Env, upstream: Fetcher = r => fetch(r), now: number = Date.now()): Promise<Response> {
  const url = new URL(req.url);
  const origin = req.headers.get('origin') ?? '';
  if (!origin || !origins(env).has(origin)) return reply(403, 'Origin not allowed');

  const dest = target(url);
  if (!dest) return reply(403, 'Destination not allowed', origin);

  if (req.method === 'OPTIONS') {
    const h = cors(origin);
    h.set('access-control-allow-methods', 'GET, POST, OPTIONS');
    h.set('access-control-allow-headers', req.headers.get('access-control-request-headers') ?? 'content-type, authorization');
    h.set('access-control-max-age', '600');
    return new Response(null, { status: 204, headers: h });
  }
  if (req.method !== 'GET' && req.method !== 'POST') return reply(405, 'Method not allowed', origin);

  const ip = req.headers.get('cf-connecting-ip') ?? 'unknown';
  if (!(await allowed(env, ip, now))) {
    const r = reply(429, 'Rate limited', origin);
    r.headers.set('retry-after', '60');
    return r;
  }

  let body: ArrayBuffer | undefined;
  if (req.method === 'POST') {
    const cap = Number(env.MAX_BODY_BYTES ?? DEFAULT_MAX_BODY);
    const read = await readCapped(req, cap);
    if (read === null) return reply(413, `Body larger than ${cap} bytes`, origin);
    body = read;
  }

  const headers = new Headers();
  for (const name of FORWARD_REQUEST_HEADERS) {
    const v = req.headers.get(name);
    if (v !== null) headers.set(name, v);
  }

  let res: Response;
  try {
    res = await upstream(new Request(dest.toString(), { method: req.method, headers, body, redirect: 'manual' }));
  } catch {
    return reply(502, `Upstream ${dest.host} unreachable`, origin);
  }

  // Host and path only: query strings can carry keys (Gemini's ?key=).
  console.log(JSON.stringify({ method: req.method, host: dest.host, path: dest.pathname, status: res.status }));

  const out = new Headers(res.headers);
  out.delete('set-cookie');
  out.delete('set-cookie2');
  // A redirect could point anywhere; the browser would follow it without us.
  if (res.status >= 300 && res.status < 400) out.delete('location');
  for (const h of [...out.keys()]) if (h.startsWith('access-control-')) out.delete(h);
  cors(origin, out);
  return new Response(res.body, { status: res.status, statusText: res.statusText, headers: out });
}

export default {
  fetch(req: Request, env: Env): Promise<Response> {
    return handle(req, env);
  },
};
