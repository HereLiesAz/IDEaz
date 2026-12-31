# IDEaz orb redesign — conveyance-compliant spec

Status: **orb shell implemented; this file remains a historical design record, not a claim that every proposal below shipped.** Current behavior and deferred items are documented in `docs/UI_UX.md`; source and tests are authoritative. The app now pins convey 0.10.1 and conveyance-core 0.7.0. If this document and `2026-05-01-ideaz-revival-design.md` disagree, the design doc wins (`AGENTS.md`, "Authoritative Design").

## Thesis

The app is its own icon: a draggable **orb** floating over the running app. Every control is reached
through it. The orb offers **only contextually pertinent functionality** and never lists an action
whose precondition is false. The live app is the product; the IDE is an instrument laid over it.

## Scope against the design doc

The orb floats over the *PWA preview* in the Play build. The design doc declares that build exposes
no overlay or accessibility surface (`2026-05-01-ideaz-revival-design.md`, lines 28 and 151). A
system-wide overlay over a *native* target app is Phase 2B and sideload only (lines 166 and 229).

- Play build / PWA path: the orb is an in-window composable over `WebProjectHost`.
- Native-target path (Phase 2B): the orb moves into the `TYPE_APPLICATION_OVERLAY` window.
- This spec designs the in-window orb. The overlay variant is out of scope and unverified.

## Verified findings (against source at the commit this file lands on)

- `docs/UI_UX.md` states purple `#BB86FC` on `#1E1E1E` (lines 66, 68). `ui/theme/Color.kt` defines
  monochrome (`#000000`, `#1C1C1E`, `#3A3A3C`, `#8E8E93`, white) plus amber `#FFC107`
  (`RailActiveOnDark`), selection green `#69F0AE`, success `#81C784`. **Code wins; the doc is stale.**
- `IdeNavRail.kt` declares 12 entries: Project, Git, host `main`, five sub-items (`prompt`, `build`,
  `reload`, `hard_reload`, `deploy`), one sub-toggle (`mode_toggle`), Files, Settings, Help.
- `AlertDialog(` call sites in `jvmSharedMain/.../ui`: 11 (`MainScreen` 1, `FileExplorerScreen` 4,
  `SettingsScreen` 3, `ProjectScreen` 2, `GitScreen` 1). `SnackbarHost`: `MainScreen` only.
  `PrimaryTabRow`: `ProjectScreen` only.
- `LiveOutputBottomCard` is defined (`LiveOutputBottomCard.kt:24`) and has no caller in `app/src`.
- UI source lives in `jvmSharedMain`; `webMain/.../WebApp.kt` declares a separate four-item rail
  (Project, Chat, Files, Settings). The orb must be specified for both, or scoped to one.
- Not verified, so not claimed: any touch-target size violation (an earlier draft named three
  offenders; a grep for `48.dp` in those files found nothing, and the source of that claim is unknown).

## Libraries: one division of labour

| Layer | Owner | Why |
|---|---|---|
| Semantics: Act, Gate, Place, Employment, ActEmphasis | conveyance-core | One declaration per action. |
| Verification: Conscience, ConsolidationAdvisor | conveyance-auditor (CI) | Lint with runtime evidence. |
| Rendering, motion, morphing | convey | Offer, Escort, Reversal, Yield, Enter, Migration, kinetic text. |

Rule: an Act is declared once, in conveyance. A thin adapter derives convey inputs from it.

~~~text
Act.consequence  -> ConveyGrammar meaning   (Send->send, Enter->navigate, Alter->morph)
Act state        -> ConveyOfferPhase        (Ready->Invite, Yielding->Progress, Settled->Success, Refused->Failure)
Gate.livesAt     -> conveyGateLocation
Act.inverse      -> ConveyReversal residue
ActEmphasis      -> ConveyWeight            (Heroic->Hero, Primary->Primary, Secondary->Secondary)
~~~

Open: `ActEmphasis.Supporting` has no clean convey tier. `ConveyWeight.Ghost` is decorative, so
mapping to it would mislabel a working Act. Proposed Supporting -> Secondary; unverified.

Compatibility is now verified at the source level: convey 0.10.1 pins conveyance-core 0.7.0 and both are consumed by IDEaz. The 0.10.1 orb API adds arbitrary vector/drawn icons, liquid morphing between icon silhouettes, registered backdrop icons, and independent fill opacity. IDEaz now uses the first pertinent action as its morphing icon, registers the live preview as a backdrop, and sets fill opacity independently of the rim. Android/desktop/PWA build and device acceptance remain CI/device verification tasks.

## The orb

- Draggable. Position = the user's drop point, clamped above the bottom sheet and the keyboard, and
  it returns home afterwards.
- Every UI element is reached through it. Buttons shown are contextually pertinent only.
- **Prompt** is a button that expands into a text input.
- **Select**: a button is dragged to the first corner of a rectangular region and placed; a finger
  drag from it defines the rest of the rectangle.
- One Heroic Act at a time. With a pending approval, the oldest owns the amber button.
- Hard Reload = long-press on Reload.

### Bottom sheet = the log

- The log lives in the bottom sheet. Approvals are inline rows in it; there are no dialogs.
- The sheet's bottom edge rides the keyboard's top edge; the prompt input is its last row.
- The sheet expands until a chat interface takes the whole screen. Chat and log are one stream.
- The orb moves out of the way of the sheet and the keyboard so it stays visible.

### Orb contexts

| Context | Buttons (Hero first) |
|---|---|
| Rest | Prompt (hero), Select, Reload, Places |
| Region selected | Prompt (hero), Reselect, Clear |
| Prompt input open | Select |
| Edit awaiting review | Approve & reload (hero), Reject, Undo edit |
| Sheet expanded / full-screen chat | Select, Places (Prompt dropped) |
| Missing key | Go to key (hero) |
| In Projects / Source / Keys | Back to preview (hero) |
| Build failed | Retry build (hero), Open log |
| Build current and unshipped | Deploy (hero), Reload, Places |

**Confirmed by Az:** the orb offers only contextually pertinent functionality; in expanded sheet or
full-screen chat it drops Prompt and offers only Select and Places. **Amended by Az:** at full
height the orb does not need to be seen, so the sheet's FULL detent hides it (step 4); the row above
now applies below FULL, and full-screen chat (step 6) is unresolved against this.
**Inferred, unconfirmed:** the "Build failed" and "Build current and unshipped" rows; whether a
*collapsed* sheet counts as "expanded"; what a running build offers (nothing, unless cancellable —
cancel support is unchecked).

## Replacements

| Today | Becomes | Mechanism |
|---|---|---|
| Deploy rail item + `AlertDialog` + `Snackbar` (`MainScreen.kt`) | One Offer: Invite -> Progress -> Settled(url) | `ConveyOffer`, Send consequence |
| Deploy disclosure text in the dialog | Inline on the Offer, shown before the tap | content, not a gate |
| Missing-key dialog | Blocked Prompt escorts to the key field | `ConveyEscort`, `conveyGateLocation` |
| Build / Reload / Hard Reload | Build is a Subject; Reload is its Alter | `ConveyYield` |
| Console tabs | One stream in the sheet, chips filter by Subject | `ConveyChip` |
| Chat failure cards | Orb Refused phase, retry in place | `ConveyOffer` |
| `ProjectScreen` tabs | One Collection; Create into it | `ConveyReversal` for remove |
| `mode_toggle` (Interact/Select) | The orb's Select button | superseded by the orb concept |
| Review card (Approve / Reject / Undo) | Inline approval rows; Undo edit is the declared inverse | `ConveyReversal` |

The other 10 `AlertDialog(` sites (file operations, settings, git) are not yet mapped. Each needs an
Act declaration before it can go.

## Motion grammar

Each meaning declared once, used for nothing else: navigate, select, morph, send, dismiss, refuse.
Spring and tween parameters are not specified here; they are unverified against current convey
source and belong in the spike.

## Visual language

- Monochrome, as in `Color.kt`. Amber `#FFC107` marks the Heroic Act and nothing else.
- Weight -> treatment: Hero = filled amber, Primary = white outline, Secondary = grey outline.
- Monospace for logs and paths; one sans for UI.

## Constraints that stay

AzNavRail owns top-level layout (no per-screen rail/bar padding). `azBottomSheet` for the console.
Overlay transparent in Preview, opaque in Settings. Every change passes the `AGENTS.md` gate.

## Plan

1. **Spike (one PR) — done, go on linkage.** `convey` and `conveyance-core` link via JitPack
   (pinned by commit SHA in `libs.versions.toml`) under Kotlin 2.4.21 / Compose 1.12.2; one
   `ConveyOffer` rendered in `MainScreen` as a debug-only probe (replaced by step 3);
   `:app:testDebugUnitTest :app:assembleDebug` passes. convey's `androidResources` fix is
   convey PR #36, merged; the pin is now its merge commit. The font is stored as real blobs there
   (not LFS pointers). Not verified: `conveyance-compose`, wasmJs, iOS, release packaging, and
   that Azrienoch renders on a device.
2. Theme, grammar and `ConveySystem` root. No visible change.
3. Deploy -> Offer (`DeployOffer.kt`, `DeployUi.kt`): done; the dialog and snackbar are gone. The Offer
   sits bottom-end until the orb (step 4) exists; Blocked has no gate escort yet.
4. Orb shell (`Orb.kt`, `OrbPlacement.kt`): done. A draggable, buttonless circle in the last
   `onscreen` layer, clamped above the sheet and the keyboard (the larger of the two, not their
   sum, until step 6), hidden at the sheet's FULL detent and whenever it cannot fit above the sheet. It stays where it is dropped; `OrbState.returnHome()` exists and is tested
   but has no caller yet, since "returns home afterwards" needs an act to follow (step 5's Select
   drag). The Deploy Offer now sits above the orb's home corner. Not verified on a device: keyboard
   insets, layering over the sheet, drag feel. The panel's entrance is the grammar's "reveal" (`LocalConveyGrammar`); no other orb motion (drag return, close, button states) goes through it.
5. Orb contents, **done except as listed** (`OrbActions.kt`, `Orb.kt`, `SelectionOverlay.kt`): tapping the
   orb opens a panel of contextual buttons, Hero first, chosen by `orbActions` in this precedence:
   off the preview, Back to preview; selecting, Stop selecting (inferred); Places open, Project /
   Files / Settings; edit awaiting review, Approve & reload (hero) + Reject (if rollback allowed);
   missing key, Go to key (the only button, as the table has it); prompt input open, Select;
   element selected, Prompt / Reselect / Clear; else Prompt (hero), Select, Reload, Places. Reload's
   long press is Hard reload. Prompt expands to a text input (IME Send or the Send button submits
   via `sendPrompt`; the panel is capped above the sheet/keyboard and scrolls). No preview URL means
   no orb. Select: a finger drag over the preview draws the rectangle and selects the element at its
   centre (the bridge takes a point; `requestInspect(x, y)`); afterwards the orb returns home.
   **Not built / deviations:** the Select *button* is not itself dragged to the first corner (the
   finger drag defines both corners); "Region selected" means an element, not a rectangle; Places is
   Project / Files / Settings (the spec never defines it; chosen); "Build failed" and "Build current
   and unshipped" rows (no such build state exists); Undo edit stays inline in the sheet (step 7);
   Prompt attachments (the rail's Prompt popup keeps them). Buttons are plain Material, not convey,
   and only the panel's entrance goes through `ConveyGrammar` ("reveal"). Not verified on a device: panel placement,
   keyboard behaviour, drag-vs-tap feel, long-press feel.
6. Sheet rides the keyboard; chat takeover; orb drops Prompt: **partly done**. `IdeBottomSheet`'s
   expanded column has `imePadding()`, so the chat input rides the keyboard's top edge (the sheet
   itself is `azBottomSheet` from AzNavRail and its bottom edge is not moved); arriving at FULL lands
   on the Chat tab; at HALF the orb drops Prompt (`OrbContext.sheetExpanded`; a collapsed sheet does
   not count, inferred). **Not built:** chat and log as one stream (they are still separate tabs);
   the orb at FULL (hidden per Az's amendment, so "Select, Places in full-screen chat" is moot).
   Not verified on a device: `imePadding` inside the sheet, FULL landing.
7. Inline approvals; Reversal for Undo edit: **partly done**. The edit review card (Approve & reload,
   Reject, Undo edit, force-restore) now shows above the log on every tab, not only Chat, and the orb
   carries Approve & reload / Reject. **Not built:** `ConveyReversal` for Undo edit (IDEaz does not
   depend on convey; only on conveyance-core), and the oldest-pending-approval rule (the app holds one
   review at a time). Dialogs: the contextual-chat overlay still has its own Approve/Reject buttons.
8. Rail collapse; remove `mode_toggle`: **done**. `mode_toggle`, `reload` and `hard_reload` are gone
   from the rail (the orb owns Select, Reload, long-press Hard reload); Project, Git, Files, Settings,
   Prompt, Build and Deploy stay (Prompt keeps attachments; Deploy has no orb row yet).
9. Projects Collection; delete tabs and `LiveOutputBottomCard`. **Done** (`ProjectMode`; `LiveOutputBottomCard.kt` deleted).
10. Correct `UI_UX.md` and `screens.md`: **done** (orb model, rail items, tabs; the unbuilt "Update
    popup" and "persistent notification" marked as such after a search found no code). Wire
    `conveyance-auditor` into `pr-ci.yml`: **not done, deliberately.** It needs a rendered screenshot
    of a real screen, an `auditFrame` from a `conveyance-compose` registry (IDEaz does not depend on
    it), and a judge (a provider API token held as a repository variable, or a local vision model).
    Its own README says a check that silently no-ops without them "teaches everyone to stop trusting
    the pipeline", and a CI job failing for a missing token would block every PR. Needs Az's call on
    the token and the screen.

One feature per step, regression tests alongside.

## Open questions

1. Supporting -> Secondary: acceptable?
2. Does the orb snap to an edge, or stay where dropped?
3. Spike first, or commit to the full redesign?
4. Orb on the web target (`WebApp.kt`) too?
