package jp.utye.macawpost.data

import android.content.Context

class UploadSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    var wifiOnly: Boolean
        get() = preferences.getBoolean(KEY_WIFI_ONLY, true)
        set(value) {
            preferences.edit().putBoolean(KEY_WIFI_ONLY, value).apply()
        }

    private companion object {
        const val PREFERENCES_NAME = "settings"
        const val KEY_WIFI_ONLY = "wifi_only_uploads"
    }
}
