package app.ottermsg.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.ottermsg.core.database.entity.SignalKvEntity
import kotlinx.coroutines.runBlocking

/**
 * DSK1: desktop side of the phone's SignalKvDao (src/android/kotlin), same blocking API for libsignal store callbacks.
 * Room allows blocking DAO functions only when it targets Android, so on desktop the queries are suspend and the
 * public calls block on them. Caveat: a blocking call made inside OtterDatabase.tx { } runs outside that transaction's
 * connection and would wait for it, so none may be made there on desktop; registration uses the suspend putAll.
 */
@Dao abstract class SignalKvDao {
    @Query("SELECT v FROM signal_kv WHERE table_id = :t AND k = :k") protected abstract suspend fun getAsync(t: Int, k: String): ByteArray?
    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun putAsync(e: SignalKvEntity)
    @Query("DELETE FROM signal_kv WHERE table_id = :t AND k = :k") protected abstract suspend fun deleteAsync(t: Int, k: String)
    @Query("SELECT k FROM signal_kv WHERE table_id = :t") protected abstract suspend fun keysAsync(t: Int): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun putAll(es: List<SignalKvEntity>)

    fun get(t: Int, k: String): ByteArray? = runBlocking { getAsync(t, k) }
    fun put(e: SignalKvEntity) = runBlocking { putAsync(e) }
    fun delete(t: Int, k: String) = runBlocking { deleteAsync(t, k) }
    fun keys(t: Int): List<String> = runBlocking { keysAsync(t) }
}
