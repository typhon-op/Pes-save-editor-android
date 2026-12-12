package com.typhon.peseditor.ui

import android.content.Context

/** Remembers the selected theme across app restarts. */
class ThemeStore(context: Context) {

    private val prefs = context.getSharedPreferences("typhon_ui", Context.MODE_PRIVATE)

    fun load(): AppTheme = Themes.byId(prefs.getString(KEY, null))

    fun save(theme: AppTheme) {
        prefs.edit().putString(KEY, theme.id).apply()
    }

    private companion object {
        const val KEY = "theme_id"
    }
}
