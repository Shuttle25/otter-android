package app.ottermsg.core.database

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection

/** DSK1: desktop side of [tx]. DAO calls inside [block] join this transaction (Room binds the connection to the coroutine). */
suspend fun <R> OtterDatabase.tx(block: suspend () -> R): R =
    useWriterConnection { it.immediateTransaction { block() } }
