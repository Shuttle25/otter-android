package app.ottermsg.core.data.sync

import app.ottermsg.proto.v1.ClientKind
import javax.inject.Inject

/** Which kind of client this engine runs in; sent at login (D165). */
fun interface ClientIdentity { fun kind(): ClientKind }

/**
 * ART reports `java.vm.name` = "Dalvik", so a phone is told from a desktop JVM without any Android import.
 * [property] reads a system property (injectable for tests).
 */
/** Injected by its concrete type: the @Inject constructor takes nothing, so no DI module (Hilt or the desktop's Dagger) binds it. */
class RuntimeClientIdentity(private val property: (String) -> String?) : ClientIdentity {
    @Inject constructor() : this(System::getProperty)

    override fun kind(): ClientKind =
        if (property("java.vm.name")?.contains("Dalvik") == true) ClientKind.PHONE else ClientKind.DESKTOP
}
