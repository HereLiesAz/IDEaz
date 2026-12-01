package com.hereliesaz.ideaz.platform

/**
 * The small set of things shared code needs that differ per target.
 *
 * Deliberately tiny. Every entry here is a place the codebase used to reach
 * straight for an Android API from logic that has nothing to do with Android -
 * `android.util.Log` inside an HTTP adapter, `android.util.Base64` inside a
 * message encoder, `BuildConfig.DEBUG` inside an API client. Those calls are
 * what pinned otherwise portable code to one platform.
 */
expect object Platform {
    /** True in a debug build. Gates verbose HTTP logging, nothing else. */
    val isDebugBuild: Boolean

    fun logDebug(tag: String, message: String)
    fun logWarn(tag: String, message: String, error: Throwable? = null)
    fun logError(tag: String, message: String, error: Throwable? = null)

    /** The installed-Gemini bridge is compiled in (GitHub Android builds only). */
    val externalAiAutomation: Boolean

    /** The build's version code. Versions the preview runtime's URLs so an upgrade is a cache miss. */
    val versionCode: Int

    /** Base64, no line wrapping. */
    fun base64Encode(bytes: ByteArray): String
}
