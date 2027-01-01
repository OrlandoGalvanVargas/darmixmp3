package com.darmix.darmixmp3.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AppSettings(context: Context) {

    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val qualityState = MutableStateFlow(Quality.from(preferences.getString(QUALITY, null)))
    private val askState = MutableStateFlow(preferences.getBoolean(ASK_QUALITY, false))

    val quality: StateFlow<Quality> = qualityState
    val askQuality: StateFlow<Boolean> = askState

    var notificationsRequested: Boolean
        get() = preferences.getBoolean(NOTIFICATIONS, false)
        set(value) = preferences.edit().putBoolean(NOTIFICATIONS, value).apply()

    fun setQuality(value: Quality) {
        qualityState.value = value
        preferences.edit().putString(QUALITY, value.name).apply()
    }

    fun setAskQuality(value: Boolean) {
        askState.value = value
        preferences.edit().putBoolean(ASK_QUALITY, value).apply()
    }

    private companion object {
        const val QUALITY = "quality"
        const val ASK_QUALITY = "ask_quality"
        const val NOTIFICATIONS = "notifications_requested"
    }
}
