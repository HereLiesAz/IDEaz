# File Descriptions

A map of what is actually here, regenerated against the tree rather than
maintained by hand. The previous version described files that no longer existed
and omitted live distribution-specific code. An agent orienting itself here
should be able to trust that a named file is part of the current tree.

For *why* the pieces fit together the way they do, read
[`architecture.md`](architecture.md). This file only says where things live.

## Root

*   `AGENTS.md` — instructions for AI agents working on IDEaz itself.
*   `README.md` — what the product is.
*   `build.gradle.kts`, `settings.gradle.kts` — Gradle build and repositories.
    The root build also defines the GitHub `debug`/`release` versus Google Play
    `play` distribution split and mirrors the `play` build type into `:webruntime`.
*   `version.properties` — four-component version source of truth. Feature-sized
    releases advance `minor`; small fixes advance `patch`.
*   `get_version.sh` — version string for CI workflows.
*   `.github/workflows/pr-check.yml` — the pre-merge gate: JavaScript bridge tests,
    GitHub APK compile, Play bundle compile, Android unit tests, desktop classes,
    and Android lint.
*   `.github/workflows/build-and-release.yml` — GitHub-release APK channel.
*   `.github/workflows/publish-play.yml` — dedicated `bundlePlay` AAB build and
    optional Play upload.
*   `.github/workflows/dependency-submission.yml` — submits the release-runtime
    dependency graph, deliberately excluding build-tool configurations.

## relay/

Cloudflare Worker the user deploys so the PWA can reach AI hosts without CORS
and GitHub git smart-HTTP. Allow-listed hosts, Origin check, cookie stripping,
body cap, per-IP rate limit, no body/auth logging. See `relay/README.md`.

*   `src/index.ts` — the Worker (access token, origin check, request and byte
    limits, `key=` refusal).
*   `src/hosts.ts` — forwarded hosts; must match `RelayRouter.RELAY_HOSTS`.
*   `test/index.test.ts` — vitest suite (`npm test`).
*   `test/hosts-sync.test.ts` — fails when `hosts.ts` and the app's list differ.
*   `wrangler.toml` — `ALLOWED_ORIGINS`, limits, rate-limit binding, invocation
    logs off. `RELAY_TOKEN` is a Worker secret.

## webruntime/

Assets-only dynamic feature module carrying the in-browser runtime. No Kotlin.

*   `src/main/assets/ideaz-runtime/ideaz-loader.js` — transpiles the project's
    JSX/TS on demand with Babel and rewrites relative imports to `blob:` URLs.
    Sets `development: true`, which is what stamps `__source` onto every element.
*   `src/main/assets/ideaz-runtime/jsx-runtime.js` — ESM shim serving both
    `react/jsx-runtime` and `react/jsx-dev-runtime` on top of `React.createElement`.
    Forwards `jsxDEV`'s `source` argument as `__source`; dropping it silently
    disabled tap-to-source for the entire product once already.
*   `src/main/assets/ideaz-runtime/*.js` — vendored React 18.3.1 (development
    build — `_debugSource` only exists there), React-DOM, Babel standalone, and
    the common ecosystem libraries the import map resolves.
*   `src/test/js/*.test.mjs` — runtime regression tests for JSX source metadata,
    import cycles, array children and bridge source priority.

## app/

*   `build.gradle.kts` — KMP module: `androidTarget()`, `jvm("desktop")` and
    `wasmJs` (browser PWA, `:app:wasmJsBrowserDistribution`).
*   `src/androidMain/AndroidManifest.xml` — policy-safe common manifest: base
    activity/services plus the FileProvider used for explicit external-app
    attachment sharing.
*   `src/debug/AndroidManifest.xml`, `src/release/AndroidManifest.xml` — GitHub
    distribution additions: installed-AI accessibility service, overlay service,
    package visibility, overlay and special-use foreground-service permissions.
*   `src/play/AndroidManifest.xml` — deliberately empty overlay: Play inherits only
    the common policy-safe manifest.
*   `src/{debug,release,play}/res/values/distribution.xml` — channel-specific
    resources matching the compile-time distribution flags.
*   `src/androidMain/assets/ideaz-bridge.js` — injected into the preview. Collects
    DOM context for a tapped element and walks the React fiber tree for
    `_debugSource`, falling back to a `data-ideaz-source` attribute, then a
    selector.
*   `src/androidMain/assets/templates/react/` — bundled React/Vite starter.

### commonMain — platform-agnostic

*   `platform/Platform.kt` — `expect object Platform`. Logging, Base64, and a
    debug-build flag: the only three things that pinned otherwise-portable code
    to Android.
*   `ui/delegates/SelectionDelegate.kt` — owns in-preview select mode and the tap
    gesture that starts the web edit loop.
*   `ui/Dependency.kt`, `ui/ProjectMetadata.kt` — small shared models.
*   `platform/storage/Storage.kt` — `ProjectFileSystem`, `KeyValueStore`,
    `CredentialStore` interfaces and `StoragePaths` (traversal check).
    Implemented by the browser target only.
*   `web/RelayRouter.kt` — direct (CORS-capable host) vs relay vs unreachable,
    for the browser build. Its host list mirrors `relay/src/index.ts`.
*   `web/WebChatProtocol.kt` — browser chat models (Kilo, LLM7, OVHcloud keyless;
    OpenAI, Groq keyed), OpenAI-compatible request/response JSON, project
    context prompt.
*   `web/WebStarterTemplate.kt` — the no-build starter the browser build writes.
*   `commonTest/.../web/WebCommonTest.kt` — tests for the above (run on the
    Android unit-test and desktop test tasks).

### jvmSharedMain — shared by both JVM targets

Where the bulk of the logic lives. `commonMain` cannot touch `java.*`, which
rules out JGit, OkHttp and Retrofit; this source set is the intermediate both
JVM targets depend on.

**AI**
*   `ai/IdeTools.kt` — AI tool surface plus immutable out-of-tree edit checkpoints,
    review fingerprints and guarded restore.
*   `ai/AiEditApproval.kt` — a pending validated edit awaiting an explicit user
    decision. Every provider shares this one contract.
*   `ai/ConversationalAiClient.kt` — provider-agnostic conversational interface.
*   `ai/AnthropicAdapter.kt`, `ai/OpenAiCompatibleAdapter.kt` — cloud adapters;
    the OpenAI-compatible one serves OpenAI, DeepSeek, Groq, Cerebras, Hugging
    Face and Mistral.
*   `ai/ProviderFailover.kt` — pure quota classification, per-provider cooldowns, next-provider
    selection, `RequestPacer` (pacing to published rate limits), hours/minutes formatting, and
    `FailoverClient` (automatic provider failover).
*   `ai/ToolSchema.kt` — provider-neutral tool specs (`read_file`, `write_file`, `list_files`,
    `apply_patch`, `generate_image`), the mutating-tool set, and the shared dispatch.
*   `ai/GoogleAiMode.kt` — Google AI Mode page parsing and `GoogleAiModeClient` (one plain
    question per turn, no tools). Android browser: `androidMain/.../ai/AndroidAiModeBrowser.kt`;
    human-check dialog: `ui/GoogleAiModeCheckDialog.kt`.
*   `ai/ImageGeneration.kt` — `ImageGenerator` and the keyless `AiHordeImageGenerator` behind
    `generate_image` (WebP, saved through `IdeTools.generateImage`).

**Azphalt store (`kind: llm` packages: openai-chat endpoints and A2A agents; ported from The Aive)**
*   `azphalt/AzphaltModels.kt` — repository/manifest/`llm` models, `directUseProblem`
    (endpoint tier + `openai-chat`), `a2aProblem` (endpoint tier, `a2a-jsonrpc` alone, agent URL and
    Agent Card on one plain https origin), `usableProblem` (picks by protocol), targetApps (`com.hereliesaz.ideaz` or
    `com.hereliesaz.aive`), compat grammar and downgrade ordering.
*   `azphalt/AzphaltRepositoryClient.kt` — OkHttp client for the index, `kind=llm`
    search, detail, size-capped download and revocations. HTTPS only.
*   `azphalt/AzphaltPackageVerifier.kt` — `java.util.zip` reader with size/entry
    limits and path safety; SHA-256 per listed file, LICENSE required, unlisted
    payload rejected; BouncyCastle Ed25519 signature over the raw manifest, trust
    via compiled-in keys per repository (`AZPHALT_PINNED_SIGNING_KEYS`, never the index's own
    `signingKeys`) and counter-signature chains; publisher pinning.
*   `ai/A2aAdapter.kt` — A2A agent client (`message/send`, `tasks/get` polling) and `A2aProtocol`, its
    pure wire half. Fetches the live Agent Card on every call; sends nothing unless the card's endpoint
    is still on the signed origin; no redirects; 2 MB reply cap; declared security needs a key. No IDEaz tools.
*   `azphalt/InstalledStoreLlms.kt` — `InstalledStoreLlm` (`protocol`, `agentCardUrl`, `sandbox`), the key-value interface,
    and the installed-LLM and publisher-pin stores.
*   `azphalt/AzphaltLlmStoreService.kt` — `prepareLlmInstall` (all policy checks; for a sandbox package
    also the setup script, the audited runner workflow and the runner requirements),
    `installLlm` (explicit untrusted/publisher-change approval, HTTPS endpoint
    without userinfo, `${input:ID}` resolution; refuses sandbox packages), `installSandboxLlm`
    (needs the consent confirmation; registers the model only after the setup smoke run finishes),
    and `recheckRevocations` (start-up and store open: switches revoked installed models off).
*   `azphalt/AzphaltModelAssets.kt` — on-device model packages (install and store only): `AzphaltModelAsset`/
    `AzphaltModelFile` parsed from `manifest.assets` (single-file assets normalised to one member), the member-name
    zip-slip guard `isSafeModelFileName`, `modelPackageProblem` (why a package cannot be installed) and the size caps.
*   `azphalt/ModelDownloader.kt` — resumable `Range` download of one remote model file: https at every redirect hop,
    `.part` file, sha256 verified before the atomic rename, size cap.
*   `azphalt/InstalledModels.kt` — `InstalledModel` records and `InstalledModelStore` (JSON list in the same key-value
    store as the LLMs; files under the models directory, deleted on remove).
*   `azphalt/AzphaltModelStoreService.kt` — `searchModels`, `prepareModelInstall` (same trust/revocation/publisher/compat/
    downgrade checks as the LLM service), `installModel` (license must be accepted, every file verified before
    anything is recorded), `removeModel`, `recheckRevocations`.
*   `azphalt/LlmConsent.kt` — `llmConsent` (the pre-install disclosure), `auditWorkflow` (refuses undeclared
    secrets, `pull_request_target`, write beyond contents/checks), `runnerProblem` against the standard runner.
*   `azphalt/LlmDelimiters.kt` — rolling per-turn delimiters (HMAC-SHA256 tags), scrub/wrap/translate; byte-exact
    with the reference host. `azphalt/SandboxProtocol.kt` — the `github-actions-runner` wire format: dispatch task,
    bounded `result.json` parsing (4 MB zip, 2 MB json), check-run progress lines.
*   `azphalt/SandboxGitHub.kt` — the GitHub REST calls a sandbox needs behind an interface, and the OkHttp
    implementation (no Authorization on the artifact redirect). `azphalt/SandboxLlmHost.kt` — install and run
    orchestration. `ai/SandboxLlmAdapter.kt` — the `ConversationalAiClient` over it (dispatch once, resume by correlation id).
*   `utils/RepoSnapshot.kt` — redacted, bounded snapshot for providers with no
    file tools. Rejects symlinks and canonical paths outside the project root.

**GitHub and git**
*   `api/GithubApiClient.kt`, `api/models.kt`, `api/AuthInterceptor.kt` — Retrofit
    client for the GitHub API.
*   `api/WebDeployClient.kt` — asks the central HereLiesAz/workflows Worker
    (`POST /web-deploy`) to build and publish a pushed commit.
*   `git/GitManager.kt` — JGit wrapper.
*   `utils/DeployIgnore.kt` — the `.gitignore` entries a project must never
    commit (secrets, `.ideaz/`, dependencies, build output) and the matcher
    Deploy uses to untrack them.
*   `utils/GithubSecretBox.kt` — libsodium-compatible sealed box over BouncyCastle.

**Project and state**
*   `utils/ProjectAnalyzer.kt` — `isPreviewable` and `findWebEntryPoint`.
*   `models/IdeazProjectConfig.kt` — `.ideaz/config.json`.
*   `models/ElementContext.kt` — DOM context captured on tap.
*   `models/OperationState.kt` — one lifecycle for long-running operations.
*   `ui/delegates/StateDelegate.kt` — UI state, including edit-review lifecycle.
*   `ui/web/WebProjectUrlUtils.kt` — asset-loader origin and root mount rules.
*   `utils/RepoMapper.kt`, `utils/SourceContextHelper.kt`, `utils/LogSanitizer.kt`,
    `utils/OperationController.kt`
    — supporting utilities.

**Platform seam**
*   `platform/PlatformServices.kt` — everything the shared code needs from the host,
    injected at start-up: `KeyValueStore` (+ `changes()` flow), `CredentialStore`,
    `AppDirs`, `Notifier` (replaces Toast), `UrlOpener`, `Clipboard`, `AssetSource`,
    `PlatformHooks` (system log, project watcher, inspect request, picked-folder import,
    document read/write, project backup) and `AiPlatform`; plus the `android.util.Log`-shaped `Log`.
*   `utils/CredentialStore.kt` — the secret-store interface both targets implement.
*   `ui/PlatformUi.kt` — UI `expect`s: `PreviewHost`, `CodeEditorView`, pickers,
    prompt attachments, dynamic colour, `PlatformPermissionSettings`,
    `GoogleAiModeCheckDialog`, and `LocalPlatform`.

**ViewModels and the IDE UI** (all plain Compose Multiplatform)
*   `ui/MainViewModel.kt` — preview, chat, checkpoints, git and projects. A
    `ViewModel` over `PlatformServices`.
*   `ui/SettingsViewModel.kt` — provider credentials, assignments, settings
    export/import. `AiModels.availableModels` includes installed Azphalt store models
    (never in `defaultRanking`, so never an automatic failover target).
*   `ai/AiAdapterFactory.kt` — model id → adapter. Builds the OkHttp adapters
    (OpenAI-compatible, Anthropic, keyless Kilo/LLM7/OVH, Azphalt store models,
    The Aive) and asks `AiPlatform` for the rest: Android adds google-genai Gemini,
    the installed-Gemini bridge, Binder Aive and Google AI Mode; desktop sends Gemini
    to Google's OpenAI-compatible endpoint and The Aive over the relay only.
*   `blood/` — `CommandBridge` (the command seam), `TermuxBridge` (runs commands through Termux `RUN_COMMAND`, streams both ways over a token-checked localhost socket, sends the project to `~/ideaz/<name>`, removing only files it sent before), `TermuxConsole`, `BloodCheck` (the AI's `blood_check`), `ReturnFolder` (brings `dist/` back through shared storage), `BloodToolchain` (install and `blood` verbs) and `BloodTemplate` (new-project files).
*   `ai/aive/` — `AiveTransport`, `AiveTransportSelector`, the relay client/codec,
    protocol and `AiveAdapter` (the Binder client stays in androidMain).
*   `azphalt/AzphaltStore.kt` — process-wide installed-LLM, installed-model (when given a models directory) and pin stores over the
    app `KeyValueStore`; initialised at start-up on both targets.
*   `ui/MainScreen.kt`, `ui/IdeNavHost.kt`, `ui/IdeSheet.kt`, `ui/IdeBottomSheet.kt`, `ui/IdeControls.kt`
    — shell, navigation, log ticker.
*   `ui/ContextualChatOverlay.kt`, `ui/SelectionOverlay.kt`, `ui/AiChatTab.kt`,
    `ui/PromptPopup.kt` — the prompt-with-files surface. `ui/WebElementSummary.kt` — the one-line log entry for a tapped element.
*   `ui/ProjectScreen.kt`, `ui/project/{Setup,Clone,Load}Tab.kt`,
    `ui/delegates/RepoDelegate.kt`, `ui/delegates/GitDelegate.kt`, `ui/GitScreen.kt`,
    `ui/FileExplorerScreen.kt`, `ui/FileContentScreen.kt` — projects, git, files.
*   `ui/SettingsScreen.kt` — settings; Android-only permission rows come from
    `PlatformPermissionSettings`.
*   `ui/AzphaltStoreScreen.kt` — Azphalt store (route `azphalt_store`).
*   `ui/theme/` — colours, type, `IDEazTheme`.
*   `ui/web/WebProjectContent.kt` — the preview's serving rules (origin-root mount,
    `/__ideaz__/` runtime, runtime injection, traversal refusal, CSP, cache headers),
    shared by the Android asset loader and the desktop loopback server.
*   `utils/ProjectConfigManager.kt`, `utils/TemplateManager.kt` (copies the React
    starter from `AssetSource`), `utils/SecurityUtils.kt` (settings-export crypto).

### androidMain — the phone IDE

*   `MainApplication.kt`, `MainActivity.kt` — build `androidPlatformServices`, the
    ViewModels, and `IDEazTheme { MainScreen }`.
*   `platform/AndroidPlatformServices.kt` — SharedPreferences, Keystore, `filesDir`,
    Toast, SAF folder import, logcat, `FileObserver`, and `AndroidAiPlatform`.
*   `ui/AndroidViewModels.kt` — `SettingsViewModel(application)` factory.
*   `ui/PlatformUi.android.kt`, `ui/PlatformPermissionSettings.android.kt` — Android
    actuals: WebView preview, Sora editor, ActivityResult pickers, SAF attachments,
    dynamic colour, the bridge/overlay/notification permission rows.

**Rendering**
*   `ui/web/WebProjectHost.kt` — WebView host with per-project storage isolation
    and origin-scoped JS interfaces.
*   `ui/web/WebProjectPathHandler.kt` — `WebViewAssetLoader` adapter over `WebProjectContent`.
*   `ui/web/WebViewBridge.kt` — receives DOM element context from JavaScript.

**Android-only AI**
*   `ai/GeminiAdapter.kt` — Gemini API adapter (google-genai).
*   `ai/AttachmentResolver.kt`, `ui/widget/PromptInputAttachmentRow.kt` — SAF prompt attachments.
*   `ai/aive/AiveRemoteClient.kt`, `ai/aive/AiveTransports.kt` — Binder route to an installed Aive.
*   `ai/AndroidAiModeBrowser.kt`, `ui/GoogleAiModeCheckDialog.kt` — Google AI Mode.
*   `ai/bridge/GeminiAppBridgeAdapter.kt` — serialized installed-Gemini handoff:
    redacted repo snapshot, full conversation, reference attachments, response
    capture, unified-diff extraction, and the normal edit-review gate.
*   `ai/bridge/GeminiAppBridge.kt`, `ai/bridge/BridgeHeuristics.kt`,
    `ai/bridge/ExternalAiWindowHost.kt` — bridge state, accessibility matching,
    presentation modes.
*   `services/IdeazAccessibilityService.kt` — GitHub-only driver restricted by
    manifest config to the supported Gemini packages and active only for an
    in-flight bridge request.
*   `services/ExternalAiOverlayService.kt` — non-touchable IDEaz frame around the
    live external app; registered only by GitHub build manifests.
*   `res/xml/external_ai_accessibility_config.xml` — package-scoped accessibility
    event configuration for the external Gemini bridge.

**Utilities**
*   `ui/editor/EditorSetup.kt` — Sora TextMate setup.
*   `utils/AndroidKeystoreCredentialStore.kt` — AES-GCM persistence behind a
    non-exportable Keystore key.
*   `utils/ProjectAssetImporter.kt` — copies a SAF-picked file into `assets/`.
*   `utils/ProjectFileObserver.kt` — watches the tree and triggers preview reloads.
*   `utils/BackupManager.kt`, `utils/LogcatReader.kt`, `utils/UriUtils.kt` — backup,
    on-device log capture. IDEaz has no error, crash or build-log reporting.

### webMain — the browser (wasmJs) target

See [`web.md`](web.md).

*   `platform/Platform.web.kt` — browser `actual`.
*   `web/Main.kt` — `ComposeViewport` entry point.
*   `web/WebApp.kt`, `web/WebIdeState.kt` — the minimal browser IDE: button-row
    (Project / Chat / Files / Settings), create-project form, file list,
    `BasicTextField` editor, preview pane, chat, relay and key settings.
*   `web/WebChatClient.kt` — Ktor (`Js` engine) OpenAI-compatible chat.
*   `web/BrowserPlatform.kt` — Kotlin facades over the JS glue: OPFS/IndexedDB
    files, `localStorage`, WebCrypto credential store, preview iframe.
*   `resources/ideaz-fs.js` — project storage (OPFS, IndexedDB fallback) and the
    preview's CSS/JS inliner; shared by page and service worker.
*   `resources/ideaz-platform.js` — credential store and preview iframe.
*   `resources/index.html`, `manifest.webmanifest`, `sw.js`, `icons/` — PWA shell.
    `stampPwaShell` (in `app/build.gradle.kts`) versions `sw.js` and writes
    `shell.json` after `wasmJsBrowserDistribution`.

### desktopMain

*   `Main.kt` — `./gradlew :app:run`: builds `desktopPlatformServices`, the
    ViewModels, and `IDEazTheme { MainScreen }` in a resizable phone-sized window.
*   `platform/Platform.desktop.kt` — desktop `actual`.
*   `platform/DesktopPlatformServices.kt` — `~/.ideaz/prefs.json`, an AES-GCM
    (BouncyCastle) secret file with a mode-600 per-install key, `~/.ideaz/projects`,
    classpath assets (`prepareDesktopAssets` copies the Android assets and the
    `:webruntime` runtime), `Desktop.browse`, a polling project watcher, and
    `DesktopAiPlatform`.
*   `ui/PlatformUi.desktop.kt` — `BasicTextField` editor, `JFileChooser` pickers, no
    attachments, no permission rows.
*   `ui/web/DesktopPreviewHost.kt`, `ui/web/DesktopPreviewServer.kt`,
    `ui/web/DesktopBrowser.kt` — the preview: embedded Chromium (JCEF) over a
    loopback server with a per-launch cookie, the same bridge JS for element
    selection, and a visible progress state while Chromium is fetched or started.
