package com.typhon.peseditor.save

/**
 * The two games this editor supports.
 *
 * The native-port save header carries the game in the version marker at `0x20` (u32 LE):
 * 25 is PES 2017, 67/80/81 are PES 2018. Nothing else in the editor is shared between the
 * two games: every editable field has its own offset, its own scaling and its own trust rule,
 * measured on that game's real saves.
 */
enum class PesGame(val label: String, val markers: Set<Int>) {
    PES2017("PES 2017", setOf(25)),
    PES2018("PES 2018", setOf(67, 80, 81));

    /** The other supported game, used for the wrong-game message. */
    val other: PesGame get() = if (this == PES2017) PES2018 else PES2017

    companion object {
        fun forMarker(marker: Int): PesGame? = entries.firstOrNull { marker in it.markers }

        /** The game of the save that [pkg] belongs to, or null when the header is unknown. */
        fun of(pkg: NativePackage): PesGame? = pkg.save.header.pesGame

        /**
         * Null when [pkg] may be edited under [selected], or the message to show instead.
         * A save of the other game is refused, never parsed with this game's offsets.
         */
        fun rejection(selected: PesGame, pkg: NativePackage): String? {
            val actual = of(pkg) ?: return "The save header does not name a supported PES game."
            if (actual == selected) return null
            return "This is a ${actual.label} save. Switch the editor to ${actual.label} first."
        }
    }
}
