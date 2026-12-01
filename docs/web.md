# IDEaz in the browser (wasmJs PWA)

The `wasmJs` target builds IDEaz as an installable Progressive Web App: Compose
Multiplatform rendered to a canvas by Kotlin/Wasm, with a small browser platform
layer underneath. It is a minimal IDE for no-build web projects, not yet the
Android app: the shared screens still live in `androidMain`/`jvmSharedMain`, and
until they move to `commonMain` the browser renders its own screens
(`webMain/.../web/WebApp.kt`).

## Build and run

```sh
./gradlew :app:wasmJsBrowserDistribution
python3 -m http.server 8080 --directory app/build/dist/wasmJs/productionExecutable
# open http://localhost:8080
```

Service workers and OPFS need a secure context: `localhost` or HTTPS.

`wasmJsBrowserDistribution` bundles with webpack through the Kotlin Gradle
plugin's Node tooling. That tooling's install pulls a Karma fork from
`codeload.github.com`; a network that blocks that host fails the task at
`:kotlinWasmToolingSetup`. The Node, Yarn and Binaryen downloads are declared as
repositories in `settings.gradle.kts` (the build uses `FAIL_ON_PROJECT_REPOS`, so
the plugin may not add its own; `build.gradle.kts` turns that off).

## What is in it

| Piece | Where | Notes |
|---|---|---|
| Entry point | `webMain/.../web/Main.kt` | `ComposeViewport` |
| UI | `webMain/.../web/WebApp.kt`, `WebIdeState.kt` | AzNavRail rail: Project, Chat, Files, Settings. Monochrome per `UI_UX.md` |
| Project files | `ProjectFileSystem` (commonMain) → `BrowserProjectFileSystem` → `resources/ideaz-fs.js` | OPFS (`navigator.storage.getDirectory()`, under `ideaz-projects/`); IndexedDB (`ideaz-files`) when OPFS or `createWritable()` is missing |
| Settings | `KeyValueStore` → `LocalStorageKeyValueStore` | `localStorage`, keys prefixed `ideaz.`; never secrets |
| API keys | `CredentialStore` → `WebCryptoCredentialStore` → `resources/ideaz-platform.js` | see below |
| HTTP / AI | `WebChatClient` (Ktor, `Js` fetch engine) + `WebChatProtocol` (commonMain) | OpenAI-compatible `/chat/completions`, non-streaming |
| Routing | `RelayRouter` (commonMain) | direct for CORS-capable hosts, relay for the rest, refused otherwise |
| Starter | `WebStarterTemplate` (commonMain) | `index.html`, `style.css`, `main.js`, `README.md` (same shape as `HereLiesAz/ideaz-web`) |
| PWA shell | `resources/index.html`, `manifest.webmanifest`, `sw.js`, `icons/` | icons come from the Android adaptive launcher icon |

### Preview

Compose draws to a canvas, so the preview is a real `<iframe>` positioned over
the rectangle the Files screen reserves. The service worker serves
`/preview/<project>/<path>` from the same OPFS/IndexedDB store.

Project code is untrusted and must not run in IDEaz's origin, where it could
read the credential store. The worker sends preview HTML with
`Content-Security-Policy: sandbox allow-scripts allow-forms allow-modals`, which
gives the document an opaque origin. Chromium does not route an opaque-origin
document's subresource requests through the service worker, so the worker
inlines local `<link rel="stylesheet">` and `<script src>` before serving
(`IdeazFs.inlineHtml`). Absolute URLs load from the network as usual. Local
images, fonts and ES-module `import`s of local files do **not** load in the
preview yet. Before a service worker controls the page (the very first visit),
the same inlined HTML is shown through `srcdoc` in a sandboxed iframe.

### Credential store: what it is and is not

API keys are encrypted with AES-GCM (256-bit, fresh 96-bit IV per write) under
a WebCrypto key generated with `extractable: false` and stored as a `CryptoKey`
in IndexedDB (`ideaz-secure`). The ciphertext and the key sit side by side.

This is **not** a hardware-backed or OS-protected secure store. Any script that
runs on the IDEaz origin can call `crypto.subtle.decrypt` with that key, so it
does not protect against XSS or a malicious extension. What it buys: the raw
key cannot be exported (`exportKey` throws `InvalidAccessError`), and the secret
is not in `localStorage` or readable from a copy of the IndexedDB files without
the browser's key handling. Clearing site data deletes both.

## Network: direct vs relay

A browser can call only hosts that answer CORS. Measured with a preflight for
`POST` + `Authorization` from an arbitrary origin (December 2026):

| Host | CORS | In the app |
|---|---|---|
| `api.openai.com`, `api.groq.com`, `api.llm7.io`, `oai.endpoints.kepler.ai.cloud.ovh.net` | yes | direct |
| `api.kilo.ai` (Kilo Gateway, `kilo-auto/free`) | **no**: preflight returns 204 without `Access-Control-Allow-Origin`; Chromium blocks the request | relay only |
| Anthropic, Gemini, Cerebras, Mistral, DeepSeek, Hugging Face router | not relied on | relay only |
| `github.com` git smart-HTTP | never | relay only |

The relay is a Cloudflare Worker the user deploys from [`relay/`](../relay/README.md).
Its URL is **Settings → Relay**, empty by default; with it empty only the direct
hosts are used and the rest show "needs relay". If you add a host to the
relay, add it to `RelayRouter.RELAY_HOSTS` too.

## Limits

* No git yet. JGit is JVM-only; the relay already forwards git smart-HTTP, but
  the browser build has no git client (an isomorphic-git binding is the obvious
  next step).
* No build step. Only no-build projects preview; the React template needs the
  Android in-app transpiling runtime and is not offered.
* No streaming, no tool calls: chat replies are plain text. The model is asked
  to answer with whole files in fenced blocks; applying them is manual.
* Storage is per-origin and per-browser-profile, and the browser may evict it
  under storage pressure unless `navigator.storage.persist()` is granted (not
  requested yet).
* Keyless models are anonymous and rate-limited (LLM7 returned 429 during
  testing; OVHcloud allows 2 requests/minute/IP).
