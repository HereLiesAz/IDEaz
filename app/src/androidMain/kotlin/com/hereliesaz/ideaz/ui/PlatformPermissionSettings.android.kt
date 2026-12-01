package com.hereliesaz.ideaz.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hereliesaz.aznavrail.AzButton
import com.hereliesaz.aznavrail.model.AzButtonShape
import com.hereliesaz.ideaz.BuildConfig
import com.hereliesaz.ideaz.ai.bridge.ExternalAiWindowHost
import com.hereliesaz.ideaz.ai.bridge.ExternalAiWindowMode
import com.hereliesaz.ideaz.ai.bridge.GeminiAppBridgeAdapter

private const val TAG = "SettingsScreen"

/**
 * The Permissions block of Settings: the installed-Gemini bridge's overlay and
 * accessibility rows (GitHub builds) and the notification permission. Re-reads each
 * grant when the app resumes, since all of them are changed in system settings.
 */
@Composable
actual fun PlatformPermissionSettings() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var externalAiWindowMode by remember {
        mutableStateOf(ExternalAiWindowHost.preferredMode(context))
    }

    var refreshTrigger by remember { mutableStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { isGranted ->
            Log.d(TAG, "Notification permission granted: $isGranted")
            refreshTrigger++
        }
    )

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = {
            Log.d(TAG, "Returned from overlay settings")
            refreshTrigger++
        }
    )

    val accessibilitySettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = {
            Log.d(TAG, "Returned from accessibility settings")
            refreshTrigger++
        }
    )

    val appInfoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = {
            Log.d(TAG, "Returned from app info")
            refreshTrigger++
        }
    )

    var showAccessibilityConsent by remember { mutableStateOf(false) }
    if (showAccessibilityConsent) {
        AlertDialog(
            onDismissRequest = { showAccessibilityConsent = false },
            title = { Text("Allow IDEaz to read the Gemini app?") },
            text = {
                Text(
                    "IDEaz's accessibility service reads only the Gemini app's windows, and only while an IDEaz prompt " +
                        "is in flight. To hand the prompt over and bring the answer back it uses the clipboard: it places " +
                        "your prompt on the clipboard (other apps can read the clipboard) and reads the copied response from it. " +
                        "Do not copy secrets while an IDEaz prompt is running. You can turn this off at any time in Android's " +
                        "Accessibility settings. Continue to those settings?"
                )
            },
            confirmButton = {
                AzButton(
                    onClick = {
                        showAccessibilityConsent = false
                        accessibilitySettingsLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    text = "Continue",
                    shape = AzButtonShape.RECTANGLE,
                )
            },
            dismissButton = {
                AzButton(onClick = { showAccessibilityConsent = false }, text = "Cancel", shape = AzButtonShape.NONE)
            }
        )
    }

    Column {
        Text("Permissions", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Spacer(modifier = Modifier.height(8.dp))

        val hasNotify by remember(refreshTrigger) {
            mutableStateOf(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED else true)
        }

        if (BuildConfig.EXTERNAL_AI_AUTOMATION) {
            Text(
                "The GitHub APK can use an installed Gemini app. Android may label its " +
                    "accessibility setting \"Restricted\" for a sideloaded app; if so, open " +
                    "App Info, tap ⋮, then choose \"Allow restricted settings\".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            AzButton(
                onClick = {
                    appInfoLauncher.launch(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                },
                text = "Open App Info",
                shape = AzButtonShape.RECTANGLE,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(16.dp))

            val hasOverlay by remember(refreshTrigger) {
                mutableStateOf(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.canDrawOverlays(context) else true)
            }
            val hasAccessibility by remember(refreshTrigger) {
                mutableStateOf(GeminiAppBridgeAdapter.isAccessibilityServiceEnabled(context))
            }

            ExternalAiWindowModeDropdown(
                selectedMode = externalAiWindowMode,
                onModeSelected = { mode ->
                    externalAiWindowMode = mode
                    ExternalAiWindowHost.setPreferredMode(context, mode)
                }
            )
            Spacer(modifier = Modifier.height(8.dp))

            PermissionCheckRow(
                name = "Draw Over Other Apps",
                description = "Used only by IDEaz frame and Compact frame modes to draw non-touchable IDEaz chrome around the live Gemini app.",
                granted = hasOverlay,
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        overlayPermissionLauncher.launch(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                }
            )

            PermissionCheckRow(
                name = "External AI Accessibility",
                description = "Reads only supported Gemini app windows while an IDEaz prompt is in flight, so IDEaz can submit the prompt and capture the completed response.",
                granted = hasAccessibility,
                onClick = { showAccessibilityConsent = true }
            )
        }

        PermissionCheckRow(
            name = "Post Notifications",
            description = "Shows build, download and long-running task progress outside the app.",
            granted = hasNotify,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        )

    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExternalAiWindowModeDropdown(
    selectedMode: ExternalAiWindowMode,
    onModeSelected: (ExternalAiWindowMode) -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = isExpanded,
        onExpandedChange = { isExpanded = it }
    ) {
        TextField(
            value = selectedMode.displayName,
            onValueChange = {},
            readOnly = true,
            label = { Text("External AI window") },
            supportingText = { Text("GitHub APK only") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isExpanded) },
            colors = ExposedDropdownMenuDefaults.textFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )

        ExposedDropdownMenu(
            expanded = isExpanded,
            onDismissRequest = { isExpanded = false }
        ) {
            ExternalAiWindowMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.displayName) },
                    onClick = {
                        onModeSelected(mode)
                        isExpanded = false
                    }
                )
            }
        }
    }
}
