# IDEaz: UI/UX Design System

## Overview
IDEaz is a **visual, post-code creation engine**. The user acts as a director, interacting with their live app, while the AI acts as the engineer.

## The Core Interaction Model
The interaction model revolves around the **Live App** and the **Orb**, both inside the app's own window.

1.  **The Live App:** The user's running PWA, in `WebProjectHost`.
2.  **The Orb (`OrbActions.kt` here; the orb itself is convey's `compose.conveyance.orb`, adapted by `Orb.kt`):** A draggable circle floating over the live app. Tapping it opens a panel of the buttons that are pertinent right now (`orbActions`); when only one is pertinent the tap does that action directly, with no panel; with nothing pertinent (no project preview), it is not drawn. Spec: `docs/plans/2026-12-01-ideaz-orb-redesign-spec.md`.
3.  **The Global Console (`IdeBottomSheet`):** A persistent bottom sheet for logs and chat. Pending edit approvals appear in it on every tab.

The earlier overlay-window design (`IdeazOverlayService`, `TYPE_APPLICATION_OVERLAY`) is wired but inert; see `docs/screens.md` §7. Nothing below depends on it.

## The Orb

The app pins **convey 0.10.1** and **conveyance-core 0.7.0**, the same pair used by convey 0.10.1 itself. `OrbShell` owns drag, placement, panel, prompt input and motion; IDEaz owns the pertinent-action table. At rest the orb carries the app's Code identity; contextual actions replace it with their icon, so the library liquid-morphs between them. The preview registers a Code icon through `Modifier.orbBackdrop`, while the Deploy card registers RocketLaunch; the orb wears the icon of the smallest marked surface beneath it. `fillOpacity = 0.88f` thins only the orb's fill, not its rim or action icons. The custom Select icon uses `OrbIcon.Draw`, so both vector and caller-drawn icons participate in the same morph pipeline.

*   **Buttons, Hero first.** Exactly one Heroic button (filled amber) at a time; Primary is a white outline, Secondary a grey outline.

| Context | Buttons |
|---|---|
| Rest | Prompt (hero), Select, Reload, Places |
| Prompt input open | The row it would be, minus Prompt (the orb is the input) |
| Selecting | Stop selecting |
| Element selected | Prompt (hero), Reselect, Clear |
| Edit awaiting review | Approve & reload (hero), Reject |
| Missing API key | Go to key |
| Off the preview (Project, Files, Settings) | Back to preview |
| Places open | Project, Files, Store, Settings, Deploy |

*   **Prompt**: tapping the orb expands it leftward into a chat input; the other buttons stack above it. The buttons have no panel behind them. Every action is an icon, described but not labelled (Select is a dotted square, Places three bars). **Select**: a finger drag over the preview draws a rectangle and selects the element at its centre (the web bridge answers a point, not a rectangle); a tap selects the element under it. **Reload**: tap reloads, long-press hard-reloads.
*   **Fade.** While the panel is closed, a touch on the app beneath (`MainScreen`'s content layer watches without consuming) fades the orb to `ORB_FADED_ALPHA` and it ignores single taps; a double tap opens it (as a tap would) and a drag makes it solid again (`OrbState.faded`, `doubleTapOpens`). The double-tap listener exists only while faded, so a solid orb's taps never wait out a double-tap window. Not verified on a device: whether the touch watcher sees a WebView's touches.
*   **Placement.** The orb stays where it is dropped, clamped above the sheet and the keyboard; it returns home after a Select. It is hidden at the sheet's FULL detent.
*   **Not built:** "Build failed" and "Build current and unshipped" rows (no such build state exists); Prompt attachments in the orb (the Prompt popup keeps them). Not verified on a device: drag-vs-tap feel, panel placement, keyboard behaviour, and the backdrop/morph transition under real preview content.

## Key Interface Elements

### 1. The Rail
*   **Items (historical; there is no rail):** Project, Git, Files, Settings, and an "IDEaz" host with Prompt, Build and Deploy. Reload, Hard Reload and the Interact/Select toggle moved to the orb.

### 2. The Pull-Up Bottom Card (Console)
A versatile bottom sheet that provides visibility into the background processes.
*   **Tabs (in order, `SheetTab`):** AI, Git, Log. See `docs/screens.md` §3 for what each tab shows.
*   **Content:** Log output from respective sources.
*   **Empty State:** Displays context-aware messages (e.g., "No build logs yet") when no logs are available for the selected tab.
*   **Theming:** High contrast (Dark Grey/White in Dark Mode, Light Grey/Black in Light Mode).

### 3. The Update Popup and the Persistent Notification
*   **Not implemented.** Earlier versions of this file specified an "Updating, gimme a sec." popup (copying any prompt text to the clipboard) and a foreground-service notification showing recent log lines. A search of `app/src` finds neither: no such message string, and the only notification/foreground-service code belongs to the external-AI bridge (`ExternalAiOverlayService`), not the IDE. They are kept here as unbuilt intentions, not behaviour.

## Visual Language & Theming (`ui/theme`)
*   **Theme:** Material 3 Dark Mode (Default). High contrast.
*   **Palette:**
    *   **Background:** `#1E1E1E` (Dark Grey).
    *   **Surface:** `#2D2D2D`.
    *   **Primary:** `#BB86FC` (Purple).
    *   **Error:** `#CF6679`.
*   **Typography:** Monospace for code/logs. Sans-serif for UI (Standard Material 3 Expressive).
*   **Dark/Light Mode:** User-toggleable or System follow.

## Common UI Patterns
*   **`IdeButton`:** Icon-only button (`ui/IdeControls.kt`). `text` is the accessibility description and the tooltip, never visible; the icon comes from `ideIconFor(text)` (`ui/IdeIcons.kt`) unless passed explicitly. Labels that destroy something (`ideIsDestructive`) draw in the error colour. A new label must be added to `IdeIconsTest`, or it gets the fallback ellipsis. `IdeTextBox` takes `submitLabel` the same way. `IdeButtonShape.RECTANGLE` (the default) draws an outlined circle, the orb's Primary look. Orb buttons are circles with a description but no tooltip: a tooltip is a long press, which Reload already uses.
*   **`IdeTextBox`:** Standard input field (`ui/IdeControls.kt`): transparent, a line beneath it and no box.
*   **`IdeDropdown`:** Pick-one field (`ui/IdeControls.kt`), drawn like `IdeTextBox` (transparent, a line beneath, label, arrow, optional supporting text) over `ExposedDropdownMenuBox`. The caller owns the selection. Used for the AI assignment, log level, theme and external-AI-window pickers; no raw Material `TextField` remains outside `IdeControls.kt`.
*   **`IdeDialog`:** The app's only dialog (`ui/IdeControls.kt`), a drop-in for Material's `AlertDialog` (same parameter names). Drawn like the orb: background colour, 2dp rim, no tonal elevation, `IdeButton` actions. No call site uses `AlertDialog` any more.
*   **Deploy Offer (`DeployOffer.kt`):** an opaque bordered card (background colour, outline, 12dp radius), so it stays legible over Settings, Project and Files.

## Accessibility
*   **Content Descriptions:** All icons and images must have content descriptions.
*   **Touch Targets:** The target is a minimum 48dp, and every `IconButton` gets it for free from Material 3's default sizing. It is not enforced everywhere, though: several plain `Text` rows use `clickable`/`combinedClickable` with no minimum-size modifier, so their actual tap area is just the text bounds plus whatever padding was added — well under 48dp. Known offenders: `GitScreen.kt`'s `BranchNodeView` branch-name row (now the Git tab) (no padding at all around the clickable text), `FileExplorerScreen.kt`'s file/folder list rows (`vertical = 8.dp` padding on a `bodyMedium`/default-style row, roughly 36dp tall), and `IdeBottomSheet.kt`'s `LogRow` (`vertical = 2.dp` padding on `bodySmall` text, closer to 20dp tall). Group related elements (e.g. Label + Switch) into a single toggleable row.
*   **Semantics:** Use `heading()` semantics for section titles.

## Layout Rule: The Orb and the Sheet Own Overlay Layout

There is no navigation rail. Navigation is the orb's Places row (Project, Files, Store, Settings, Deploy); the console is `IdeBottomSheet`, hosted by `IdeSheetHost` (`jvmSharedMain/.../ui/IdeSheet.kt`).

The window is edge-to-edge with system bars hidden (immersive; edge swipe reveals them transiently) — set in `MainActivity`. The sheet's bottom edge rides `max(IME, navigation bars)` (`rememberBottomInset()`); the orb and the Deploy offer clear `sheetClearance(detent, screenHeight) + inset`, so nothing overlaps the sheet or the keyboard. Screens do not pad for bars.

A `fillMaxSize()` (or `fillMaxHeight()` / `fillMaxWidth()`) container is justified only when:

1.  **It draws** — a background, scrim, border, or other visible paint.
2.  **It hit-tests** — a gesture detector that actually consumes pointer events (`pointerInput`, `combinedClickable`, etc.).
3.  **It is the direct child of a screen slot** and needs to fill it.
4.  **It owns alignment** — `Box(contentAlignment = ...)` or similar where the size is required for the alignment to be meaningful.

Anything else is redundant.

### Bottom sheet

Detents: HIDDEN (24dp: the handle alone, at the very bottom edge), PEEK (76dp: handle, latest log line, outlined "N need you" chip), HALF (0.5 of screen), FULL (0.9). A drag or tap on the handle moves one detent. HIDDEN has no other way back: no orb button. It comes up to PEEK by itself when an edit awaits review or a Deploy asks or fails. Open: tabs AI / Git / Log at the left, Copy and Clear at the top right (the Log tab adds Save and Pause). The sheet has no text input besides the Git tab's commit message: the orb's Prompt is the chat input. The pending-edit approval card is in the AI transcript, and above the Git and Log tabs. Tapping the peek chip opens HALF on AI.

## Production Interaction Contract

Every user-initiated operation must expose prerequisite validation and consequence before execution; named progress and cancellation policy during execution; a durable receipt on success; retained input, retry, and sanitized details on failure; and reconciliation after rotation, process death, connectivity loss, or upgrade. Accessibility and least-privilege disclosure apply at every stage. See [`ux_userflow_audit.md`](ux_userflow_audit.md) for the full flow inventory and release gates.

On-device failure cards remain outside model history. Cloud fallback must name the
destination and transmitted context beside a one-shot approval control; displaying a
failure never authorizes transmission.

A local model may request one read-only Gemini consultation before using any other
tool. The consent card shows the exact question/context and byte count; it names the
destination and states which data is excluded. Merely displaying the card performs no
network request. **Send once** transmits exactly that preview; **Keep local** resumes
without transmission. Cloud advice is untrusted text returned only to the local loop,
and Gemini receives no repository map, history, attachments, credentials, or IDE tools.

On-device file mutations stop at a review card before the WebView reloads. The card
lists every changed path and offers **Approve & reload** or **Reject**; an approved
edit retains its out-of-tree checkpoint as an **Undo edit** action until later project work
makes that rollback unsafe.
Validation failures replace approval with a recheck action. Recovery from a crash
during a write permanently disables automatic rollback for that checkpoint; later
validation cannot resurrect a destructive button merely by changing its clothes.

### Current release scope

Only PWA projects are selectable, matching the revival design's Phase 1 daily-driver scope. Other recognized repositories may be detected so their metadata is not rewritten, but their creation, initialization, and App View mounting remain disabled until their target loops pass end-to-end verification.
