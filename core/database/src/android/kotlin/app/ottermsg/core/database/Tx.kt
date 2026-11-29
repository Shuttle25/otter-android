package app.ottermsg.core.database

import androidx.room.withTransaction

/** DSK1: one transaction API for shared code. On the phone it is Room's withTransaction, unchanged. */
suspend fun <R> OtterDatabase.tx(block: suspend () -> R): R = withTransaction(block)
