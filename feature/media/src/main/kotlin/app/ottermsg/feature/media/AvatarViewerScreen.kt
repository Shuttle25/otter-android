package app.ottermsg.feature.media

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.avatar.AvatarRepository
import app.ottermsg.core.ui.theme.Dimens
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

const val AVATAR_VIEWER_TAG = "avatar_viewer"
const val AVATAR_VIEWER_IMAGE_TAG = "avatar_viewer_image"

/** D162: what the viewer shows; [missing] once it is known there is no photo (or it can't be decoded). */
data class AvatarViewerUi(val image: ImageBitmap? = null, val missing: Boolean = false)

/** D162: someone's (or my) profile photo, full size (640 px), loaded on demand. Route argument: the user id in hex. */
@HiltViewModel
class AvatarViewerViewModel @Inject constructor(repo: AvatarRepository, savedState: SavedStateHandle) : ViewModel() {
    private val _ui = MutableStateFlow(AvatarViewerUi())
    val ui: StateFlow<AvatarViewerUi> = _ui

    init {
        val id = MediaRoutes.userId(savedState.get<String>(MediaRoutes.ARG_USER))
        viewModelScope.launch {
            val image = id?.let { repo.jpeg(it) }?.let { jpeg ->
                withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull() }
            }
            _ui.value = AvatarViewerUi(image?.asImageBitmap(), missing = image == null)
        }
    }
}

@Composable
fun AvatarViewerRoute(onBack: () -> Unit, vm: AvatarViewerViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    // removed meanwhile (or never there): nothing to show
    LaunchedEffect(ui.missing) { if (ui.missing) onBack() }
    AvatarViewerScreen(ui.image, onBack)
}

/** Pinch zoom limits of the viewer. */
const val AVATAR_MIN_ZOOM = 1f
const val AVATAR_MAX_ZOOM = 4f

/**
 * D162 full-screen viewer: black, the photo fit, pinch to zoom 1–4× (pan while zoomed, double tap toggles), Back or
 * «Закрыть» closes. No save or share: it is someone's face.
 */
@Composable
fun AvatarViewerScreen(image: ImageBitmap?, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var scale by remember { mutableFloatStateOf(AVATAR_MIN_ZOOM) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag(AVATAR_VIEWER_TAG)) {
        if (image != null) Image(image, contentDescription = stringResource(R.string.profile_photo_cd), contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().testTag(AVATAR_VIEWER_IMAGE_TAG)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { scale = if (scale > AVATAR_MIN_ZOOM) AVATAR_MIN_ZOOM else 2.5f; offset = Offset.Zero })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(AVATAR_MIN_ZOOM, AVATAR_MAX_ZOOM)
                        val maxX = size.width * (scale - 1) / 2; val maxY = size.height * (scale - 1) / 2
                        offset = if (scale == AVATAR_MIN_ZOOM) Offset.Zero
                            else Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                    }
                }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(Dimens.s4)) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.avatar_viewer_close), tint = Color.White,
                modifier = Modifier.padding(2.dp))
        }
    }
}
