package com.typhon.peseditor.i18n

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The app languages. English is the default. Only Arabic uses right-to-left layout. */
enum class AppLanguage(
    val code: String,
    val nativeName: String,
    val rtl: Boolean = false
) {
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية", rtl = true),
    FRENCH("fr", "Français"),
    PORTUGUESE("pt", "Português (Portugal)"),
    SPANISH("es", "Español")
}

/**
 * The current app language. It is Compose state, so every screen updates as soon as a language
 * is chosen. The choice is stored on the device and read again at the next start.
 */
object LanguageState {
    var language by mutableStateOf(AppLanguage.ENGLISH)
        private set

    fun set(language: AppLanguage) {
        this.language = language
    }

    fun load(context: Context) {
        val code = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "en")
        }.getOrNull()
        language = AppLanguage.entries.firstOrNull { it.code == code } ?: AppLanguage.ENGLISH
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
 * Translates English UI text into the selected language.
 *
 * Exact strings come from the language table. Messages that contain a value (a file name, a
 * number, a career name) are handled by the ordered rules. Text that has no match, such as a
 * game title, a currency code or a file path, is shown as it is.
 */
fun tr(english: String): String {
    val language = LanguageState.language
    if (language == AppLanguage.ENGLISH) return english
    if (english.isEmpty()) return english
    val strings: Map<String, String>
    val patterns: List<Pair<Regex, String>>
    when (language) {
        AppLanguage.ENGLISH -> return english
        AppLanguage.ARABIC -> {
            strings = Arabic.strings
            patterns = Arabic.patterns
        }
        AppLanguage.FRENCH -> {
            strings = French.strings
            patterns = French.patterns
        }
        AppLanguage.PORTUGUESE -> {
            strings = Portuguese.strings
            patterns = Portuguese.patterns
        }
        AppLanguage.SPANISH -> {
            strings = Spanish.strings
            patterns = Spanish.patterns
        }
    }
    strings[english]?.let { return it }
    for ((regex, replacement) in patterns) {
        if (regex.containsMatchIn(english)) return regex.replace(english, replacement)
    }
    return english
}
