package app.ottermsg.core.data.network

/** Current network type and mobile operator name for the connectivity log (D74): Android side in src/android (DSK1). */
interface CurrentNetwork {
    /** ("wifi" | "mobile" | "other" | "none", operator name for mobile else ""). */
    fun current(): Pair<String, String>
}
