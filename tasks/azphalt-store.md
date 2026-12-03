# Azphalt store: D, C, A, B (plan)

Baseline: `kind: llm`, tier `endpoint`, `openai-chat` installs work (`azphalt/*`, `AzphaltStoreScreen`).
Findings: IDEaz has **no on-device model feature** (docs mention one that does not exist). No A2A client.
No `workflow_dispatch` call in `GithubApiClient`. `@azphalt/llm-host` (TS) is the reference for A.

## Order: D, C, A, B (cheapest and most certain first)

### D. Store as a destination
- [x] `OrbAction.PlaceStore` ("Store"); add to both destination lists in `orbActions()` and the `Places` doc
- [x] `MainScreen` handler -> `goToPlace("azphalt_store")`
- [x] Store screen tabs: Language models / Models (B)
- [x] Update `OrbActionsTest`, docs (`UI_UX.md`, `screens.md`, `file_descriptions.md`)

### C. A2A agents (`a2a-jsonrpc`)
- [x] Models: parse `endpoint.protocols`, `baseUrl`, `agentCardUrl`; same-origin, https, no creds/port/query
- [x] Search: stop filtering A2A packages out; `directUseProblem` split by protocol
- [x] Verify + consent (remote origin, dataHandling "unknown"); fetch live Agent Card; re-check origin before every send
- [x] JSON-RPC client; `ConversationalAiClient` adapter; register in `AiAdapterFactory`
- [x] Tests: origin rules, stale card, revoked key refusal

### A. Sandbox-weights LLMs (`github-actions-runner`)
- [x] `SandboxGitHub` / `OkHttpSandboxGitHub`: `workflow_dispatch`, git data API (blob/tree/commit/ref), check-runs, artifact zip (the Retrofit `GitHubApi` is untouched)
- [x] Port from `@azphalt/llm-host`: `llmConsent`, `auditWorkflow`, rolling delimiters (HMAC-SHA256 tag), install, run, resume by correlation id
- [x] Untrusted result handling (4 MB zip / 2 MB json, reject session tags)
- [x] Consent UI: model licence, weights size, setup token permissions, runner requirements
- [x] Never run `setup.script` on device; private repo only
- [x] Tests: workflow audit, delimiter parity vectors, result bounds
- [ ] Not yet verified: nothing here was compiled or run (no Android SDK in the authoring sandbox); run `:app:testDebugUnitTest` and a real install against a live sandbox before relying on it
- [-] Not used by IDEaz: rolling delimiters are ported and tested, but the adapter marks no material as untrusted, so it sends no session key

### B. On-device models (scoped to install and store only)
- [-] Runner / selection / `ConversationalAiClient` adapter: out of scope. IDEaz stores the files and never runs them
- [x] Repository client: `searchModels` (`kind=asset&types=onnx,tflite,litert,sherpa-bundle&mediaDomains=model`)
- [x] Resumable range download (`ModelDownloader`), sha256 checked before the file is kept, https at every redirect, member-name zip-slip guard
- [x] License-first disclosure (`modelLicense`), acceptance required before install
- [x] Local store (`InstalledModelStore`, files under `.azphalt-models`), Models tab list and remove, revocation recheck
- [x] Tests: `AzphaltModelAssetsTest`, `ModelDownloaderTest`, `AzphaltModelStoreServiceTest`
- [ ] Not yet verified: nothing here was compiled or run (CI is the only compiler); no on-device download or large-file check has been done

## Review
(filled in as each part lands)
