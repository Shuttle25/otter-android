package app.ottermsg.feature.settings

import android.net.Uri
import app.ottermsg.core.data.account.ProfileError
import app.ottermsg.core.data.media.PhotoEdit
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class FakeProfileStore(name: String) : ProfileStore {
    override val profile = MutableStateFlow<ProfileInfo?>(ProfileInfo(ByteArray(16) { 1 }, "mama", name))
    override val pending = MutableStateFlow(false)
    var saved: String? = null
    override suspend fun setDisplayName(name: String): Result<Unit> {
        val n = name.trim()
        if (n.isEmpty()) return Result.failure(ProfileError.Empty)
        saved = n
        profile.value = profile.value!!.copy(displayName = n)
        pending.value = true
        return Result.success(Unit)
    }

    // D162: profile photo
    override val photo = MutableStateFlow<ByteArray?>(null)
    var picked: File? = null
    var cameraFile: File = File("camera.jpg")
    val discarded = mutableListOf<File>()
    var setPhotoResult = true
    val setPhotoCalls = mutableListOf<Pair<File, PhotoEdit>>()
    var removed = 0
    override suspend fun importPicked(uri: Uri): File? = picked
    override fun newCameraFile(): File = cameraFile
    override fun discard(file: File) { discarded += file; file.delete() }
    override suspend fun setPhoto(file: File, edit: PhotoEdit): Boolean {
        setPhotoCalls += file to edit
        if (setPhotoResult) photo.value = byteArrayOf(1)
        return setPhotoResult
    }
    override suspend fun removePhoto() { removed++; photo.value = null }
}
