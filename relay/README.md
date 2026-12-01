# IDEaz relay

A Cloudflare Worker you run yourself, so the IDEaz PWA (the `wasmJs` build, see
[`docs/web.md`](../docs/web.md)) can reach hosts that refuse browser requests:

* AI APIs that answer no CORS (Kilo Gateway, Anthropic, Mistral, Cerebras, …);
* GitHub git smart-HTTP (`info/refs`, `git-upload-pack`, `git-receive-pack`), which
  never answers CORS.

The app calls `https://<relay>/<host>/<path>`; the Worker forwards it to
`https://<host>/<path>`. The relay URL is a setting in the app and is empty by
default. With it empty, the app uses only hosts that allow browser requests.

## What it refuses

It is not an open proxy.

| Rule | Where |
|---|---|
| Destination host must be in `src/hosts.ts`: `api.openai.com`, `api.anthropic.com`, `generativelanguage.googleapis.com`, `api.groq.com`, `api.cerebras.ai`, `api.mistral.ai`, `api.deepseek.com`, `router.huggingface.co`, `api.kilo.ai`, `api.llm7.io`, `oai.endpoints.kepler.ai.cloud.ovh.net`, `github.com` | `src/index.ts` |
| On `github.com`, only `/<owner>/<repo>.git/info/refs?service=git-upload-pack\|git-receive-pack`, `/git-upload-pack`, `/git-receive-pack` | `GIT_PATH` |
| When the `RELAY_TOKEN` Worker secret is set, the `X-IDEaz-Relay` header must equal it (constant-time compare). The PWA stores the token encrypted (**Settings → Relay access token**) and sends it only to the relay | `handle()` |
| `Origin` must exactly match one entry of `ALLOWED_ORIGINS`. A missing Origin, or an empty list, refuses everything | `handle()` |
| A target URL with a `key=` query parameter is refused (400): send Gemini keys in `x-goog-api-key` | `handle()` |
| Requests without `cf-connecting-ip` are refused rather than pooled under one shared bucket | `handle()` |
| `GET`, `POST`, `OPTIONS` only. Preflight is answered by the Worker, never forwarded | `handle()` |
| Request headers are an allow-list (`authorization`, `content-type`, `x-api-key`, `x-goog-api-key`, `anthropic-*`, `git-protocol`, …). `Cookie`, `Origin`, `Referer`, `cf-*`, `x-forwarded-*` are not forwarded | `FORWARD_REQUEST_HEADERS` |
| `Set-Cookie` is removed from responses; redirects are not followed and their `Location` is removed | `handle()` |
| Request body cap, `MAX_BODY_BYTES` (8 MiB default), checked against `Content-Length` and while streaming | `readCapped()` |
| Per-IP rate limit through the Workers Rate Limiting binding (`RATE_LIMITER`, 60/min); a per-isolate counter if the binding is removed | `requestAllowed()` |
| Per-IP byte budget, request plus streamed response bytes, `BYTES_PER_MINUTE` (32 MiB). Per isolate, so approximate; the counter map is bounded and pruned | `Windows` |
| Logs hold method, host, path and status only: never bodies, query strings (Gemini puts keys there) or `Authorization` | `handle()` |

### What the Origin check does and does not do

It stops *other web pages* from using your relay through a visitor's browser:
browsers set `Origin` themselves and scripts cannot change it. It does **not**
stop anyone outside a browser. `curl -H 'Origin: https://you.github.io'` passes
it. Without `RELAY_TOKEN`, a relay whose URL leaks is usable by anyone, limited
only by the host allow-list and the per-IP limits. Set the token.

The token is stored in the PWA, so anyone who can run script on the PWA's origin
(or read that browser profile) can recover it. It keeps strangers out; it does
not separate users of the same install.

### Logs

`console.log` lines hold method, host, path and status only. Workers Logs
*invocation* logs would add each request's full URL; `wrangler.toml` turns them
off (`[observability.logs] invocation_logs = false`). Leave them off, or set
`enabled = false` to drop Workers Logs entirely. Refusing `key=` query
parameters means a key cannot reach a logged URL even if they are turned back on.

The relay sees your API keys and prompts in transit, as any proxy must. Run it on
your own Cloudflare account.

## Deploy

```sh
cd relay
npm install
npx wrangler login
# Set your PWA's origin(s). Exact match, comma-separated, no trailing slash.
#   e.g. ALLOWED_ORIGINS = "https://you.github.io"
$EDITOR wrangler.toml
# Access token: any long random string. Enter the same value in IDEaz.
openssl rand -hex 32
npx wrangler secret put RELAY_TOKEN
npx wrangler deploy
```

Then in IDEaz: **Settings → Relay**, enter `https://ideaz-relay.<your-subdomain>.workers.dev`
and the access token.

`namespace_id` in `[[ratelimits]]` is any integer unique within your account.

## Test

```sh
npm test          # vitest: allow-list, token, origin check, headers, logging, key= refusal, body cap, budgets, host-list sync
npm run typecheck
npx wrangler dev --var ALLOWED_ORIGINS:http://localhost:8080   # local relay on :8787
```

When adding a host, add it to `src/hosts.ts` **and** to `RelayRouter.RELAY_HOSTS`
in `app/src/commonMain/.../web/RelayRouter.kt`; `test/hosts-sync.test.ts` fails
until both match.
