package app.ottermsg.feature.settings

import android.net.Uri
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.avatar.AvatarRepository
import app.ottermsg.core.data.avatar.AvatarRules
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.data.media.PhotoPrep
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.account.ProfileError
import app.ottermsg.core.data.di.ApplicationScope
import app.ottermsg.core.data.profile.ProfileRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** What the profile screens show about the account. */
data class ProfileInfo(val userId: ByteArray, val username: String, val displayName: String)

/** The profile screens' view of the account (a fake in ViewModel tests, so they need no Room). */
interface ProfileStore {
    val profile: StateFlow<ProfileInfo?>
    val pending: StateFlow<Boolean>
    /** Fails with [ProfileError] for an empty or too long name. */
    suspend fun setDisplayName(name: String): Result<Unit>

    /** D162: my profile photo (JPEG), or null. */
    val photo: StateFlow<ByteArray?>
    /** A picked image copied to a temp file at once (the URI grant may not last), or null if unreadable. */
    suspend fun importPicked(uri: Uri): File?
    /** A fresh temp file for the camera app. */
    fun newCameraFile(): File
    /** Deletes a temp file. */
    fun discard(file: File)
    /** Makes my photo from [file] with [edit] (see [makeAvatar]) and saves and sends it; false if it couldn't be made. */
    suspend fun setPhoto(file: File, edit: PhotoEdit): Boolean
    /** Removes my photo (initials for everyone after delivery). */
    suspend fun removePhoto()
}

/**
 * D162: my photo as a JPEG at [AvatarRules.EDGE] px: [prepare] (quality → JPEG) is tried at each of
 * [AvatarRules.QUALITIES] until the result passes [AvatarRules.valid]; null if none does or the photo can't be read.
 */
fun makeAvatar(prepare: (quality: Int) -> ByteArray): ByteArray? = try {
    AvatarRules.QUALITIES.split(',').map { it.trim().toInt() }.firstNotNullOfOrNull { q -> prepare(q).takeIf(AvatarRules::valid) }
} catch (_: Exception) { null } // PhotoPrep.Unreadable, I/O

@Singleton
class RealProfileStore @Inject constructor(
    accounts: AccountRepository, private val repo: ProfileRepository, @ApplicationScope scope: CoroutineScope,
    private val avatars: AvatarRepository, private val prep: PhotoPrep, private val photos: PhotoStore,
) : ProfileStore {
    override val profile: StateFlow<ProfileInfo?> = accounts.account
        .map { a -> a?.let { ProfileInfo(it.userId, it.username, it.displayName) } }
        .stateIn(scope, SharingStarted.Eagerly, accounts.account.value?.let { ProfileInfo(it.userId, it.username, it.displayName) })
    override val pending: StateFlow<Boolean> = repo.pending

    init { scope.launch { repo.refresh() } }

    override suspend fun setDisplayName(name: String) = repo.setDisplayName(name)

    override val photo: StateFlow<ByteArray?> = avatars.observeMine().stateIn(scope, SharingStarted.Eagerly, null)
    override suspend fun importPicked(uri: Uri): File? = photos.importPicked(uri)
    override fun newCameraFile(): File = photos.newCameraFile()
    override fun discard(file: File) = photos.discard(file)
    override suspend fun setPhoto(file: File, edit: PhotoEdit): Boolean = withContext(Dispatchers.IO) {
        val jpeg = makeAvatar { q -> prep.prepare(file, AvatarRules.EDGE, edit, q).jpeg } ?: return@withContext false
        avatars.setMine(jpeg)
    }
    override suspend fun removePhoto() = avatars.removeMine()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfileStoreModule {
    @Binds abstract fun bind(store: RealProfileStore): ProfileStore
}
