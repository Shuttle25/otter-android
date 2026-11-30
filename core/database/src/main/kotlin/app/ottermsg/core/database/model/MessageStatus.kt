package app.ottermsg.core.database.model

object MessageStatus { const val PENDING = 0; const val SENT = 1; const val DELIVERED = 2; const val READ = 3; const val FAILED = 4 }

object MessageKind { const val TEXT = 0; const val SYSTEM_UNDECRYPTABLE = 1; const val SYSTEM_GROUP = 2; const val PHOTO = 3; const val SYSTEM_RESET = 4
    /** A verified announcement (D66): body = text in the phone's language, system_data = Announcement bytes. */
    const val NEWS = 5
    /** A local call line in a 1:1 chat (D80): messages.call_outcome / call_duration_s; never sent, never receipted. */
    const val CALL = 6
    /** M9.2 (D104): a member was removed; system_data = "revoked" | "duplicate_invite". Local only, never sent. */
    const val SYSTEM_MEMBER = 7
    /** M9.3 (D111): a contact's account was re-keyed (lost phone); sender = the new account. Local only, never sent. */
    const val SYSTEM_KEY_CHANGED = 8
    /** M11 (D140): a location pin or the start of a live share; body = fallback text, system_data = Location bytes. */
    const val LOCATION = 9
    /** D147: a file in 1-11 parts; system_data = FileShare without part keys. */
    const val FILE = 10
    /** M15 (D161): a shared pin/unpin line; sender = actor, system_data = PinMessage bytes. Local, silent. */
    const val SYSTEM_PIN = 11 }

/** attachments.state (D48). */
object AttachmentState {
    const val UPLOADING = 0     // outgoing, chunks not all on the node
    const val UPLOADED = 1      // outgoing, done
    const val UPLOAD_FAILED = 2 // outgoing, quota/invalid; message FAILED
    const val REMOTE = 3        // incoming, not downloaded (manual, or waiting for Wi-Fi)
    const val QUEUED = 4        // incoming, download wanted
    const val DOWNLOADED = 5
    const val FAILED = 6        // incoming, gave up after 3 digest/IO failures; tap retries
    const val GONE = 7          // incoming, the node no longer has it: «Фото недоступно»
    const val NOT_IN_BACKUP = 8 // restored from a backup: thumbnail only (D55)
    const val UPLOAD_QUOTA = 9  // like UPLOAD_FAILED, refused with STATUS_QUOTA (too many undelivered files, D147)

    /** UPLOAD_FAILED or UPLOAD_QUOTA: the message is FAILED, «Повторить» re-signs and uploads again. */
    fun uploadFailed(state: Int) = state == UPLOAD_FAILED || state == UPLOAD_QUOTA
}

/**
 * D148: a part this many backoffs deep (offline, node unreachable) no longer counts as moving, so the transfer service
 * lets the lease go; a chunk that goes through resets its attempts and it counts again.
 */
object TransferStall { const val ATTEMPTS = 3 }
