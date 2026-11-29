package app.ottermsg.core.ui.theme

import androidx.compose.ui.unit.dp

/** Guide §5. */
object Dimens {
    val s4 = 4.dp; val s8 = 8.dp; val s12 = 12.dp; val s16 = 16.dp; val s24 = 24.dp; val s32 = 32.dp
    val screenGutter = 16.dp; val messageListGutter = 12.dp
    val sameAuthorGap = 4.dp; val groupGap = 12.dp
    val minTouch = 48.dp; val icon = 24.dp
    val bubbleRadius = 20.dp; val cardRadius = 20.dp; val photoRadius = 16.dp; val inputRadius = 24.dp
    val avatarTopBar = 40.dp; val avatarList = 48.dp; val avatarProfile = 64.dp
    /** D149: the contact profile opened from a 1:1 chat's header (mockup 3). */
    val avatarContactProfile = 88.dp
    val settingsRowMin = 56.dp; val settingsRowWithCaptionMin = 72.dp
    val topBarHeight = 64.dp
    val bubbleMaxWidth = 480.dp; const val bubbleMaxFraction = 0.84f; const val bubbleMaxFractionLargeFont = 0.94f
    val photoPreviewMaxHeight = 320.dp
}
