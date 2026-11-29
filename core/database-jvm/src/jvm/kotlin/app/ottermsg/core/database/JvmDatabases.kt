package app.ottermsg.core.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

/** DSK1: desktop builders. The encrypted file database comes in DSK2 (D154); this is for tests and the JVM proof. */
object JvmDatabases {
    fun inMemory(): OtterDatabase = Room.inMemoryDatabaseBuilder { OtterDatabase_Impl() }
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
}
