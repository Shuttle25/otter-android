package app.ottermsg.core.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.ottermsg.core.ui.theme.Dimens

/**
 * Pure placement used by [AnchoredMenu]; exposed for tests (D38).
 * Below the anchor (its top a gap under the anchor's bottom), aligned to the anchor's end or start, clamped to the
 * window; above the anchor when there is no room below (F5: «above first» put a mid-screen bubble's menu over the top
 * bar); at the bottom of the window, over the anchor, when neither fits.
 */
fun anchoredMenuOffset(anchor: IntRect, window: IntSize, popup: IntSize, alignEnd: Boolean, gapPx: Int): IntOffset {
    val maxX = (window.width - popup.width).coerceAtLeast(0)
    val x = (if (alignEnd) anchor.right - popup.width else anchor.left).coerceIn(0, maxX)
    val maxY = (window.height - popup.height).coerceAtLeast(0)
    val below = anchor.bottom + gapPx
    val above = anchor.top - gapPx - popup.height
    val y = when {
        below <= maxY -> below
        above >= 0 -> above
        else -> maxY
    }
    return IntOffset(x, y.coerceIn(0, maxY))
}

private class AnchorProvider(private val alignEndLtr: Boolean, private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        anchoredMenuOffset(anchorBounds, windowSize, popupContentSize,
            alignEnd = if (layoutDirection == LayoutDirection.Ltr) alignEndLtr else !alignEndLtr, gapPx = gapPx)
}

/**
 * One menu row. [icon] sits at the start (24 dp, like the attach menu); [destructive] tints icon and label `error`.
 * Without an icon the row looks as before (GroupInfo's member menu).
 */
data class MenuAction(val label: String, val icon: ImageVector? = null, val destructive: Boolean = false, val onClick: () -> Unit)

/** Test hook: the [ImageVector.name] of a menu row's icon (e.g. "Outlined.ContentCopy"). */
val MenuItemIcon = SemanticsPropertyKey<String>("MenuItemIcon")

/**
 * Place inside the composable it should anchor to (e.g. a Box hugging the bubble Surface): the Popup reads that
 * composable's window bounds live, so the menu follows the bubble if the list shifts while it is open.
 */
@Composable
fun AnchoredMenu(expanded: Boolean, alignEnd: Boolean, actions: List<MenuAction>, onDismiss: () -> Unit) {
    if (!expanded) return
    val gap = with(LocalDensity.current) { Dimens.s8.roundToPx() }
    Popup(
        popupPositionProvider = remember(alignEnd, gap) { AnchorProvider(alignEnd, gap) },
        onDismissRequest = onDismiss, properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(Dimens.s12), tonalElevation = 3.dp, shadowElevation = 3.dp,
            color = MaterialTheme.colorScheme.surface, modifier = Modifier.testTag("anchored_menu"),
        ) {
            Column(Modifier.width(IntrinsicSize.Max).widthIn(min = 160.dp).padding(vertical = Dimens.s4)) {
                actions.forEach { a ->
                    val color = if (a.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Dimens.minTouch).testTag("anchored_menu_item")
                            .clickable { onDismiss(); a.onClick() }.padding(horizontal = Dimens.s16),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // like the attach menu's DropdownMenuItem: 24 dp leading icon, 12 dp to the label
                        a.icon?.let { icon ->
                            Icon(icon, contentDescription = null,
                                tint = if (a.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(Dimens.s24).testTag("anchored_menu_icon").semantics { this[MenuItemIcon] = icon.name })
                            Spacer(Modifier.width(Dimens.s12))
                        }
                        Text(a.label, style = MaterialTheme.typography.bodyLarge, color = color)
                    }
                }
            }
        }
    }
}
