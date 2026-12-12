package com.typhon.peseditor.save

import com.typhon.peseditor.pes.GameProfile

/**
 * Status of one row in the editing tables.
 *
 * The labels are the exact strings the editor must show. Nothing is ever displayed as a
 * number unless a byte range behind it was decoded from a real save.
 */
enum class FieldStatus(val label: String) {
    UNKNOWN("UNKNOWN \u2014 LOAD SAVE"),
    NOT_LOADED("NOT LOADED"),
    LOADING("LOADING"),
    VERIFIED("VERIFIED"),
    EDITABLE("EDITABLE"),
    NOT_FOUND("NOT FOUND"),
    NOT_VERIFIED("NOT VERIFIED"),
    UNSUPPORTED("UNSUPPORTED");

    /** True when the row has a decoded value behind it. */
    val decodes: Boolean get() = this == VERIFIED || this == EDITABLE
}

enum class SectionId {
    MASTER_LEAGUE,
    BECOME_A_LEGEND,
    PLAYER_DB,
    TEAM_DB,
    PLAYER_INFO,
    ATTRIBUTES,
    BAL_TRAINING,
    FINANCE,
    FOLLOWERS,
    COMPARE,
    BACKUP,
    EXPORT
}

/**
 * One row of an editing table.
 *
 * `offset` is the absolute offset inside `data.bin` when the value was decoded; `width` is
 * the byte width of the field. `editable` is only true for fields whose offset, width and
 * encoding were established against a real save and survived export/re-import verification.
 */
data class FieldRow(
    val id: String,
    val section: SectionId,
    val label: String,
    val status: FieldStatus,
    val value: String = "—",
    val offset: Int = -1,
    val width: Int = 0,
    val editable: Boolean = false,
    val kind: FieldKind = FieldKind.TEXT,
    val note: String = "",
    val maxLength: Int = 45
)

enum class FieldKind { TEXT, NUMBER, FLAGS, READONLY }

/** A contiguous run of bytes that the working copy changed. */
data class DiffHunk(
    val offset: Int,
    val length: Int,
    val original: String,
    val modified: String,
    val label: String
)

/** One recorded change, enough to undo it exactly. */
class Change(val label: String, val fieldId: String, val oldText: String, val newText: String)

/**
 * The editing session over one imported native-port package.
 *
 * All edits mutate the parsed [NativeSave] model (team name, short name, player name), which
 * is exactly the set of fields whose binary layout was verified on the supplied PES 2018
 * Android-port backups. Everything else is reported with an honest status instead of an
 * editable control.
 */
class WorkspaceSession(val backup: NativeBackup, val pkg: NativePackage) {

    val save: NativeSave get() = pkg.save
    val game: GameProfile? get() = pkg.game
    val mode: CareerMode? get() = CareerMode.forSaveType(pkg.saveType)
    val meta: CareerMetadata? = CareerMetadata.parse(pkg.infBytes)

    val undoStack = ArrayList<Change>()
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    val teams: List<NativeTeam> get() = save.teams
    val players: List<NativePlayer> get() = save.players

    val namedPlayers: List<NativePlayer> get() = save.players.filter { it.name.isNotBlank() }

    /** How many records carry a real name; every player list reports this count. */
    val namedCount: Int get() = namedPlayers.size

    /**
     * The Master League manager record.
     *
     * Evidence: the supplied PES 2018 Master League backup carries two extra named records
     * at the very end of the player table, holding the same user-entered text ("hassan"). The
     * Become a Legend backup of the same game has those two records unnamed, so the pair is
     * Master-League-only. Both records share one string field at record+0x14 (46 bytes), the
     * same verified field every player name uses.
     */
    val managerRecords: List<NativePlayer> by lazy {
        if (mode != CareerMode.MASTER_LEAGUE) return@lazy emptyList<NativePlayer>()
        val named = save.players.withIndex().filter { it.value.name.isNotBlank() }
        if (named.size < 2) return@lazy emptyList<NativePlayer>()
        val a = named[named.size - 2]
        val b = named[named.size - 1]
        if (b.index != a.index + 1) return@lazy emptyList<NativePlayer>()
        if (!a.value.name.equals(b.value.name, ignoreCase = true)) return@lazy emptyList<NativePlayer>()
        listOf(a.value, b.value)
    }

    val managerName: String get() = managerRecords.firstOrNull()?.name.orEmpty()

    // ------------------------------------------------------------------ editing

    private fun push(label: String, fieldId: String, old: String, new: String) {
        if (old == new) return
        undoStack.add(Change(label, fieldId, old, new))
    }

    fun setTeamName(index: Int, value: String): String? {
        val team = teams.getOrNull(index) ?: return "No team at index $index"
        val text = clean(value)
        if (text.isEmpty()) return "A team name cannot be empty"
        if (text.length > 45) return "Team names are at most 45 characters"
        push("Team name", "team.$index.name", team.name, text)
        team.name = text
        return null
    }

    fun setTeamShort(index: Int, value: String): String? {
        val team = teams.getOrNull(index) ?: return "No team at index $index"
        val text = clean(value)
        if (text.isEmpty()) return "A short name cannot be empty"
        if (text.length > 4) return "Short names are at most 4 characters"
        push("Team short name", "team.$index.short", team.shortName, text)
        team.shortName = text
        return null
    }

    fun setPlayerName(index: Int, value: String): String? {
        val player = players.getOrNull(index) ?: return "No player record at index $index"
        val text = clean(value)
        if (text.isEmpty()) return "A player name cannot be empty"
        if (text.length > 45) return "Player names are at most 45 characters"
        push("Player name", "player.$index.name", player.name, text)
        player.name = text
        return null
    }

    /** The manager pair shares one name, so both records are written. */
    fun setManagerName(value: String): String? {
        val records = managerRecords
        if (records.isEmpty()) return "No Master League manager record in this save"
        val text = clean(value)
        if (text.isEmpty()) return "The manager name cannot be empty"
        if (text.length > 45) return "Manager names are at most 45 characters"
        records.forEach { push("Manager name", "manager.${it.index}", it.name, text) }
        records.forEach { it.name = text }
        return null
    }

    private fun clean(value: String): String =
        value.map { if (it.code in 32..126) it else ' ' }.joinToString("").trim()

    fun undoLast(): String? {
        val change = undoStack.removeLastOrNull() ?: return null
        when {
            change.fieldId.startsWith("team.") -> {
                val parts = change.fieldId.split('.')
                val team = teams.getOrNull(parts[1].toIntOrNull() ?: -1)
                if (team != null) {
                    if (parts[2] == "short") team.shortName = change.oldText else team.name = change.oldText
                }
            }
            change.fieldId.startsWith("player.") -> {
                val idx = change.fieldId.removePrefix("player.").removeSuffix(".name").toIntOrNull() ?: -1
                players.getOrNull(idx)?.name = change.oldText
            }
            change.fieldId.startsWith("manager.") -> {
                val idx = change.fieldId.removePrefix("manager.").toIntOrNull() ?: -1
                players.getOrNull(idx)?.name = change.oldText
            }
        }
        return change.label
    }

    fun revertAll() {
        save.revertAll()
        undoStack.clear()
    }

    val changedCount: Int get() = save.changedCount

    /** Bytes of the edited payload (the original is never modified in memory). */
    fun buildPayload(): ByteArray = save.applyChanges()

    /** Rebuilt import artifact: the ZIP with only this package swapped, or a bare data.bin. */
    fun buildExport(): ByteArray {
        val payload = buildPayload()
        return if (backup.archive) backup.rebuild(mapOf(pkg.dataPath to payload)) else payload
    }

    /** Full round trip: rebuild, re-import, compare every edited field and every byte. */
    fun verify(exported: ByteArray): NativeVerification =
        NativeEditSession(backup, pkg).verify(exported)

    /** Byte-level comparison between the imported original and the working copy. */
    fun diff(): List<DiffHunk> {
        val original = pkg.bytes
        val working = buildPayload()
        if (original.size != working.size) {
            return listOf(
                DiffHunk(
                    offset = 0,
                    length = maxOf(original.size, working.size),
                    original = "${original.size} bytes",
                    modified = "${working.size} bytes",
                    label = "Payload size changed"
                )
            )
        }
        val hunks = ArrayList<DiffHunk>()
        var i = 0
        while (i < original.size) {
            if (original[i] == working[i]) {
                i++
                continue
            }
            val start = i
            while (i < original.size && original[i] != working[i]) i++
            val length = i - start
            hunks.add(
                DiffHunk(
                    offset = start,
                    length = length,
                    original = textOf(original, start, length),
                    modified = textOf(working, start, length),
                    label = labelFor(start, length)
                )
            )
        }
        return hunks
    }

    private fun textOf(data: ByteArray, offset: Int, length: Int): String {
        val slice = data.copyOfRange(offset, minOf(offset + length, data.size))
        val printable = slice.all { it == 0.toByte() || (it.toInt() and 0xFF) in 32..126 }
        return if (printable) {
            String(slice, Charsets.ISO_8859_1).trimEnd('\u0000')
        } else {
            slice.joinToString(" ") { "%02X".format(it) }
        }
    }

    private fun labelFor(offset: Int, length: Int): String {
        val team = teams.firstOrNull {
            offset >= it.offset + NativeFormat.TEAM_NAME && offset < it.offset + NativeFormat.TEAM_SHORT + 6
        }
        if (team != null) return "Team ${team.index + 1} name field"
        val player = players.firstOrNull {
            offset >= it.offset + NativeFormat.PLAYER_NAME &&
                offset < it.offset + NativeFormat.PLAYER_NAME + NativeFormat.PLAYER_NAME_BYTES
        }
        if (player != null) return "Player record ${player.index + 1} name field"
        return "0x%X · %d byte(s)".format(offset, length)
    }

    /** Raw bytes of the record the player info panel inspects. */
    fun recordHex(index: Int, length: Int = 0x60): String {
        val player = players.getOrNull(index) ?: return ""
        val from = player.offset
        val to = minOf(from + length, pkg.bytes.size)
        val sb = StringBuilder()
        var offset = from
        while (offset < to) {
            sb.append("%04X  ".format(offset - from))
            for (i in 0 until 8) {
                val at = offset + i
                if (at < to) sb.append("%02X ".format(pkg.bytes[at])) else sb.append("   ")
            }
            sb.append('\n')
            offset += 8
        }
        return sb.toString().trimEnd()
    }

    fun searchPlayers(query: String): List<NativePlayer> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return namedPlayers
        return namedPlayers.filter { it.name.lowercase().contains(q) }
    }

    fun searchTeams(query: String): List<NativeTeam> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return teams
        return teams.filter { it.name.lowercase().contains(q) || it.shortName.lowercase().contains(q) }
    }

    /** Empty-state rows used before a save is loaded: every table exists, nothing is decoded. */
    fun statusFor(fieldId: String): FieldStatus = when {
        fieldId.startsWith("team.") || fieldId.startsWith("player.") -> FieldStatus.EDITABLE
        fieldId == "ml.manager" -> if (managerRecords.isEmpty()) FieldStatus.NOT_FOUND else FieldStatus.VERIFIED
        else -> FieldStatus.NOT_VERIFIED
    }
}

/**
 * The row identifiers every editing table must expose, independent of the UI toolkit.
 *
 * The Compose workspace renders exactly these rows, and the regression tests assert that the
 * specification keeps the required rows and never marks a field editable without a verified
 * byte range.
 */
object WorkspaceTableSpec {

    /** Every section is present unconditionally, before a save is loaded. */
    val sections: List<SectionId> = SectionId.entries.toList()

    /** PES 2018: Transfer Budget and Salary Budget are independent; balance is optional. */
    val financeRows2018 = listOf("ml.transfer", "ml.salary", "ml.balance")

    val masterLeagueRowsPes2018 = listOf("ml.manager") + financeRows2018
    val followersRows = listOf("ml.followers")

    val attributeRows = listOf(
        "attr.shooting", "attr.passing", "attr.dribbling", "attr.defence",
        "attr.speed", "attr.physical", "attr.stamina"
    )

    /** The finance rows the PES 2018 Master League workspace shows. */
    fun financeRowsFor(game: GameProfile?): List<String> = financeRows2018
}
