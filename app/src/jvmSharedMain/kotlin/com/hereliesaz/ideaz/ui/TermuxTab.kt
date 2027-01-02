package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.hereliesaz.ideaz.blood.BloodAction
import com.hereliesaz.ideaz.blood.RETURN_FOLDER_KEY
import com.hereliesaz.ideaz.platform.edit

/** Termux output as it arrives, and a line to send: a command, or stdin while one runs. */
@Composable
internal fun TermuxTab(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val console = viewModel.termux ?: return
    val text by console.text.collectAsState()
    val running by console.running.collectAsState()
    var line by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    LaunchedEffect(text, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }

    fun send() {
        viewModel.submitToTermux(line)
        line = ""
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            SelectionContainer {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        val platform = LocalPlatform.current
        val pickFolder = rememberOpenDocumentTreeLauncher { uri ->
            // Opening the tree also persists the permission to read it.
            if (uri != null && platform.hooks.openExternalTree(uri) != null) {
                platform.prefs.edit { putString(RETURN_FOLDER_KEY, uri) }
            }
        }
        viewModel.bloodProjectDir()?.let { dir ->
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = console::setUpBlood, enabled = !running) { Text("setup") }
                TextButton(onClick = { pickFolder.launch(null) }) { Text("return folder") }
                BloodAction.entries.forEach { action ->
                    TextButton(onClick = { console.blood(action, dir) }, enabled = !running) { Text(action.verb) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = line,
                onValueChange = { line = it },
                placeholder = { Text(if (running) "Input" else "Command") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = ::send) { Text("Send") }
            if (running) TextButton(onClick = console::stop) { Text("Stop") }
        }
    }
}
