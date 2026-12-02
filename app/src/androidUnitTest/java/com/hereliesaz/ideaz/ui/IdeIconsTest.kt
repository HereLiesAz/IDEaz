package com.hereliesaz.ideaz.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VpnKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the icon every button label in the app resolves to, so a new label can't silently get the fallback. */
class IdeIconsTest {
    private val expected = mapOf(
        "Add External Project" to Icons.Default.CreateNewFolder,
        "Azphalt store" to Icons.Default.Store,
        "Cancel" to Icons.Default.Close,
        "Clone" to Icons.Default.ContentCopy,
        "Close" to Icons.Default.Close,
        "Configure" to Icons.Default.Tune,
        "Create New Repository" to Icons.Default.CreateNewFolder,
        "Create" to Icons.Default.Add,
        "Delete" to Icons.Default.Delete,
        "Dismiss" to Icons.Default.Close,
        "Done" to Icons.Default.Check,
        "Export" to Icons.Default.Upload,
        "Export Projects" to Icons.Default.Upload,
        "Fetch" to Icons.Default.Sync,
        "Fork" to Icons.Default.ContentCopy,
        "Get Key" to Icons.Default.VpnKey,
        "Go to Settings" to Icons.Default.Settings,
        "Import" to Icons.Default.Download,
        "Import Projects" to Icons.Default.Download,
        "Inspect & install" to Icons.Default.Download,
        "Install" to Icons.Default.Download,
        "Keep current files" to Icons.Default.Check,
        "Keep project" to Icons.Default.Check,
        "Load Settings" to Icons.Default.FolderOpen,
        "New file" to Icons.Default.NoteAdd,
        "New project" to Icons.Default.CreateNewFolder,
        "Open" to Icons.Default.OpenInNew,
        "Open Settings" to Icons.Default.Settings,
        "Pull" to Icons.Default.CloudDownload,
        "Push" to Icons.Default.CloudUpload,
        "Regenerate CI Files" to Icons.Default.Autorenew,
        "Reinstall" to Icons.Default.Autorenew,
        "Reject" to Icons.Default.Block,
        "Remove" to Icons.Default.Delete,
        "Reset to Default" to Icons.Default.RestartAlt,
        "Restore anyway" to Icons.Default.Restore,
        "Retry" to Icons.Default.Refresh,
        "Save" to Icons.Default.Save,
        "Save Settings" to Icons.Default.Save,
        "Save relay" to Icons.Default.Save,
        "Search" to Icons.Default.Search,
        "Select Custom Keystore" to Icons.Default.VpnKey,
        "Send" to Icons.AutoMirrored.Filled.Send,
        "Stash" to Icons.Default.Archive,
        "Undo edit" to Icons.AutoMirrored.Filled.Undo,
        "Unstash" to Icons.Default.Unarchive,
        "Update to 1.2" to Icons.Default.Autorenew,
        "Approve & reload" to Icons.Default.Check,
        "Recheck files" to Icons.Default.Refresh,
        "Rename" to Icons.Default.Edit,
        "Switch anyway" to Icons.Default.SwapHoriz,
        "Continue" to Icons.AutoMirrored.Filled.ArrowForward,
        "Paste" to Icons.Default.ContentPaste,
        "Working…" to Icons.Default.HourglassTop,
        "Open App Info" to Icons.Default.Info,
    )

    @Test
    fun everyKnownLabelHasItsIcon() {
        expected.forEach { (label, icon) -> assertEquals(label, icon, ideIconFor(label)) }
    }

    @Test
    fun noKnownLabelFallsBack() {
        expected.keys.forEach { assertNotSame(it, IDE_FALLBACK_ICON, ideIconFor(it)) }
    }

    @Test
    fun onlyDestructiveLabelsAreError() {
        val destructive = setOf("Delete", "Remove", "Reject")
        expected.keys.forEach { assertEquals(it, it in destructive, ideIsDestructive(it)) }
        assertTrue(ideIsDestructive("delete"))
        assertFalse(ideIsDestructive("Cancel"))
    }
}
