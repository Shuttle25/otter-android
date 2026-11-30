package app.ottermsg.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/** D160: a leading icon in a slot as wide as the list's avatars, so icon rows and avatar rows start text on one line. */
@Composable
fun LeadingSlot(size: Dp, tint: Color? = null, content: @Composable () -> Unit) {
    Box(Modifier.size(size).then(if (tint != null) Modifier.background(tint, CircleShape) else Modifier),
        contentAlignment = Alignment.Center) { content() }
}
