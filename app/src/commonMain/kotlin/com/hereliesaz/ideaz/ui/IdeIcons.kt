package com.hereliesaz.ideaz.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Every button in the app is an icon; its label is the accessibility description and the tooltip, never
 * visible text. This is the one place that says which icon a label gets.
 *
 * Rules are checked top to bottom against the lower-cased label; the first whose [IconRule.words] occurs
 * in it wins, so an earlier, more specific rule ("save settings" -> Save) beats a later, broader one
 * ("settings" -> Settings). A label that matches nothing gets [IDE_FALLBACK_ICON]; `IdeIconsTest` pins
 * every label the app uses so that a new button cannot silently land there.
 */
internal fun ideIconFor(label: String): ImageVector {
    val l = label.lowercase()
    return IDE_ICON_RULES.firstOrNull { rule -> rule.words.any { it in l } }?.icon ?: IDE_FALLBACK_ICON
}

/** True for labels that destroy or discard something: drawn in the error colour. */
internal fun ideIsDestructive(label: String): Boolean {
    val l = label.lowercase()
    return IDE_DESTRUCTIVE_WORDS.any { it in l }
}

internal val IDE_FALLBACK_ICON: ImageVector = Icons.Default.MoreHoriz

private class IconRule(val icon: ImageVector, vararg val words: String)

private val IDE_DESTRUCTIVE_WORDS = listOf("delete", "remove", "reject", "discard")

private val IDE_ICON_RULES: List<IconRule> = listOf(
    IconRule(Icons.Default.Save, "save"),
    IconRule(Icons.AutoMirrored.Filled.Send, "send"),
    IconRule(Icons.Default.Search, "search"),
    IconRule(Icons.AutoMirrored.Filled.Undo, "undo"),
    IconRule(Icons.Default.Unarchive, "unstash"),
    IconRule(Icons.Default.Archive, "stash"),
    IconRule(Icons.Default.CloudUpload, "push"),
    IconRule(Icons.Default.CloudDownload, "pull"),
    IconRule(Icons.Default.Sync, "fetch"),
    IconRule(Icons.Default.ContentCopy, "clone", "fork"),
    IconRule(Icons.Default.Check, "commit", "keep", "confirm", "done", "approve"),
    IconRule(Icons.Default.Tune, "configure"),
    IconRule(Icons.Default.Delete, "delete", "remove"),
    IconRule(Icons.Default.Block, "reject"),
    IconRule(Icons.Default.Close, "cancel", "dismiss", "close"),
    IconRule(Icons.Default.Restore, "restore"),
    IconRule(Icons.Default.RestartAlt, "reset"),
    IconRule(Icons.Default.Autorenew, "regenerate", "reinstall", "update"),
    IconRule(Icons.Default.Refresh, "retry", "reload", "recheck"),
    IconRule(Icons.Default.Upload, "export"),
    IconRule(Icons.Default.Download, "import", "install"),
    IconRule(Icons.Default.FolderOpen, "load"),
    IconRule(Icons.Default.VpnKey, "key"),
    IconRule(Icons.Default.Settings, "settings"),
    IconRule(Icons.Default.NoteAdd, "new file"),
    IconRule(Icons.Default.CreateNewFolder, "new project", "external project", "new repository"),
    IconRule(Icons.Default.Add, "create", "add", "new"),
    IconRule(Icons.Default.Edit, "rename"),
    IconRule(Icons.Default.SwapHoriz, "switch"),
    IconRule(Icons.AutoMirrored.Filled.ArrowForward, "continue"),
    IconRule(Icons.Default.ContentPaste, "paste"),
    IconRule(Icons.Default.HourglassTop, "working"),
    IconRule(Icons.Default.Info, "info"),
    IconRule(Icons.Default.Store, "store"),
    IconRule(Icons.Default.RocketLaunch, "deploy"),
    IconRule(Icons.Default.Bolt, "free"),
    IconRule(Icons.Default.Star, "favourite", "favorite"),
    IconRule(Icons.Default.Share, "share"),
    IconRule(Icons.Default.OpenInNew, "open", "go to"),
    IconRule(Icons.Default.Chat, "chat"),
    IconRule(Icons.Default.Description, "files", "file"),
    IconRule(Icons.Default.Folder, "project"),
)
