## Workflow outcomes and events

Before polling GitHub, read what the repo already records.

- **Where to look:** `.github/workflows/README.md` has a table with one outcome badge per workflow (Execution: Central or Local). Each badge URL on `workflows.hereliesaz.workers.dev` returns the latest outcome. Append `&view=run` for the run itself.
- **Logs:** per-run `outcome.json` and `logs.zip` live on the `workflow-outcomes` branch under `runs/<run-id>/<attempt>/`. Fetch the branch and read them before guessing why a run failed. Central hand-off runs are trackers, not execution.
- **Hooking in:** do not poll or sleep. Subscribe to the PR (`subscribe_pr_activity`). CI results, reviews and comments arrive as events. When nothing is left to do, end your turn. An event wakes you.
- **Bots:** summaries and "review unavailable" notices are information, not tasks. Act only on a finding you have verified.
- **Honesty:** if you could not run a check, say so. A pending check is not a passing one.

# Agent Instructions

**CRITICAL INSTRUCTIONS FOR ALL AI AGENTS:**

Before committing ANY changes, you **MUST** strictly adhere to the following workflow. **NO EXCEPTIONS.**

1.  **Code Review:** You must request and receive a complete code review.
2.  **Verify Build & Tests:** You must run a full build and ensure all tests pass. Use `./gradlew :app:testDebugUnitTest :app:assembleDebug` (what `pr-ci.yml` runs). A full `./gradlew build` also packages the release/play variants, which fail without a release keystore (`KEYSTORE_FILE`).
3.  **Update documentation that is now wrong.** Correct anything your change
    falsified, in place. Do **not** append a changelog entry describing what you
    did — the commit already says that, and saying it twice is how `docs/TODO.md`
    reached 56 KB of append-only prose that had never once shrunk, under a heading
    whose own first line said it was superseded. A file map that is 78% accurate
    is worse than none, because a reader cannot tell which 78%.
4.  **Update version:** Follow the versioning strategy below.
5.  **Commit:** Only AFTER steps 1-4 are successfully completed may you commit your changes.

## Versioning Strategy

* **Format:** `IDEaz-a.b.c.d.apk` (e.g., `IDEaz-1.0.0.14.apk`).
    * `a` (Prime): User controlled.
    * `b` (Minor): Incremented by Agents for **Major Features/Functions**.
    * `c` (Patch): Incremented by Agents for **Small Functions/Bug Fixes**.
    * `d` (Build): Incremented programmatically by CI.
* **Instruction:** When completing a task, you MUST update the `minor` or `patch` values in `version.properties` appropriately.

---

## Authoritative Design

All non-trivial work should align with the active revival design and phase plans:

* **Design doc:** `docs/plans/2026-05-01-ideaz-revival-design.md`
* **Phase 0 plan (Triage):** `docs/plans/2026-05-01-phase-0-triage.md`
* **Phase 0 follow-ups:** `docs/plans/phase-0-followups.md`

If a doc and the design doc disagree, the design doc wins.

## Critical Known Issues / Discrepancies

*   **`RepoDelegate.uploadProjectSecrets` does not exist.** `utils/GithubSecretBox` (a pure-JVM, libsodium-compatible `crypto_box_seal` over BouncyCastle) and its test are still in the tree, but nothing calls them: no code uploads Actions secrets to a user's repository, and Deploy no longer needs any (the central HereLiesAz/workflows Worker builds and publishes with its own credentials — see `docs/workflow.md` §2.2). Wire it up or delete it; do not describe it as working. See `docs/plans/phase-0-followups.md` for the history.
*   **WebView `file://` URI exposure — RESOLVED (Phase 1).** The `WebViewAssetLoader` migration to `https://appassets.androidplatform.net` is complete. `WebProjectHost` now sets `allowFileAccess = false` / `allowContentAccess = false`, and the deprecated `allowFileAccessFromFileURLs` / `allowUniversalAccessFromFileURLs` flags have been removed (see `WebProjectHost.kt`). `SourceContextHelper` additionally enforces project-directory containment on the JS-bridge `__source:` tag.

## Documentation Index

The `docs/` folder contains the documentation for this project. These files are an extension of this `AGENTS.md` and are **equally important**.

*   **`docs/plans/2026-05-01-ideaz-revival-design.md`**: The design doc — current source of truth.
*   **`docs/plans/2026-05-01-phase-0-triage.md`**: The active Phase 0 implementation plan.
*   **`docs/plans/phase-0-followups.md`**: Recorded Phase 1 / Phase 2 debts.
*   **`docs/file_descriptions.md`**: A map of the codebase.
*   **`docs/AGENT_GUIDE.md`**: Detailed guide for AI agents.
*   **`docs/TODO.md`**: Pointer to the design + active phase plan.
*   **`docs/UI_UX.md`**: Visual design and interaction patterns.
*   **`docs/architecture.md`**: High-level system architecture.
*   **`docs/auth.md`**: Authentication mechanisms.
*   **`docs/blueprint.md`**: Core vision and roadmap (historical/phased — see its own staleness note).
*   **`docs/build_pipeline.md`**: Remote-build pipeline (GitHub Actions).
*   **`docs/conduct.md`**: Code of conduct for agents.
*   **`docs/data_layer.md`**: Data storage, API, and state management.
*   **`docs/error_handling.md`**: Strategy for handling and reporting errors.
*   **`docs/external-ai-app-host.md`**: Installed-AI-app overlay/bridge automation.
*   **`docs/fauxpas.md`**: Common mistakes and anti-patterns.
*   **`docs/manifest.md`**: AndroidManifest explanation.
*   **`docs/misc.md`**: Miscellaneous info (templates, logs).
*   **`docs/performance.md`**: Performance guidelines.
*   **`docs/platform_decision_helper.md`**: PWA vs Android-native decision.
*   **`docs/privacy-license-telemetry-review.md`**: What IDEaz collects and transmits by default.
*   **`docs/screens.md`**: Overview of application screens.
*   **`docs/task_flow.md`**: Operational workflows.
*   **`docs/testing.md`**: Testing strategy.
*   **`docs/ux_userflow_audit.md`**: UX/user-flow audit and release-blocker tracking.
*   **`docs/web.md`**: The wasmJs browser PWA, its relay (`relay/`) and limits.
*   **`docs/workflow.md`**: CI/CD and build processes.

## Recent Changes (Summary)

*   **Phase 0 triage in progress.** Removing dead code paths (React Native, Flutter, Python, Zipline / Redwood, on-device toolchain, `VirtualDisplay`-based `AndroidProjectHost`, Jules CLI, Gemini CLI, "Race to Build") to regain a green build before Phase 1.
*   **Architecture pivot.** Primary project host is `WebProjectHost`. A future arbitrary Android-target inspection loop remains separate Phase-2 work.
*   **AI distribution split.** Google Play is provider-API/BYO-key only. GitHub `debug`/`release` builds may use the explicitly enabled, package-scoped installed-Gemini bridge, with Gemini API fallback when an AI Studio key exists. Both paths share the same edit-review contract.
*   **Build distribution split.** GitHub Releases stay on `release`; Play publishes the dedicated policy-safe `play` build via `bundlePlay`.
*   **Build pipeline pivot.** User-project builds remain remote-only via GitHub Actions. The on-device toolchain and Maven Aether resolver are gone.
