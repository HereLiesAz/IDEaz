# Azphalt store: D, C, A, B (plan)

Baseline: `kind: llm`, tier `endpoint`, `openai-chat` installs work (`azphalt/*`, `AzphaltStoreScreen`).
Findings: IDEaz has **no on-device model feature** (docs mention one that does not exist). No A2A client.
No `workflow_dispatch` call in `GithubApiClient`. `@azphalt/llm-host` (TS) is the reference for A.

## Order: D, C, A, B (cheapest and most certain first)

### D. Store as a destination
- [ ] `OrbAction.PlaceStore` ("Store"); add to both destination lists in `orbActions()` and the `Places` doc
- [ ] `MainScreen` handler -> `goToPlace("azphalt_store")`
- [ ] Store screen: tabs LLMs / Models (Models empty until B); keep Settings link
- [ ] Update `OrbActionsTest`, docs (`UI_UX.md`, `screens.md`, `file_descriptions.md`)

### C. A2A agents (`a2a-jsonrpc`)
- [ ] Models: parse `endpoint.protocols`, `baseUrl`, `agentCardUrl`; same-origin, https, no creds/port/query
- [ ] Search: stop filtering A2A packages out; `directUseProblem` split by protocol
- [ ] Verify + consent (remote origin, dataHandling "unknown"); fetch live Agent Card; re-check origin before every send
- [ ] JSON-RPC client; `ConversationalAiClient` adapter; register in `AiAdapterFactory`
- [ ] Tests: origin rules, stale card, revoked key refusal

### A. Sandbox-weights LLMs (`github-actions-runner`)
- [ ] `GithubApiClient`: `workflow_dispatch`, git data API (blob/tree/commit/ref), check-runs, artifact zip
- [ ] Port from `@azphalt/llm-host`: `llmConsent`, `auditWorkflow`, rolling delimiters (HMAC-SHA256 tag), install, run, resume by correlation id
- [ ] Untrusted result handling (4 MB zip / 2 MB json, reject session tags)
- [ ] Consent UI: model licence, weights size, setup token permissions, runner requirements
- [ ] Never run `setup.script` on device; private repo only
- [ ] Tests: workflow audit, delimiter parity vectors, result bounds

### B. On-device models (needs a decision first)
- [ ] Decide runner: only package roles IDEaz can use (speech-to-text? chat?) — IDEaz needs chat, store ships onnx/tflite/litert/sherpa for image/audio roles
- [ ] Repository client: `kind=asset&types=...&mediaDomains=model`
- [ ] Resumable range download, sha256 verify before use, zip-slip guard
- [ ] Local store + selection; runner behind `ConversationalAiClient`

## Review
(filled in as each part lands)
