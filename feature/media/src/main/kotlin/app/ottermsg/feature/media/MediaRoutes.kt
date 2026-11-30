package app.ottermsg.feature.media

/** D149: the tabs of the shared media screen; [arg] is the route's `tab` value. */
enum class MediaTab(val arg: String) {
    PHOTOS("photos"), FILES("files"), LINKS("links"), PLACES("places");

    companion object { fun of(arg: String?) = entries.firstOrNull { it.arg == arg } ?: PHOTOS }
}

/** Routes of the media feature (registered in the app's nav host). */
object MediaRoutes {
    const val ARG_TAB = "tab"
    const val PROFILE = "profile/{${ContactProfileViewModel.ARG_CID}}"
    const val MEDIA = "media/{${ContactProfileViewModel.ARG_CID}}?$ARG_TAB={$ARG_TAB}"
    fun profile(cid: Long) = "profile/$cid"
    fun media(cid: Long, tab: MediaTab) = "media/$cid?$ARG_TAB=${tab.arg}"

    /** D162: the full-screen profile photo of a user (`userHex` = 32 hex digits). */
    const val ARG_USER = "userHex"
    const val AVATAR = "avatar/{$ARG_USER}"
    fun avatar(userId: ByteArray) = "avatar/" + userId.joinToString("") { "%02x".format(it) }

    /** The user id of an [AVATAR] route argument, or null if it isn't 16 bytes of hex. */
    fun userId(hex: String?): ByteArray? {
        if (hex == null || hex.length != 32 || hex.any { it !in "0123456789abcdef" }) return null
        return ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
