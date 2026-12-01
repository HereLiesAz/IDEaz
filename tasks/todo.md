# Real IDEaz on desktop (JVM) and in the browser (wasmJs PWA)

## Phase 1: Desktop runs the real IDE
- [ ] Platform seams (jvmSharedMain, android + desktop actuals): `KeyValueStore`, `CredentialStore` (interface to common), `AppDirs`, `Notifier`, `UrlOpener`, `FolderPicker`, `Log`.
- [ ] `SettingsViewModel` / `MainViewModel` → `androidx.lifecycle.ViewModel` with an injected `PlatformServices`; Android-only paths (DocumentFile import, Binder Aive, broadcasts) behind the platform.
- [ ] `AiAdapterFactory` split: jvmShared OkHttp adapters (OpenAI-compatible, Anthropic, Aive relay, Google AI Mode where a browser exists); Android extension adds google-genai Gemini + app bridge. Gemini on desktop via its OpenAI-compatible endpoint.
- [ ] Move UI to jvmShared: MainScreen, IdeNavHost, IdeNavRail, IdeBottomSheet, AiChatTab, Project*, Settings, Git, FileExplorer, theme, delegates.
- [ ] `expect` UI seams: `PreviewHost`, `CodeEditorView` (BasicTextField off-Android), dynamic colour.
- [ ] Desktop `Main.kt` builds services → `IDEazTheme { MainScreen }`. Storage under `~/.ideaz`.
- [ ] Verify: launch under Xvfb, screenshot, create a project, chat with a keyless model, write files, preview.
- [ ] Build the test PWA through the desktop app.

## Phase 2: wasmJs PWA
- [ ] `webMain` source set; Ktor (fetch) client; files in OPFS/IndexedDB; manifest + service worker.
- [ ] Browser limits: AI hosts without CORS and git smart-HTTP need a relay; no secure key store.

## Review
