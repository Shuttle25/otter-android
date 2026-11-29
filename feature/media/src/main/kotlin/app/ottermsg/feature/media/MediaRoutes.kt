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
}
