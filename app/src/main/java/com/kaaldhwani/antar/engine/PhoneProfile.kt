package com.kaaldhwani.antar.engine

/** How the app treats this phone's memory and heat. The built-in values are the careful starting point. */
data class PhoneProfile(
    val name: String = BUILT_IN,
    /** Memory left free beside the model. */
    val keepFreeMb: Int = 1000,
    /** The least distance to the point where Android starts closing apps. */
    val headroomMb: Int = 400,
    /** Rest after each piece of text while Android calls the phone warm (moderate), and hot (severe). */
    val pauseWarmMs: Int = 30,
    val pauseHotMs: Int = 120,
    /** More of the engine than this in zram, or less than this free, means a smaller cache next time. */
    val swapLimitMb: Int = 400,
    val freeLimitMb: Int = 500,
    /** How long the model stays in memory after the person leaves the app. */
    val awaySeconds: Int = 120,
    /** Rest a little already when Android forecasts that the phone will be warm, not only once it is. */
    val easeEarly: Boolean = false
) {
    companion object {
        const val BUILT_IN = "Built in"

        /**
         * The built-in profile for a phone by Android's name for it. The Galaxy S26 Ultra never got warmer than "light"
         * in 16 minutes of the full test, so it needs no rest while it is only warm.
         */
        fun builtIn(phone: String) = if (Profiles.isS26Ultra(phone)) PhoneProfile(pauseWarmMs = 0) else PhoneProfile()
    }
}
