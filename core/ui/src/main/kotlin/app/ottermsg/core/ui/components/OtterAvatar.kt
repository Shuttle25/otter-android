package app.ottermsg.core.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import app.ottermsg.core.ui.R
import app.ottermsg.core.ui.theme.Dimens
import app.ottermsg.core.ui.theme.OtterTheme

/** Background of the family-group art circle: the launcher mint (#DCF1E3) in both themes. */
private val FamilyCircle = Color(0xFFDCF1E3)

/**
 * Avatar (D34). [family] groups show the Otter family art fitted inside a mint circle (never cropped);
 * [news] (the «Новости Выдры» chat, D64) shows the app-icon otter, full-bleed inside the circle;
 * a person with a profile photo (D162: [seed] = their user id, found in [LocalAvatarPhotos]) shows the photo cropped to the
 * circle; everyone else gets coloured initials whose colour comes from [seed] (user id / group id), so it survives renames.
 * Decorative: the surrounding row already names the person or group (guide §12).
 */
@Composable
fun OtterAvatar(name: String, seed: ByteArray, size: Dp = Dimens.avatarList, modifier: Modifier = Modifier, family: Boolean = false,
    news: Boolean = false) {
    if (news) {
        Image(painterResource(R.drawable.otter_news_avatar), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape).clearAndSetSemantics {})
        return
    }
    if (family) {
        Box(modifier.size(size).clip(CircleShape).background(FamilyCircle).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.otter_family_avatar), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(size * 0.06f))
        }
        return
    }
    LocalAvatarPhotos.current.small(seed)?.let { photo ->
        Image(photo, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape).testTag(AVATAR_PHOTO_TAG).clearAndSetSemantics {})
        return
    }
    val c = AvatarPalette.colorsFor(seed, OtterTheme.extraColors.dark)
    Box(
        modifier.size(size).background(Color(c.background), CircleShape).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        // D160: sized from the circle in dp, so the initials never outgrow it at a large font setting; the line height
        // comes from the font itself (not labelLarge's 20 sp) so it does not grow either.
        Text(initials(name), color = Color(c.text), style = MaterialTheme.typography.labelLarge.copy(lineHeight = TextUnit.Unspecified),
            fontSize = with(LocalDensity.current) { (size * 0.38f).toSp() }, modifier = Modifier.testTag(AVATAR_INITIALS_TAG))
    }
}

/** Test tag of the initials text. */
const val AVATAR_INITIALS_TAG = "avatar_initials"

/** Test tag of a profile photo drawn instead of the initials (D162). */
const val AVATAR_PHOTO_TAG = "avatar_photo"

fun initials(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
