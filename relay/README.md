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
| Destination host must be in `ALLOWED_HOSTS`: `api.openai.com`, `api.anthropic.com`, `generativelanguage.googleapis.com`, `api.groq.com`, `api.cerebras.ai`, `api.mistral.ai`, `api.deepseek.com`, `router.huggingface.co`, `api.kilo.ai`, `api.llm7.io`, `oai.endpoints.kepler.ai.cloud.ovh.net`, `github.com` | `src/index.ts` |
| On `github.com`, only `/<owner>/<repo>.git/info/refs?service=git-upload-pack\|git-receive-pack`, `/git-upload-pack`, `/git-receive-pack` | `GIT_PATH` |
| `Origin` must exactly match one entry of `ALLOWED_ORIGINS`. A missing Origin, or an empty list, refuses everything | `handle()` |
| `GET`, `POST`, `OPTIONS` only. Preflight is answered by the Worker, never forwarded | `handle()` |
| Request headers are an allow-list (`authorization`, `content-type`, `x-api-key`, `x-goog-api-key`, `anthropic-*`, `git-protocol`, …). `Cookie`, `Origin`, `Referer`, `cf-*`, `x-forwarded-*` are not forwarded | `FORWARD_REQUEST_HEADERS` |
| `Set-Cookie` is removed from responses; redirects are not followed and their `Location` is removed | `handle()` |
| Request body cap, `MAX_BODY_BYTES` (8 MiB default), checked against `Content-Length` and while streaming | `readCapped()` |
| Per-IP rate limit through the Workers Rate Limiting binding (`RATE_LIMITER`, 60/min); a per-isolate counter if the binding is removed | `allowed()` |
| Logs hold method, host, path and status only: never bodies, query strings (Gemini puts keys there) or `Authorization` | `handle()` |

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
npx wrangler deploy
```

Then in IDEaz: **Settings → Relay**, enter `https://ideaz-relay.<your-subdomain>.workers.dev`.

`namespace_id` in `[[ratelimits]]` is any integer unique within your account.

## Test

```sh
npm test          # vitest: allow-list, origin check, header stripping, logging, body cap, rate limit
npm run typecheck
npx wrangler dev --var ALLOWED_ORIGINS:http://localhost:8080   # local relay on :8787
```

When adding a host, add it to `ALLOWED_HOSTS` here **and** to
`RelayRouter.RELAY_HOSTS` in `app/src/commonMain/.../web/RelayRouter.kt`.
