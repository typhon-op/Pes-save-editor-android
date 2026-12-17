package com.typhon.peseditor.i18n

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The two app languages. English is the default. */
enum class AppLanguage(val code: String, val nativeName: String) {
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية")
}

/**
 * The current app language. It is Compose state, so every screen updates as soon as the button
 * is pressed. The choice is stored on the device and read again at the next start.
 */
object LanguageState {
    var language by mutableStateOf(AppLanguage.ENGLISH)
        private set

    fun set(language: AppLanguage) {
        this.language = language
    }

    fun toggle() {
        language = if (language == AppLanguage.ARABIC) AppLanguage.ENGLISH else AppLanguage.ARABIC
    }

    fun load(context: Context) {
        val code = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "en")
        }.getOrNull()
        language = if (code == "ar") AppLanguage.ARABIC else AppLanguage.ENGLISH
    }

    fun save(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, language.code).apply()
        }
    }

    const val PREFS = "typhon_language"
    const val KEY = "language"
}

/**
 * Translates English UI text into Arabic when Arabic is the current language.
 *
 * Exact strings come from [Arabic.strings]. Messages that contain a value (a file name, a
 * number, a career name) are handled by the ordered rules in [Arabic.patterns]. Text that is
 * already Arabic, a game title, a currency code or a file path has no match and is shown as it is.
 */
fun tr(english: String): String {
    if (LanguageState.language == AppLanguage.ENGLISH) return english
    if (english.isEmpty()) return english
    Arabic.strings[english]?.let { return it }
    for ((regex, replacement) in Arabic.patterns) {
        if (regex.containsMatchIn(english)) return regex.replace(english, replacement)
    }
    return english
}
