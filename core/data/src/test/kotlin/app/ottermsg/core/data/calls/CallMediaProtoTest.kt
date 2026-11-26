package app.ottermsg.core.data.calls

import app.ottermsg.proto.v1.CallMedia
import app.ottermsg.proto.v1.CallMessage
import com.google.protobuf.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallMediaProtoTest {
    @Test fun mediaIsField6AndRoundTrips() {
        assertEquals(6, CallMessage.MEDIA_FIELD_NUMBER)
        val m = CallMessage.newBuilder().setCallId(ByteString.copyFrom(ByteArray(16) { 7 }))
            .setMedia(CallMedia.newBuilder().setCameraOn(true).setPaused(false)).build()
        val back = CallMessage.parseFrom(m.toByteArray())
        assertEquals(CallMessage.KindCase.MEDIA, back.kindCase)
        assertTrue(back.media.cameraOn)
        assertFalse(back.media.paused)
    }
}
