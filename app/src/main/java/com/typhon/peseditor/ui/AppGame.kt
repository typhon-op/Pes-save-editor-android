package com.typhon.peseditor.ui

import androidx.compose.ui.graphics.Color
import com.typhon.peseditor.save.PesGame

/**
 * The three games of the app, in the order the selector shows them.
 *
 * PES 2017 and PES 2018 share the native-port workspace and its [PesGame] switch; PES 2013 is a
 * separate folder workspace with its own detection, offsets, editing and export.
 */
enum class AppGame(
    val label: String,
    val subtitle: String,
    val native: PesGame?,
    /** The accent that marks this game's workspace: blue, red or green. */
    val accent: Color
) {
    PES2017("PES 2017", "Xbox 360 Europe", PesGame.PES2017, Color(0xFF3FA9FF)),
    PES2018("PES 2018", "Xbox 360 Europe", PesGame.PES2018, Color(0xFFFF4D5E)),
    PES2013("PES 2013", "Android native port", null, Color(0xFF2BE07F));

    val isFolderWorkspace: Boolean get() = this == PES2013

    companion object {
        fun of(game: PesGame): AppGame = if (game == PesGame.PES2017) PES2017 else PES2018
    }
}
