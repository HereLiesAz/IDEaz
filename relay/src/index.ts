/**
 * IDEaz relay: a Cloudflare Worker that forwards browser requests the IDEaz PWA
 * cannot make directly because the destination does not answer CORS.
 *
 *   https://<relay>/<host>/<path>?<query>  ->  https://<host>/<path>?<query>
 *
 * It is deliberately not a general proxy:
 *  - only hosts in RELAY_HOSTS (src/hosts.ts), and on github.com only git smart-HTTP paths;
 *  - when RELAY_TOKEN is set, only requests carrying it in X-IDEaz-Relay;
 *  - only requests whose Origin is in ALLOWED_ORIGINS (a browser CSRF guard, not
 *    authentication: non-browser clients can send any Origin);
 *  - cookies are stripped both ways and redirects are never followed;
 *  - request bodies are capped, and each client IP has a request limit and a
 *    byte budget;
 *  - target URLs with a `key=` query parameter are refused, so API keys never
 *    reach a URL that Workers Logs could record;
 *  - nothing logs a request body, a query string or an Authorization header.
 */
import { RELAY_HOSTS } from './hosts';

export interface RateLimiter {
  limit(options: { key: string }): Promise<{ success: boolean }>;
}

export interface Env {
  /** Comma-separated exact origins, e.g. "https://ideaz.example,http://localhost:8080". Required. */
  ALLOWED_ORIGINS?: string;
  /** Shared access token (`wrangler secret put RELAY_TOKEN`). When set, requests without it are refused. */
  RELAY_TOKEN?: string;
  /** Request body cap in bytes. Default 8 MiB. */
  MAX_BODY_BYTES?: string;
  /** Workers Rate Limiting binding ([[ratelimits]] in wrangler.toml). Falls back to a per-isolate counter. */
  RATE_LIMITER?: RateLimiter;
  /** Requests per minute per IP for the fallback limiter. Default 60. */
  RATE_LIMIT_PER_MINUTE?: string;
  /** Request + response bytes per IP per minute (per isolate). Default 32 MiB. */
  BYTES_PER_MINUTE?: string;
}

export const ALLOWED_HOSTS: ReadonlySet<string> = new Set(RELAY_HOSTS);
export const TOKEN_HEADER = 'x-ideaz-relay';

const GIT_PATH = /^\/[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+\.git\/(info\/refs|git-upload-pack|git-receive-pack)$/;

/** Request headers passed through. Everything else (Cookie, Origin, Referer, cf-*, x-forwarded-*, the relay token) is dropped. */
const FORWARD_REQUEST_HEADERS = [
  'accept', 'accept-encoding', 'authorization', 'content-type', 'content-encoding', 'user-agent',
  'x-api-key', 'x-goog-api-key', 'anthropic-version', 'anthropic-beta', 'git-protocol',
];

const DEFAULT_MAX_BODY = 8 * 1024 * 1024;
const DEFAULT_BYTES_PER_MINUTE = 32 * 1024 * 1024;
const WINDOW_MS = 60_000;
/** Bound on tracked IPs per isolate; expired windows are pruned first, then the oldest. */
const MAX_TRACKED = 10_000;

export type Fetcher = (input: Request) => Promise<Response>;

/** Per-isolate fixed-window counters keyed by client IP. */
class Windows {
  private map = new Map<string, { start: number; value: number }>();
  /** Adds [amount] and returns the window total. */
  add(key: string, amount: number, now: number): number {
    let w = this.map.get(key);
    if (!w || now - w.start >= WINDOW_MS) {
      if (w) this.map.delete(key);
      if (this.map.size >= MAX_TRACKED) this.prune(now);
      w = { start: now, value: 0 };
      this.map.set(key, w);
    }
    w.value += amount;
    return w.value;
  }
  get(key: string, now: number): number {
    const w = this.map.get(key);
    return w && now - w.start < WINDOW_MS ? w.value : 0;
  }
  private prune(now: number): void {
    for (const [k, w] of this.map) if (now - w.start >= WINDOW_MS) this.map.delete(k);
    // Still full: drop the oldest entries (Map iterates in insertion order).
    for (const k of this.map.keys()) {
      if (this.map.size < MAX_TRACKED) break;
      this.map.delete(k);
    }
  }
  get size(): number { return this.map.size; }
  clear(): void { this.map.clear(); }
}

const requestWindows = new Windows();
const byteWindows = new Windows();
export function resetFallbackLimiter(): void { requestWindows.clear(); byteWindows.clear(); }
export function trackedIps(): number { return requestWindows.size; }

async function requestAllowed(env: Env, ip: string, now: number): Promise<boolean> {
  if (env.RATE_LIMITER) return (await env.RATE_LIMITER.limit({ key: ip })).success;
  return requestWindows.add(ip, 1, now) <= Number(env.RATE_LIMIT_PER_MINUTE ?? '60');
}

function byteBudget(env: Env): number { return Number(env.BYTES_PER_MINUTE ?? DEFAULT_BYTES_PER_MINUTE); }

function origins(env: Env): Set<string> {
  return new Set((env.ALLOWED_ORIGINS ?? '').split(',').map(s => s.trim()).filter(Boolean));
}

/** Constant-time string comparison (length is not secret). */
export function safeEqual(a: string, b: string): boolean {
  const x = new TextEncoder().encode(a);
  const y = new TextEncoder().encode(b);
  let diff = x.length ^ y.length;
  const n = Math.max(x.length, y.length);
  for (let i = 0; i < n; i++) diff |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return diff === 0;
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

/**
 * Counts response bytes against the client's budget as they stream, and cuts the stream off
 * (erroring it, which also cancels the upstream body) once the budget is spent. Checking only
 * before the next request let one large or long-lived response run past the allowance.
 */
function metered(body: ReadableStream<Uint8Array> | null, ip: string, now: number, budget: number): ReadableStream<Uint8Array> | null {
  if (!body) return null;
  return body.pipeThrough(new TransformStream<Uint8Array, Uint8Array>({
    transform(chunk, ctl) {
      if (byteWindows.add(ip, chunk.byteLength, now) > budget) {
        ctl.error(new Error('Byte budget exhausted'));
        return;
      }
      ctl.enqueue(chunk);
    },
  }));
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

  if (env.RELAY_TOKEN && !safeEqual(req.headers.get(TOKEN_HEADER) ?? '', env.RELAY_TOKEN)) {
    return reply(401, 'Missing or wrong X-IDEaz-Relay token', origin);
  }

  // A key in the query string would land in Workers Logs' URL field.
  if ([...dest.searchParams.keys()].some(k => k.toLowerCase() === 'key')) {
    return reply(400, 'Refusing a key= query parameter: send the API key in the x-goog-api-key header instead', origin);
  }

  // Cloudflare always sets this at the edge. Without it there is no per-client
  // key, and pooling such requests under one bucket would let anyone exhaust it.
  const ip = req.headers.get('cf-connecting-ip');
  if (!ip) return reply(400, 'No client IP', origin);

  if (!(await requestAllowed(env, ip, now))) {
    const r = reply(429, 'Rate limited', origin);
    r.headers.set('retry-after', '60');
    return r;
  }
  if (byteWindows.get(ip, now) >= byteBudget(env)) {
    const r = reply(429, 'Byte budget exhausted', origin);
    r.headers.set('retry-after', '60');
    return r;
  }

  let body: ArrayBuffer | undefined;
  if (req.method === 'POST') {
    const cap = Number(env.MAX_BODY_BYTES ?? DEFAULT_MAX_BODY);
    const read = await readCapped(req, cap);
    if (read === null) return reply(413, `Body larger than ${cap} bytes`, origin);
    if (byteWindows.add(ip, read.byteLength, now) > byteBudget(env)) {
      const r = reply(429, 'Byte budget exhausted', origin);
      r.headers.set('retry-after', '60');
      return r;
    }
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

  // Host and path only.
  console.log(JSON.stringify({ method: req.method, host: dest.host, path: dest.pathname, status: res.status }));

  const out = new Headers(res.headers);
  out.delete('set-cookie');
  out.delete('set-cookie2');
  // A redirect could point anywhere; the browser would follow it without us.
  if (res.status >= 300 && res.status < 400) out.delete('location');
  for (const h of [...out.keys()]) if (h.startsWith('access-control-')) out.delete(h);
  cors(origin, out);
  return new Response(metered(res.body, ip, now, byteBudget(env)), { status: res.status, statusText: res.statusText, headers: out });
}

export default {
  fetch(req: Request, env: Env): Promise<Response> {
    return handle(req, env);
  },
};
