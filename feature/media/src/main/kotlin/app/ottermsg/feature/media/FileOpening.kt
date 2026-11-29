package app.ottermsg.feature.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.mimeFor
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.ui.theme.OtterTheme

/** D147: what a tap on a file does — the same in the chat bubble and in the media tabs. */
enum class FileTap { OPEN, DOWNLOAD, CANCEL, RETRY, NONE }

fun fileTap(state: FileState?): FileTap = when (state) {
    FileState.READY -> FileTap.OPEN
    FileState.REMOTE -> FileTap.DOWNLOAD
    FileState.MOVING -> FileTap.CANCEL
    FileState.FAILED -> FileTap.RETRY
    else -> FileTap.NONE
}

fun fileKindIcon(k: FileKind): ImageVector = when (k) {
    FileKind.PDF -> Icons.Outlined.PictureAsPdf
    FileKind.DOCUMENT -> Icons.Outlined.Description
    FileKind.TABLE -> Icons.Outlined.TableChart
    FileKind.ARCHIVE -> Icons.Outlined.FolderZip
    FileKind.AUDIO -> Icons.Outlined.AudioFile
    FileKind.VIDEO -> Icons.Outlined.VideoFile
    FileKind.APP -> Icons.Outlined.Android
    FileKind.IMAGE -> Icons.Outlined.Image
    FileKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

/**
 * «Открыть в…» for a stored file's [uri]: the type always comes from the sanitized [name], never from the sender's mime
 * (D147). False when no app can open it.
 */
fun viewFile(context: Context, uri: Uri, name: String, chooserTitle: String): Boolean {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, FileNames.mimeFor(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return context.packageManager.queryIntentActivities(view, 0).isNotEmpty() &&
        runCatching { context.startActivity(Intent.createChooser(view, chooserTitle)) }.isSuccess
}

/** D149: a link from the Links tab as a URI to open, only for `http`/`https` (never `intent:`, `javascript:`, `file:` …). */
fun browsableUri(url: String): Uri? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    return uri.takeIf { it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrEmpty() }
}

/**
 * D147 (mockup 8 B): before opening a received file that can install an app or change the phone (`.apk`, `.exe`, …).
 * Names the [sender]; Otter's own updates come only through «Новости Выдры».
 */
@Composable
fun RiskyFileDialog(sender: String, onOpen: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = OtterTheme.extraColors.warning) },
        title = { Text(stringResource(R.string.media_risky_title)) },
        text = { Text(stringResource(R.string.media_risky_text, sender)) },
        confirmButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.media_risky_open)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.profile_cancel)) } },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}
