package app.ottermsg.feature.settings

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.account.ProfileError
import app.ottermsg.core.data.media.PhotoEdit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

enum class EditNameError { Empty, TooLong }

const val MAX_NAME = 64

data class EditNameState(val text: String, val original: String, val error: EditNameError?, val saving: Boolean = false) {
    private val trimmed get() = text.trim()
    /** Code points, as the node counts them. */
    val counter: String get() = "${trimmed.codePointCount(0, trimmed.length)} / $MAX_NAME"
    val canSave: Boolean get() = error == null && !saving && trimmed != original
}

/** D162: what happened to a new profile photo («Фото обновлено» / «Не удалось сохранить фото»). */
enum class PhotoResult { Saved, Failed }

@HiltViewModel
class ProfileViewModel @Inject constructor(private val store: ProfileStore, private val savedState: SavedStateHandle) : ViewModel() {
    val profile = store.profile
    val pending = store.pending

    /** D162: a profile photo is set. */
    val hasPhoto: StateFlow<Boolean> = store.photo.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, store.photo.value != null)
    /** The picked or taken photo (a temp file) open in the round editor; kept in the saved state like the chat's. */
    val editing: StateFlow<String?> = savedState.getStateFlow(KEY_EDITING, null)
    private val _results = MutableSharedFlow<PhotoResult>(extraBufferCapacity = 4)
    val results: SharedFlow<PhotoResult> = _results
    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving

    fun onPicked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val f = store.importPicked(uri)
            if (f == null) _results.tryEmit(PhotoResult.Failed) else savedState[KEY_EDITING] = f.path
        }
    }

    /** A file for the camera app; remembered so the result survives process death. */
    fun newCameraFile(): File = store.newCameraFile().also { savedState[KEY_CAMERA] = it.path }

    fun onCameraResult(taken: Boolean) {
        val p = savedState.get<String>(KEY_CAMERA) ?: return
        savedState[KEY_CAMERA] = null
        if (taken && File(p).length() > 0) savedState[KEY_EDITING] = p else store.discard(File(p))
    }

    /** «Отмена» in the editor (or an unreadable file): the temp file goes. */
    fun cancelEdit(unreadable: Boolean = false) {
        editing.value?.let { store.discard(File(it)) }
        savedState[KEY_EDITING] = null
        if (unreadable) _results.tryEmit(PhotoResult.Failed)
    }

    /** «Готово»: made at 640 px (85 → 75 → 65 until it fits), saved and sent; the temp file is deleted afterwards. */
    fun save(edit: PhotoEdit) {
        val p = editing.value ?: return
        if (_saving.value) return
        _saving.value = true
        savedState[KEY_EDITING] = null
        viewModelScope.launch {
            try {
                _results.tryEmit(if (store.setPhoto(File(p), edit)) PhotoResult.Saved else PhotoResult.Failed)
            } finally {
                store.discard(File(p))
                _saving.value = false
            }
        }
    }

    /** «Удалить фото», after the confirmation. */
    fun removePhoto() { viewModelScope.launch { store.removePhoto() } }

    companion object {
        private const val KEY_EDITING = "profile_photo_editing"
        private const val KEY_CAMERA = "profile_photo_camera"
    }
}

@HiltViewModel
class EditNameViewModel @Inject constructor(private val store: ProfileStore) : ViewModel() {
    private val original = store.profile.value?.displayName.orEmpty()
    private val _state = MutableStateFlow(EditNameState(original, original, null))
    val state: StateFlow<EditNameState> = _state

    fun onText(t: String) { _state.value = _state.value.copy(text = t, error = validate(t)) }

    /** Saves and calls [onDone] (back to Profile); does nothing when unchanged or invalid. */
    fun save(onDone: () -> Unit) {
        val s = _state.value
        if (!s.canSave) return
        _state.value = s.copy(saving = true)
        viewModelScope.launch {
            store.setDisplayName(s.text).fold(
                onSuccess = { onDone() },
                onFailure = { e ->
                    _state.value = _state.value.copy(saving = false,
                        error = if (e == ProfileError.TooLong) EditNameError.TooLong else EditNameError.Empty)
                })
        }
    }

    private fun validate(t: String): EditNameError? {
        val n = t.trim()
        return when {
            n.isEmpty() -> EditNameError.Empty
            n.codePointCount(0, n.length) > MAX_NAME -> EditNameError.TooLong
            else -> null
        }
    }
}
