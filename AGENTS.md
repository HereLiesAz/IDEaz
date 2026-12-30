## Workflow outcomes and events

Before polling GitHub, read what the repo already records.

- **Where to look:** `.github/workflows/README.md` lists outcomes by original workflow (Execution: Central or Local). Append `&view=json` to a badge URL for the exact `execution_repository`, `run_id`, `attempt`, `run_url` and, when available, `logs_url`. Append `&view=run` for the stored outcome/log directory or native execution. After cloning a template, verify the badge URL uses the new repository ID and confirm it in JSON when an outcome exists.
- **Logs:** central outcomes and logs live on the original repository's `workflow-outcomes` branch under `runs/<run-id>/<attempt>/` (primary) or `runs/1504479950/<run-id>/<attempt>/` (secondary). Use the JSON or terminal Check Run rather than guessing the path. Concatenate numbered ZIP parts if needed. Local CI logs remain in native Actions. A green hand-off tracker is not a green execution; a pending archive is not missing or failed.
- **Live reporting:** subscribe to the PR (`subscribe_pr_activity`) where available and use [the Worker progress stream](https://github.com/HereLiesAz/workflows/blob/main/docs/WORKFLOW_OUTCOMES.md#live-progress-subscriptions) for run/job lifecycle and archive updates. Reconnect with the last sequence; identify runs by execution repository, run ID and attempt. Never put bearer credentials in URLs. Do not poll, sleep, add a reporting workflow, or dispatch a duplicate run just to get results.
- **Execution:** ordinary CI stays in the target repository; the Worker directly dispatches eligible registered central workflows without a runner-bound gateway. The secondary account is CodeQL-only overflow, not another controller; do not copy central secrets or choose an executor in target workflow requests.
- **How automation works here:** workflows are centralized in `HereLiesAz/workflows` (public; you need no access to it and should not ask for it, everything you need is in this section). The files in `.github/workflows/` are trackers that only hand off. The real source lives in the controller's `registry/<repository-id>/`. A Worker (`workflows.hereliesaz.workers.dev`) receives this repo's webhooks, matches them to the registered triggers and dispatches the shared implementation. Results return as commit statuses and Check Runs on the commit. This repo's own CI (one workflow, the only one allowed to stay local; it reports with the `ci-report` action) runs in this repo, and its progress is on the controller's `ci-status` branch under `repositories/<repository-id>.json`.
- **Rules:** you MUST use the generalized workflows. Do not add a new workflow file here to get new automation: sync rejects an unregistered workflow file, and editing a tracker changes nothing that runs. Do not hard-code a repository name, copy a central secret, or choose an executor. At most one local CI per repository.
- **Setting up or changing a workflow:** submit the capability to `HereLiesAz/workflows` (use its "Generalized workflow submission" issue form, or a PR built from `templates/generalized-workflow.yml`). The workflow must declare `# workflow-policy: generalized-v1` and a generic `# workflow-purpose:`, take a required `target_repository` input, parameterize every repository-specific path, branch, package ID and artifact, declare each secret as `# required-secret: NAME | purpose` (reuse names from `policy/workflow-policy.json#secret_catalog`) and start with a `policy_secret_preflight` job. Scripts and composite actions that belong to this project stay here; the central run checks this repo out at the triggering SHA. After it merges, run "Sync repository workflows" (`sync-repository.yml`) for this repo. Full rules: https://github.com/HereLiesAz/workflows/blob/main/docs/WORKFLOW_POLICY.md and https://github.com/HereLiesAz/workflows/blob/main/docs/REPOSITORY_ONBOARDING.md.
- **Where a failure is:** a central run executes in the controller's Actions (or the overflow `Azcamehere/workflows-overflow`), never here. Read its archived log on `workflow-outcomes` (above) before opening the controller. A failed sync is a `sync-repository` run in the controller.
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
