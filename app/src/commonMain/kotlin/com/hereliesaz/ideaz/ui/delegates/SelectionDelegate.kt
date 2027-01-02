package com.hereliesaz.ideaz.ui.delegates

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where the user marked the preview: centre and radius in px of the selection layer. [held] is true
 * once the press outlasted a tap and the dot grew into a circle; [radiusDp] is that circle's radius.
 */
data class SelectionMark(val x: Float, val y: Float, val radius: Float, val radiusDp: Float, val held: Boolean)

/**
 * Owns "select mode": the state of the tap-an-element gesture that starts the
 * visual edit loop.
 *
 * This replaces the former `OverlayDelegate`, which drove a
 * `TYPE_APPLICATION_OVERLAY` window, a foreground service, a persistent
 * notification, and a MediaProjection screenshot pipeline. None of that was ever
 * needed: the element being tapped lives in *this app's own WebView*, so the
 * gesture is an in-app Compose layer and requires no permissions at all.
 *
 * Three concrete bugs died with that machinery:
 *  - Select mode was gated on `SYSTEM_ALERT_WINDOW`, and the permission bounce
 *    returned *before* setting the mode flag, so the first tap always no-opped.
 *  - Selecting an element set the flag directly instead of going through the
 *    toggle, so the service that painted a device-wide dim scrim was never
 *    stopped and the scrim outlived the app.
 *  - Screen capture was gated to Android-target projects, which are not
 *    selectable, so the whole capture path was dormant code carrying a
 *    dangerous permission.
 */
class SelectionDelegate(
    private val onLog: (String) -> Unit,
) {

    private val _isSelectMode = MutableStateFlow(false)

    /** True while the user is picking an element in the preview. */
    val isSelectMode = _isSelectMode.asStateFlow()

    private val _isContextualChatVisible = MutableStateFlow(false)

    /** True while the prompt panel for a tapped element is on screen. */
    val isContextualChatVisible = _isContextualChatVisible.asStateFlow()

    private val _mark = MutableStateFlow<SelectionMark?>(null)

    /** The latest tap or held circle, kept on screen while its prompt panel is open. */
    val mark = _mark.asStateFlow()

    /** Record (or, with null, erase) the user's mark. Call before asking for the element under it. */
    fun setMark(mark: SelectionMark?) {
        _mark.value = mark
    }

    /**
     * The element the user tapped, as the bridge reported it. Prefixed onto the
     * next prompt so the model knows what is being talked about. See
     * `AiRepoContext.systemPreamble` for how the model is told to read it.
     */
    var pendingContextInfo: String? = null
        private set

    /** Enter or leave select mode. No permissions, no services, no side effects. */
    fun toggleSelectMode(enable: Boolean) {
        _isSelectMode.value = enable
        if (enable) _mark.value = null
    }

    /**
     * Called when the WebView bridge delivers context for a tapped element.
     * Shows the prompt panel with that element attached.
     */
    fun onWebElementContext(json: String) {
        val circle = _mark.value?.takeIf { it.held }
        pendingContextInfo = if (circle == null) json else
            "$json\nThe user drew a circle of radius ${circle.radiusDp.toInt()} CSS px centred on a point on this element. " +
                "They may mean anything inside or very near it."
        _isSelectMode.value = false
        _isContextualChatVisible.value = true
    }

    /** The user tapped but the bridge could not identify an element. */
    fun onSelectionMissed() {
        _isSelectMode.value = false
        _mark.value = null
        onLog("[IDE] Nothing selectable at that point. Try tapping directly on an element.\n")
    }

    /** Dismiss the prompt panel without sending anything. */
    fun dismissContextualChat() {
        _isContextualChatVisible.value = false
        pendingContextInfo = null
        _mark.value = null
    }

    /** Clear context when the project changes, so it can't leak across projects. */
    fun clearContext() {
        pendingContextInfo = null
        _isContextualChatVisible.value = false
        _isSelectMode.value = false
        _mark.value = null
    }
}
