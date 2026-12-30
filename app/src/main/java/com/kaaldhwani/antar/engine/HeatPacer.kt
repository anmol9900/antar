package com.kaaldhwani.antar.engine

import android.os.PowerManager

/** Eases off as the phone warms up. A small steady pause costs less than the deep cut Android makes when it is hot. */
object HeatPacer {
    /**
     * Android's forecast of the heat a few seconds ahead, where 1.0 is the point at which it slows the phone hard. From
     * here on a phone that is asked to rests half as long as a warm one, to stay below that point.
     */
    const val SOON = 0.9f

    /** [forecast] is only asked where the profile wants it: Android answers it once a second at most. */
    fun pauseMs(thermalStatus: Int, phone: PhoneProfile = PhoneProfile(), forecast: () -> Float = { 0f }): Long = when {
        thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> phone.pauseHotMs.toLong()
        thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> phone.pauseWarmMs.toLong()
        phone.easeEarly && forecast() >= SOON -> phone.pauseWarmMs / 2L
        else -> 0
    }

    fun mustStop(thermalStatus: Int) = thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL

    fun label(thermalStatus: Int) = when {
        thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> "Too hot"
        thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> "Hot, slowed down"
        thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> "Warm, easing off"
        thermalStatus >= PowerManager.THERMAL_STATUS_LIGHT -> "Slightly warm"
        else -> "Cool"
    }
}
