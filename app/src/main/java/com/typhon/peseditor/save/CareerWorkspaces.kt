package com.typhon.peseditor.save

import com.typhon.peseditor.pes.GameProfile

/**
 * The one career-mode workspace this editor holds: PES 2018 Master League.
 */
enum class CareerSlotId(val game: GameProfile, val mode: CareerMode) {
    PES2018_MASTER_LEAGUE(GameProfile.PES2018, CareerMode.MASTER_LEAGUE);

    val modeLabel: String get() = mode.label

    val label: String get() = "${game.displayName} · $modeLabel"

    companion object {
        /** The slot a decoded package belongs to, or null when it is not a career package. */
        fun of(game: GameProfile?, mode: CareerMode?): CareerSlotId? =
            entries.firstOrNull { it.game == game && it.mode == mode }

        fun forGame(game: GameProfile?, mode: CareerMode): CareerSlotId? =
            entries.firstOrNull { it.game == game && it.mode == mode }
    }
}

/** How the Master League player list is ordered. */
enum class PlayerSort(val label: String) {
    RECORD("Record"),
    NAME("Name A-Z"),
    NAME_DESC("Name Z-A"),
    MODIFIED("Edited first")
}

/**
 * One independently loaded career package and everything the user did to it.
 *
 * [workspace] and [edits] wrap the same decoded payload, so an edit is visible to the export
 * path immediately, while two different slots never touch each other's bytes.
 */
class CareerSlot(
    val id: CareerSlotId,
    val backup: NativeBackup,
    val pkg: NativePackage
) {
    val workspace: WorkspaceSession = WorkspaceSession(backup, pkg)
    val edits: NativeEditSession = NativeEditSession(backup, pkg)

    val game: GameProfile get() = id.game
    val mode: CareerMode get() = id.mode
    val label: String get() = id.label
    val sourceName: String get() = backup.sourceName
    val isMasterLeague: Boolean get() = id.mode == CareerMode.MASTER_LEAGUE

    /** Career description and calibration, owned by this slot only. */
    var careerMeta: CareerMetadata? = null
    var careerProfile: CareerProfile? = null
    var careerEditor: CareerEditor? = null

    /** UI state kept per mode so switching pages never leaks selection between them. */
    var selectedPlayer: Int = -1
    var selectedTeam: Int = -1
    var playerQuery: String = ""
    var teamQuery: String = ""
    var sort: PlayerSort = PlayerSort.RECORD

    /** Last export verification produced for this slot. */
    var exportVerification: NativeVerification? = null
    var careerVerification: CareerVerification? = null

    /** The untouched import, rebuilt from the archive's own entries. */
    fun originalBytes(): ByteArray =
        if (backup.archive) runCatching { backup.rebuild(emptyMap()) }.getOrElse { pkg.bytes }
        else pkg.bytes

    /** Master League club data, from the package description. */
    val club: String get() = careerMeta?.club.orEmpty()
    val league: String get() = careerMeta?.league.orEmpty()
    val seasonDate: String get() = careerMeta?.seasonDate.orEmpty()

}

/**
 * The single career workspace.
 *
 * Loading a backup registers its PES 2018 Master League package in the one slot; the slot
 * holds its own package, its own decoded tables, its own edits, its own undo stack and its
 * own selection. A Become a Legend package is not a career package for this editor.
 */
class CareerWorkspaces {

    private val slots = LinkedHashMap<CareerSlotId, CareerSlot>()

    var active: CareerSlotId? = null
        private set

    val contents: List<CareerSlot> get() = slots.values.toList()

    fun slot(id: CareerSlotId?): CareerSlot? = id?.let { slots[it] }

    val activeSlot: CareerSlot? get() = slot(active)

    fun has(id: CareerSlotId): Boolean = slots.containsKey(id)

    /**
     * Registers every career package of one import in its own slot and returns the slots it
     * filled. Rotated backup copies are ignored: they carry the same career, and letting them
     * overwrite the live slot would silently drop in-progress edits.
     */
    fun load(backup: NativeBackup): List<CareerSlot> {
        val loaded = ArrayList<CareerSlot>()
        for (pkg in backup.packages) {
            if (pkg.backupCopy) continue
            val id = CareerSlotId.of(pkg.game, CareerMode.forSaveType(pkg.saveType)) ?: continue
            val slot = CareerSlot(id, backup, pkg)
            slots[id] = slot
            loaded.add(slot)
        }
        return loaded
    }

    fun activate(id: CareerSlotId?): CareerSlot? {
        active = id
        return slot(id)
    }

    fun clear() {
        slots.clear()
        active = null
    }
}

/** Filtering and sorting helpers, kept pure so the separation rules are testable. */
object CareerLists {

    /** Players of this slot only, filtered by name; the total count is never reduced. */
    fun players(slot: CareerSlot, query: String, sort: PlayerSort, namedOnly: Boolean = true): List<NativePlayer> {
        val pool = if (namedOnly) slot.workspace.namedPlayers else slot.workspace.players
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) pool else pool.filter { it.name.lowercase().contains(q) }
        return when (sort) {
            PlayerSort.RECORD -> filtered.sortedBy { it.index }
            PlayerSort.NAME -> filtered.sortedBy { it.name.lowercase() }
            PlayerSort.NAME_DESC -> filtered.sortedByDescending { it.name.lowercase() }
            PlayerSort.MODIFIED -> filtered.sortedWith(compareByDescending<NativePlayer> { it.isDirty }.thenBy { it.index })
        }
    }

    /** Teams of this slot only, filtered by name or short name. */
    fun teams(slot: CareerSlot, query: String): List<NativeTeam> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return slot.workspace.teams
        return slot.workspace.teams.filter {
            it.name.lowercase().contains(q) || it.shortName.lowercase().contains(q)
        }
    }

    /** What a search with no match must report: filtered rows only, never "0 records". */
    fun resultLine(total: Int, shown: Int): String =
        if (shown == total) "$total of $total" else "$shown of $total"
}
