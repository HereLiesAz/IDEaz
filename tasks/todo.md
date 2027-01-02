# Real IDEaz on desktop (JVM) and in the browser (wasmJs PWA)

## Phase 1: Desktop runs the real IDE
- [x] Platform seams (jvmSharedMain, android + desktop actuals): `KeyValueStore`, `CredentialStore` (interface to common), `AppDirs`, `Notifier`, `UrlOpener`, `FolderPicker`, `Log`.
- [x] `SettingsViewModel` / `MainViewModel` → `androidx.lifecycle.ViewModel` with an injected `PlatformServices`; Android-only paths (DocumentFile import, Binder Aive, broadcasts) behind the platform.
- [x] `AiAdapterFactory` split: jvmShared OkHttp adapters (OpenAI-compatible, Anthropic, Aive relay, Google AI Mode where a browser exists); Android extension adds google-genai Gemini + app bridge. Gemini on desktop via its OpenAI-compatible endpoint.
- [x] Move UI to jvmShared: MainScreen, IdeNavHost, IdeNavRail, IdeBottomSheet, AiChatTab, Project*, Settings, Git, FileExplorer, theme, delegates.
- [x] `expect` UI seams: `PreviewHost`, `CodeEditorView` (BasicTextField off-Android), dynamic colour.
- [x] Desktop `Main.kt` builds services → `IDEazTheme { MainScreen }`. Storage under `~/.ideaz`.
- [x] Verify: launch under Xvfb, screenshot, create a project, chat with a keyless model, write files, preview.
- [ ] Build the test PWA through the desktop app.

## Phase 2: wasmJs PWA
- [ ] `webMain` source set; Ktor (fetch) client; files in OPFS/IndexedDB; manifest + service worker.
- [ ] Browser limits: AI hosts without CORS and git smart-HTTP need a relay; no secure key store.

## Review


## Library upgrade and orb integration (2026-12-30)

- [x] Pin `convey` 0.10.1 and `conveyance-core` 0.7.0 in the version catalog.
- [x] Verify the exact pair against the upstream `convey` 0.10.1 source catalog, which itself pins `conveyance-core` 0.7.0.
- [x] Give the orb a Code identity at rest and contextual action icons that use the 0.10.1 liquid morph pipeline.
- [x] Register preview and Deploy-card backdrop icons; tune fill opacity independently of the rim.
- [x] Declare Deploy as a network-crossing `Act` and render it with `ConveyOffer(act = ...)` so core Gate semantics remain available.
- [x] Test contextual custom-icon selection and core Gate-to-Convey resolver identity/condition mapping.
- [ ] Complete CI build/unit tests and verify desktop, Android, and PWA targets; no local target build or device acceptance has been run in this session.


## Android API 37.2 metadata compatibility (2026-12-31)

- [x] Trace PR #1018's `checkDebugAarMetadata` failure: all 11 errors require compileSdk 37.1 or 37.2, with Convey 0.10.1 and Conveyance 0.7.0 requiring 37.2.
- [x] Update the app and dynamic-feature module to compile against API 37.2 without changing targetSdk or minSdk.
- [x] Fix the PR CI compile error: explicitly import Material3's `ExposedDropdownMenu` extension used by `IdeDropdown`.
- [x] Remove stale panel-origin assertions from `OrbActionsTest`: panel placement is now owned by Conveyance 0.7.0, so those tests called a removed app-level helper; retain the public `panelMaxHeight` contract test.
- [x] Trace 23 JGit-related unit-test failures to JGit 8.0.0 bytecode (class-file version 69 / Java 25) on the required JDK 21 runner; pin the latest Java-21-compatible JGit 7.8.1 release.
- [x] Verify PR CI unit tests and debug build on JDK 21 after pinning JGit 7.8.1; all jobs passed.
- [ ] Complete the final clean PR CI run after removing the temporary diagnostic step.


## Relay dependency security (2026-12-31)

- [x] Upgrade Wrangler to 4.177.0 so its Miniflare dependency graph no longer pins the old WebSocket client.
- [x] Pin transitive `ws` to patched 8.23.4 and regenerate `relay/package-lock.json` on GitHub Actions.
- [x] Add Node 22 relay CI coverage for `npm ci`, `npm test`, and `npm run typecheck`.
- [ ] Verify the relay PR CI run before merging.

## Blood as a project language (approved: IDEaz codes in and runs Blood projects)

Facts: TUR ships `blood` 0.0.30, aarch64 only (needs clang, lld). Upstream is pre-alpha.
Aive `main` (a61c51bd) bundles a Blood agent guide and its own proot/Termux runtime;
no command bridge for other apps is pushed yet.

- [x] Bridge contract: IDEaz's own `CommandBridge`.
- [x] `CommandBridge` interface and `BloodToolchain` (`blood/`), tested with a fake.
- [x] Open Blood projects (`package.blood`) without scaffolding the web starter over them.
- [x] `TermuxBridge`: IDEaz's own `CommandBridge` (replaces waiting on Aive), with a Termux tab (GitHub builds only).
- [ ] Try it on a device.
- [x] AI `blood_check` tool (type-check only) and console actions. Running AI-written code stays a button the person presses.
- [x] Setup check: `pkg install tur-repo`, `pkg install blood`; refuse non-arm64.
- [x] Blood template (mirrors `blood new`).
- [x] Editor highlighting for `.blood` (Android). The monochrome theme applies to every file in the editor.
- [x] `blood check` / `lint` / `test` / `build` / `run` actions; check diagnostics to the log and the AI loop.
- [x] `dist/` comes back from Termux (`termux-setup-storage` + a chosen return folder) and `dist/index.html` is previewed.
- [ ] A Blood UI starter that builds `dist/` (wasm + the upstream `pkg/ui/web` host); needs upstream `pkg/ui` in Termux.
- [x] GitHub build only; keep out of the `play` flavour.
- [x] Amend the design doc: on-device execution is currently excluded there.
