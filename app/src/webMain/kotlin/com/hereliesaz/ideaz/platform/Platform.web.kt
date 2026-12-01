package com.hereliesaz.ideaz.platform

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

actual object Platform {
    actual val isDebugBuild: Boolean get() = false

    actual fun logDebug(tag: String, message: String) { println("D/$tag: $message") }

    actual fun logWarn(tag: String, message: String, error: Throwable?) {
        println("W/$tag: $message${error?.let { " ($it)" } ?: ""}")
    }

    @OptIn(ExperimentalEncodingApi::class)
    actual fun base64Encode(bytes: ByteArray): String = Base64.encode(bytes)
}
