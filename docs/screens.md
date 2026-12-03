# Screen Definitions

## 1. Main Host Screen (`MainScreen.kt`)
*   **Role:** Container for the IDE management UI and the embedded target host.
*   **Components:**
    *   No navigation rail. Places (**Project, Files, Settings**) and **Deploy** are the orb's Places row.
    *   `IdeBottomSheet` (on `IdeSheetHost`): Tabs AI / Git / Log, no text input of its own (the orb's Prompt is the chat input). Detents HIDDEN / PEEK / HALF / FULL; see `docs/UI_UX.md`.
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
*   **Tabs (in this order, `SheetTab`):**
    *   **AI:** The conversation (`AiChatTab`), with the pending edit review inline. Copy copies the transcript; Clear clears it.
    *   **Git:** `GitPanel` (below).
    *   **Log:** Every log line. Copy (the selected lines, if any, else all), Clear, Save and Pause are at the top right.
    *   There is no text input in the sheet; prompts go through the orb.

## 4. Git tab (`GitPanel`, in `GitScreen.kt`)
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
*   **Role:** Install hosted language models (`kind: llm`, endpoint tier, `openai-chat`) and remote A2A agents (`a2a-jsonrpc`) from azphalt.store. An agent is not a model: it gets your prompt and the conversation, never your project, and is marked "(Azphalt agent)" in AI Assignments. Opened from the orb's Places (Store) or Settings → Store Models. Opaque background.
*   **Flow:** search → **Inspect & install** downloads and verifies the package and shows trust status, where prompts go (operator, retention, terms), key requirement and any required inputs; an untrusted signer or a changed publisher key needs its own checkbox before **Install** enables. Installed models are listed with **Remove** (confirmation; also deletes the saved key). Installed models appear in AI Assignments but are never used for automatic failover.
*   **Sandbox models (`sandbox-weights`, `github-actions-runner`):** open-weights models that run in a private GitHub Actions repository of yours (`azphalt-llm-sandbox` by default), never on the device. Their panel is a consent screen: operator and data handling, model licence, weights size and every download URL, the permissions the setup needs from your GitHub token, the runner requirements (checked against a standard GitHub-hosted runner; a package that needs more is refused before the panel opens), and any inputs. A key you enter is stored as an Actions secret in that repository, not in IDEaz. **Install** stays disabled until you tick the confirmation and your GitHub token (Settings) is present; installing commits the package and its audited runner workflow in one commit, runs the setup smoke test, and only registers the model if that run finishes. The package's `setup.script` is committed to the sandbox and never run on the device. A sandbox model is slow (one workflow run per reply), is shown as "sandbox" in AI Assignments, has none of IDEaz's tools, and what it returns is untrusted text.

*   **Models tab (on-device models, install and store only):** the screen has two tabs, *Language models* (default, everything above) and *Models*. Models searches `kind=asset` packages of type `onnx`, `tflite`, `litert` or `sherpa-bundle`. **Inspect & install** downloads and verifies the signed package, then shows the weights' own license first (SPDX id, commercial-use flag, attribution, license URL, source URL; "No model license declared" when absent), the file count and size, the hosts the files come from, the declared requirements (informational) and the trust status. **Install** stays disabled until you tick "I have read the license" (plus the untrusted-signer / publisher-change boxes when they apply). Remote files download over HTTPS with resume, a progress bar and **Cancel** (the partial file is kept, installing again resumes), and each is checked against its manifest `sha256-` checksum before it is kept; nothing is registered unless every file verified. Installed models are listed with **Remove** (confirmation; deletes the files). IDEaz has no model runtime: it stores the files and never loads or runs them, and none of this is verified on a device.

## 7. Phase 2 Overlay (deferred until Phase 2)
The original IDEaz overlay loop — `IdeazAccessibilityService` for node capture and `IdeazOverlayService` for the floating UI — remains wired but inert. PWA is the sole selectable production target. Android stays detectable for existing-project metadata, but Setup does not offer Android creation or permit Android initialization, and loading an Android repository does not mount the placeholder App View. The gate remains until Phase 2 lands and verifies the Android-target loop.

## 8. Production-readiness status

The complete cross-screen flow inventory, risk assessment, and release gates live in [`ux_userflow_audit.md`](ux_userflow_audit.md). The PWA path is the only credible current daily-driver loop; the selectable Android path must remain release-gated until its Phase 2 placeholder is replaced by an end-to-end, tested experience.
