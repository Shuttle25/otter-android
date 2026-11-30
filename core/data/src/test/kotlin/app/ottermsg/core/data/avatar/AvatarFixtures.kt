package app.ottermsg.core.data.avatar

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.eventually
import com.google.protobuf.ByteString
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.ProfileUpdate

/** D162 test helpers: hand-made JPEG headers (the engine only reads the header) and the three-contact setup. */
object AvatarFixtures {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** SOI, a comment segment with [tag] (makes photos differ) and [pad] filler bytes, a SOF0 of [w] x [h], EOI. */
    fun jpeg(w: Int = 640, h: Int = 640, tag: String = "otter", pad: Int = 0): ByteArray {
        val com = tag.toByteArray() + ByteArray(pad)
        require(com.size + 2 <= 0xFFFF)
        return bytes(0xFF, 0xD8, 0xFF, 0xFE, (com.size + 2) shr 8, (com.size + 2) and 0xFF) + com +
            bytes(0xFF, 0xC0, 0x00, 0x11, 0x08, h shr 8, h and 0xFF, w shr 8, w and 0xFF, 0x03,
                0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01) + bytes(0xFF, 0xD9)
    }

    /** A valid header followed by [size] bytes of scan data (oversized payloads). */
    fun big(size: Int): ByteArray = jpeg() + ByteArray(size)

    val PNG = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 0x49, 0x48, 0x44, 0x52)

    fun update(version: Long, jpeg: ByteArray? = null, removed: Boolean = false, gid: ByteArray? = null): ProfileUpdate =
        ProfileUpdate.newBuilder().setVersion(version).setRemoved(removed)
            .apply { if (jpeg != null) setAvatarJpeg(ByteString.copyFrom(jpeg)) }
            .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(ByteString.copyFrom(gid))) }.build()

    suspend fun TestGraph.profileItems() = db.outboxDao().all().filter { Content.parseFrom(it.contentBytes).bodyCase == Content.BodyCase.PROFILE }

    /** A invites B and C; B and C look each other up by id (M9.5), so all three are contacts of each other, no chats. */
    suspend fun threeContacts(node: FakeNode, a: TestGraph, b: TestGraph, c: TestGraph) {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.online()
        c.register(a.invites.create().link, "Вера", "vera").getOrThrow()
        c.online()
        eventually(what = "inviter and invitees know each other") {
            listOf(b, c).all { y -> a.db.contactDao().get(y.me.userId) != null && y.db.contactDao().get(a.me.userId)?.entryVersion?.let { it > 0 } == true }
        }
        b.meet(c); c.meet(b)
        eventually(what = "B and C know each other") {
            b.db.contactDao().get(c.me.userId)?.entryVersion?.let { it > 0 } == true &&
                c.db.contactDao().get(b.me.userId)?.entryVersion?.let { it > 0 } == true
        }
    }
}
