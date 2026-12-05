package app.ottermsg.core.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.Dimens

/** One preview tile: a decoded thumbnail, else a photo or (when [file]) a document icon. */
@Immutable
class MediaPreview(val key: Long, val image: ImageBitmap?, val file: Boolean = false)

/**
 * D149: «Медиа, файлы и ссылки» and the count N with up to 4 newest previews (contact profile, group info). Stateless: the caller
 * loads the previews. One target (tiles are decorative).
 */
@Composable
fun MediaSummaryCard(title: String, count: Int, previews: List<MediaPreview>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(Dimens.cardRadius), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.clickable(role = Role.Button, onClick = onClick).padding(Dimens.s16),
            verticalArrangement = Arrangement.spacedBy(Dimens.s12),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = Dimens.icon), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                // M18 F11: the count is trailing text, like the «Места» row below
                Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(Dimens.s4))
                TrailingChevron()
            }
            if (previews.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(Dimens.s8)) {
                for (i in 0 until PREVIEWS) {
                    val p = previews.getOrNull(i)
                    if (p == null) Spacer(Modifier.weight(1f)) else PreviewTile(p, Modifier.weight(1f))
                }
            }
        }
    }
}

private const val PREVIEWS = 4

@Composable
private fun PreviewTile(p: MediaPreview, modifier: Modifier) {
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        if (p.image != null) Image(p.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(if (p.file) Icons.Outlined.Description else Icons.Outlined.Image, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
