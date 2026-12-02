package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

@Composable
fun PromptPopup(
    onDismiss: () -> Unit,
    viewModel: MainViewModel,
) {
    val scope = rememberCoroutineScope()
    val attachments = rememberPromptAttachments()

    // Provider capability check for the chip's "Reference" mode.
    val defaultModelId = viewModel.settingsViewModel.getAiAssignment(
        SettingsViewModel.KEY_AI_ASSIGNMENT_CONTEXTLESS
    )
    val defaultModel = AiModels.findById(defaultModelId) ?: AiModels.GEMINI
    val providerSupportsImages = defaultModel.supportsImages

    Dialog(onDismissRequest = onDismiss) {
        Card {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Enter your prompt")
                Spacer(modifier = Modifier.height(8.dp))
                IdeTextBox(
                    hint = "Your prompt...",
                    canSubmit = { it.isNotBlank() || !attachments.isEmpty },
                    onSubmit = { text ->
                        if (text.isBlank() && attachments.isEmpty) return@IdeTextBox
                        scope.launch {
                            val appName = viewModel.settingsViewModel.getAppName()
                            val projectDir = if (appName != null) {
                                viewModel.settingsViewModel.getProjectPath(appName)
                            } else null
                            val resolved = if (!attachments.isEmpty && projectDir != null) {
                                attachments.resolve(projectDir)
                            } else {
                                ResolvedAttachments()
                            }

                            val annotated = buildString {
                                append(text)
                                if (resolved.annotationLines.isNotEmpty()) {
                                    if (isNotEmpty()) append("\n\n")
                                    append("Attached files:\n")
                                    append(resolved.annotationLines.joinToString("\n"))
                                }
                                if (resolved.warnings.isNotEmpty()) {
                                    if (isNotEmpty()) append("\n\n")
                                    append(resolved.warnings.joinToString("\n"))
                                }
                            }
                            viewModel.sendPrompt(annotated, resolved.referenceParts)
                            attachments.clear()
                            onDismiss()
                        }
                    },
                    submitButtonContent = {
                        Text("Submit")
                    }
                )
                attachments.Row(providerSupportsImages = providerSupportsImages, modifier = Modifier)
            }
        }
    }
}
