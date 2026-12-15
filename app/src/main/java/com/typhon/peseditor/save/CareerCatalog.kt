package com.typhon.peseditor.save

import com.typhon.peseditor.pes13.Pes13Kind
import com.typhon.peseditor.pes13.Pes13Layout

/**
 * One active career found in an import, with a stable slot identity.
 *
 * [stableId] never uses a display name: names repeat across slots ("Master League 01",
 * "LONDON FC"), so only the game, the mode and the package slot identify a career.
 */
data class CareerRef(
    /** For example `PES2018:MASTER_LEAGUE:ML00000000` or `PES2013:MASTER_LEAGUE:ML01.bin`. */
    val stableId: String,
    val gameLabel: String,
    val mode: NativeSaveType,
    /** The package folder name, or the file name for PES 2013 and bare files. */
    val slot: String,
    /** Readable name from the package metadata, or the slot when it is unavailable. */
    val displayName: String,
    /** Club or player text from the package description, when readable. */
    val club: String,
    /** The package payload path inside the import. */
    val dataPath: String
) {
    val isMasterLeague: Boolean get() = mode == NativeSaveType.MASTER_LEAGUE
    val modeLabel: String get() = modeLabelOf(mode)
}

fun modeLabelOf(mode: NativeSaveType): String = when (mode) {
    NativeSaveType.MASTER_LEAGUE -> "Master League"
    NativeSaveType.BECOME_A_LEGEND -> "Become a Legend"
    else -> mode.label
}

/**
 * Builds the list of active careers of one import.
 *
 * Rules:
 *  - `.bak` packages are backup copies and are never listed as selectable careers;
 *  - SYSTEM and unknown packages are not careers;
 *  - a nested package (inside an inner archive) is never listed: nested ZIPs are refused at
 *    import time;
 *  - duplicate slot IDs keep the first package only.
 */
object CareerCatalog {

    private val CAREER_MODES = setOf(NativeSaveType.MASTER_LEAGUE, NativeSaveType.BECOME_A_LEGEND)

    fun nativeSlot(pkg: NativePackage): String = pkg.slot.ifBlank {
        pkg.folder.trimEnd('/').substringAfterLast('/').ifBlank {
            pkg.dataPath.substringAfterLast('/').substringBeforeLast('.').ifBlank { "save" }
        }
    }

    fun stableId(game: PesGame, mode: NativeSaveType, slot: String): String =
        "${game.name}:${mode.name}:$slot"

    fun forNative(backup: NativeBackup): List<CareerRef> {
        val seen = HashSet<String>()
        val out = ArrayList<CareerRef>()
        for (pkg in backup.packages) {
            if (pkg.backupCopy || pkg.nested) continue
            val mode = pkg.saveType
            if (mode !in CAREER_MODES) continue
            val game = pkg.save.header.pesGame ?: continue
            val slot = nativeSlot(pkg)
            val id = stableId(game, mode, slot)
            if (!seen.add(id)) continue
            val display = pkg.displayName.trim().ifBlank { slot }.let { value ->
                if (value.length > 64) slot else value
            }
            out.add(
                CareerRef(
                    stableId = id,
                    gameLabel = game.label,
                    mode = mode,
                    slot = slot,
                    displayName = display,
                    club = pkg.title.trim(),
                    dataPath = pkg.dataPath
                )
            )
        }
        // Deterministic order: Master League before Become a Legend, then slot.
        return out.sortedWith(
            compareBy<CareerRef> { if (it.isMasterLeague) 0 else 1 }
                .thenBy { it.slot }
                .thenBy { it.stableId }
        )
    }

    /** Lists the editable PES 2013 career files of one folder. */
    fun forPes13(layout: Pes13Layout): List<CareerRef> {
        val out = ArrayList<CareerRef>()
        for ((path, save) in layout.saves) {
            val mode = when (save.kind) {
                Pes13Kind.MASTER_LEAGUE -> NativeSaveType.MASTER_LEAGUE
                Pes13Kind.BECOME_A_LEGEND -> NativeSaveType.BECOME_A_LEGEND
                else -> continue
            }
            val slot = save.fileName.ifBlank { path.substringAfterLast('/') }
            val display = save.header.saveName.trim().ifBlank { slot }
            out.add(
                CareerRef(
                    stableId = "PES2013:${mode.name}:$slot",
                    gameLabel = "PES 2013",
                    mode = mode,
                    slot = slot,
                    displayName = if (display.length > 64) slot else display,
                    club = save.header.club.trim(),
                    dataPath = path
                )
            )
        }
        return out.sortedWith(
            compareBy<CareerRef> { if (it.isMasterLeague) 0 else 1 }
                .thenBy { it.slot }
                .thenBy { it.stableId }
        )
    }
}
