package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.io.File

@Composable
actual fun PreviewHost(
    url: String,
    projectDir: File?,
    reloadTrigger: Long,
    hardReloadTrigger: Long,
    selectMode: Boolean,
    onElementContext: (String) -> Unit,
    modifier: Modifier,
) {
    Box(modifier) { Text("Preview: $url") }
}
