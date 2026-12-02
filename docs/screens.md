# Screen Definitions

## 1. Main Host Screen (`MainScreen.kt`)
*   **Role:** Container for the IDE management UI and the embedded target host.
*   **Components:**
    *   `IdeNavRail`: Navigation rail items are **Project, Git, Files, Settings**, plus an IDEaz host with Prompt, Build and Deploy (no "Libs" — no dependency-manager screen exists in this release).
    *   `IdeBottomSheet`: Console / chat / AI log. Arriving at the FULL detent lands on Chat; the chat input rides the keyboard (`imePadding`); a pending edit review shows above the log on every tab.
    *   `OrbShell`: the draggable orb and its contextual panel (see `docs/UI_UX.md`).
    *   `WebProjectHost`: Hosts the PWA target in a WebView (the daily-driver loop).
    *   Phase-2 Android-target host placeholder (the real overlay-based path arrives in Phase 2).

## 2. Project Screen (`ProjectScreen.kt`)
*   **Role:** Entry point for project selection and creation.
*   **One collection, no tabs.** The screen is the list of local projects. Opening one loads it. Everything else is a mode entered from the collection and left by "‹ Projects":
    *   **New project:** creation controls (`SetupTab` with `isCreateMode = true`).
    *   **Clone:** clone from a GitHub URL; on success goes to Configure.
    *   **Configure** (button on the Current Repository card): initialization + workflow injection. "Open project" scaffolds the project, writes `.gitignore` and makes the initial commit; nothing is pushed. Publishing is the rail's Deploy action (see `docs/workflow.md` §2.2).

## 3. The Global Console (`IdeBottomSheet`)
*   **Role:** Visibility into background processes.
*   **Tabs (in this order, `IdeBottomSheet.kt`'s `tabs` list):**
    *   **All:** Every log line, unfiltered.
    *   **Build:** Live stream from `BuildService` (post-Phase-0, this is the remote-build poller).
    *   **Git:** Output from `GitManager`.
    *   **AI:** Activity stream from the active AI provider.
    *   **System:** System/lifecycle events.
    *   **Chat:** Conversational history (`AiChatTab`).
    *   The prompt input (`ContextlessChatInput`) is rendered under every tab, not just Chat — sending from a non-Chat tab now switches to Chat automatically so the reply is visible (see `docs/ux_userflow_audit.md`).

## 4. Git Screen (`GitScreen.kt`)
*   **Role:** Branch tree, commit history, stash controls, force-update workflow files.

## 5. Developer Tools (Auxiliary / Escape Hatches)
*   **File Explorer (`FileExplorerScreen.kt`):** Direct filesystem access to project directory.
*   **File Viewer (`FileContentScreen.kt`):** View / edit file content.

## 6. Settings Screen (`SettingsScreen.kt`)
*   **Role:** Configuration. Opaque background.
*   **Sections:** Saved Settings & Credentials (PBKDF2-encrypted export/import), Signing Configuration, API Keys (Jules/GitHub/AI Studio plus four free-tier and three paid-tier OpenAI-compatible providers), Store Models (keys for Azphalt-store LLMs and the way into the store), On-device Models, AI Assignments, Permissions (with an "Open App Info" shortcut for Android's restricted-settings block on sideloaded apps), Preferences/Theme/Logs/Updates. Every provider credential and the signing passwords are stored through Android Keystore, never copied into WorkManager state. See [`auth.md`](auth.md) and [`manifest.md`](manifest.md) §V for the full detail.

The Chat tab renders local-provider failures as status cards outside conversational
history. Cards expose retry availability, whether cloud fallback could be offered
with explicit approval, and the sanitized diagnostic ID. Retry replays locally. An
eligible fallback card discloses exactly what leaves the device and provides a
one-shot **Approve Gemini once** button; no fallback runs merely because the card
exists, which is a low bar privacy has nevertheless watched software trip over.

## 6a. Azphalt Store (`AzphaltStoreScreen.kt`)
*   **Role:** Install hosted language models (`kind: llm`, endpoint tier, `openai-chat`) from azphalt.store. Opened from Settings → Store Models. Opaque background.
*   **Flow:** search → **Inspect & install** downloads and verifies the package and shows trust status, where prompts go (operator, retention, terms), key requirement and any required inputs; an untrusted signer or a changed publisher key needs its own checkbox before **Install** enables. Installed models are listed with **Remove** (confirmation; also deletes the saved key). Installed models appear in AI Assignments but are never used for automatic failover.

## 7. Phase 2 Overlay (deferred until Phase 2)
The original IDEaz overlay loop — `IdeazAccessibilityService` for node capture and `IdeazOverlayService` for the floating UI — remains wired but inert. PWA is the sole selectable production target. Android stays detectable for existing-project metadata, but Setup does not offer Android creation or permit Android initialization, and loading an Android repository does not mount the placeholder App View. The gate remains until Phase 2 lands and verifies the Android-target loop.

## 8. Production-readiness status

The complete cross-screen flow inventory, risk assessment, and release gates live in [`ux_userflow_audit.md`](ux_userflow_audit.md). The PWA path is the only credible current daily-driver loop; the selectable Android path must remain release-gated until its Phase 2 placeholder is replaced by an end-to-end, tested experience.
