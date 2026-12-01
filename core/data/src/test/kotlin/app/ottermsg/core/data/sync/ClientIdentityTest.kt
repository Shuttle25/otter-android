package app.ottermsg.core.data.sync

import app.ottermsg.proto.v1.ClientKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ClientIdentityTest {
    @Test fun dalvikVmIsAPhone() {
        assertEquals(ClientKind.PHONE, RuntimeClientIdentity { if (it == "java.vm.name") "Dalvik" else null }.kind())
    }

    @Test fun anyOtherVmIsADesktop() {
        assertEquals(ClientKind.DESKTOP, RuntimeClientIdentity { if (it == "java.vm.name") "OpenJDK 64-Bit Server VM" else null }.kind())
        assertEquals(ClientKind.DESKTOP, RuntimeClientIdentity { null }.kind())
    }
}
