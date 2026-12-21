package com.ppsuite.app

import android.content.Context
import com.ppsuite.core.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet

/** Persists user preferences for theme, font sizes and default chat permission mode. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(AppSettings.decode(prefs.getString(KEY, null)))
    val state: StateFlow<AppSettings> = _state

    /** What a backup or restore is doing, or null. Lives with the app so leaving Settings can't start a second one. */
    val backupBusy = MutableStateFlow<String?>(null)

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = _state.updateAndGet { transform(it).clamped() }
        prefs.edit().putString(KEY, next.encode()).apply()
    }

    private companion object {
        const val PREFS = "settings"
        const val KEY = "app_settings"
    }
}
