package com.typhon.peseditor.ui

import android.content.Context
import com.typhon.peseditor.save.PesGame

/** Remembers one theme id per key. Pure string storage, so the rules can be tested on the JVM. */
interface ThemeStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

/** SharedPreferences implementation of [ThemeStorage]. */
class ThemeStore(context: Context) : ThemeStorage {

    private val prefs = context.getSharedPreferences("typhon_ui", Context.MODE_PRIVATE)

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
}

/**
 * The default theme of each game, and the per-game memory of a manual choice.
 *
 * PES 2017 opens in Midnight Blue and PES 2018 in Royal Purple. A theme the user picks is stored
 * for the selected game only, so choosing one for PES 2017 never changes the PES 2018 workspace.
 * Each game keeps its own key, so switching back restores that game's chosen theme.
 */
class GameThemeBook(private val storage: ThemeStorage) {

    fun themeFor(game: PesGame): AppTheme {
        val id = storage.read(key(game)) ?: return defaultFor(game)
        // A stored id that is no longer a theme falls back to that game's default, never to the
        // other game's.
        return Themes.all.firstOrNull { it.id == id } ?: defaultFor(game)
    }

    fun choose(game: PesGame, theme: AppTheme) {
        storage.write(key(game), theme.id)
    }

    companion object {
        fun defaultFor(game: PesGame): AppTheme = when (game) {
            PesGame.PES2017 -> Themes.midnightBlue
            PesGame.PES2018 -> Themes.royalPurple
        }

        fun key(game: PesGame): String = when (game) {
            PesGame.PES2017 -> "theme_id_pes2017"
            PesGame.PES2018 -> "theme_id_pes2018"
        }
    }
}
