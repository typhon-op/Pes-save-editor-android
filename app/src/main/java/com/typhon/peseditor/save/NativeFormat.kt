package com.typhon.peseditor.save

import com.typhon.peseditor.pes.GameProfile

/**
 * Reader/writer for the save files produced by the native Android recompilation ports
 * (com.pes2017.recomp / com.pes2018.recomp).
 *
 * The ports emulate the Xbox 360 content device as a plain directory: one folder per
 * content package under `saves/`, holding the package record (`.xcontent`), the
 * dashboard thumbnail (`data.png`), a description (`data.inf`) and the guest save file
 * (`data.bin`). No STFS container and no console RSA signature is involved, so `data.bin`
 * is the raw file the title wrote through `save0:`.
 *
 * That file is NOT an encrypted PES payload (the format pesXdecrypter handles). It starts
 * with an 80-byte header followed by plaintext tables:
 *
 * ```
 * 0x00  u32 LE  save type          0x0A = Master League, 0x0B = Become a Legend, 0x10 = System
 * 0x04  u32 BE  header size        0x00000050
 * 0x08  u32 BE  declared file size (fixed per save type; equals size-0x50 for system data)
 * 0x0C  u32 BE  size tag           10000 (0x2710), or 10502 (0x2906) on another PES 2018
 *                                   Android port build (all four data.bin files of one port
 *                                   write the same tag; every other header field is equal)
 * 0x20  u32 LE  version marker     25 -> PES 2017, 67/80/81 -> PES 2018
 * 0x30  32 B    opaque integrity block written by the title (never rewritten here)
 * 0x50  ...     team table, 1312-byte records: BE32 id, 46-byte name at +4,
 *               short name at +0x4A
 * ```
 *
 * The team table and the player name table were recovered from the two retail-style
 * backups supplied for this work (PES 2017 and PES 2018, Android ports); both games use the
 * same record strides. Fields that are not decoded (attributes, budgets, contracts) are
 * never offered for editing.
 */
object NativeFormat {

    const val HEADER_SIZE = 0x50

    const val TYPE_OFFSET = 0x00
    const val HEADER_TAG_OFFSET = 0x04
    const val HEADER_TAG = 0x50
    const val DECLARED_SIZE_OFFSET = 0x08
    const val SIZE_TAG_OFFSET = 0x0C
    const val SIZE_TAG = 10_000

    /**
     * Second size tag written by another PES 2018 Android port build (`0x2906`).
     *
     * Found on the supplied `elmahwos-pes2018-saves.zip` archive: all four `data.bin` files
     * (Master League, SYSTEM, EDIT, USERT) carry 10502 here, while the header size (`0x50`),
     * declared size (`0xF52320` for Master League), version marker (80 / 67) and the internal
     * tables at `0x50`, `0xC0890` and `0xA3E464` match the already supported PES 2018 port.
     */
    const val SIZE_TAG_ALT = 10_502
    const val VERSION_OFFSET = 0x20
    const val INTEGRITY_OFFSET = 0x30
    const val INTEGRITY_SIZE = 32

    const val TEAM_BASE = 0x50
    const val TEAM_STRIDE = 0x520
    const val TEAM_ID = 0x00
    const val TEAM_NAME = 0x04
    const val TEAM_NAME_BYTES = 46
    const val TEAM_SHORT = 0x4A
    const val TEAM_SHORT_BYTES = 6

    /**
     * Club record + 0x1FC: u32 BE, the id of the staff entry that belongs to this club.
     *
     * Verified on both real fixtures: for 389 of 425 PES 2017 and 363 of 369 PES 2018 records
     * carrying a high id, the value here equals the id of the entry at the SAME index in the
     * 632-byte table (see [PLAYER_ID]). The remaining clubs hold the `FF FF FF F5` / `FF FF FF FF`
     * "no staff" sentinel. Spot checks against the real game: index 8 = LIVERPOOL FC ->
     * "J. KLOPP", index 43 = FC BARCELONA -> "LUIS ENRIQUE", index 100 = SL BENFICA ->
     * "RUI VITORIA" (Benfica's manager). That is the evidence that the 632-byte table holds
     * club staff / management entries, not the playable player database.
     */
    const val TEAM_STAFF = 0x1FC

    /**
     * Player record table, verified on the four retail backups.
     *
     * ```
     * stride 632 bytes, name field at record+0x14 (46 bytes, NUL-padded to the field end)
     * record header begins with 32 32 32 32 02 02 (PES 2017: ... 00 02 00 02,
     *                                              PES 2018: ... 00 00 00 02)
     * 0x46..0x47 always FF FF
     * ```
     * 2017: base 0xD08D0, 651 records (535 named). 2018: base 0xC0890, 601 records (510 named).
     */
    const val PLAYER_STRIDE = 632

    /** u32 BE record id (`0x40063`, `0x1898F` = J. KLOPP, ...). Referenced by [TEAM_STAFF]. */
    const val PLAYER_ID = 0x10
    const val ID_EMPTY = 0xFFFF_FFFFL
    const val ID_NO_STAFF = 0xFFFF_FFF5L

    const val PLAYER_NAME = 0x14
    const val PLAYER_NAME_BYTES = 46
    const val PLAYER_SEED_RECORDS = 32
    const val PLAYER_MIN_RECORDS = 8

    /** Fewest records a real career save has ever produced (601 in PES 2018, 651 in 2017). */
    const val PLAYER_MIN_EXPECTED = 500

    /** First six bytes of every player record. */
    val PLAYER_SIGNATURE = byteArrayOf(0x32, 0x32, 0x32, 0x32, 0x02, 0x02)

    const val MAX_TEAMS = 4000
    const val MAX_PLAYERS = 20_000

    /** Declared sizes seen in the retail saves, used as a second version fingerprint. */
    private val DECLARED_BY_VERSION = mapOf(
        80 to 0xF52320,
        81 to 0xF52320
    )

    fun readLe32(data: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = v or ((data[offset + i].toLong() and 0xFF) shl (8 * i))
        return v
    }

    fun readBe32(data: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (data[offset + i].toLong() and 0xFF)
        return v
    }

    /** True when the buffer carries the native-port save header. */
    fun isNative(data: ByteArray): Boolean = probe(data) is NativeProbe.Match

    /**
     * Structural probe: checks every fixed marker before any table is trusted.
     * Returns the reason for a rejection so the import report can explain it.
     */
    fun probe(data: ByteArray): NativeProbe {
        if (data.size < HEADER_SIZE + TEAM_STRIDE) {
            return NativeProbe.Reject("only ${data.size} bytes, smaller than a native save header and one team record")
        }
        if (readBe32(data, HEADER_TAG_OFFSET) != HEADER_TAG.toLong()) {
            return NativeProbe.Reject(
                "header size marker is 0x%08X, expected 0x50".format(readBe32(data, HEADER_TAG_OFFSET))
            )
        }
        val sizeTag = readBe32(data, SIZE_TAG_OFFSET)
        if (sizeTag != SIZE_TAG.toLong() && sizeTag != SIZE_TAG_ALT.toLong()) {
            return NativeProbe.Reject(
                "size tag is %d, expected %d or %d".format(sizeTag, SIZE_TAG, SIZE_TAG_ALT)
            )
        }
        val declared = readBe32(data, DECLARED_SIZE_OFFSET)
        if (declared !in 0x100L..(256L * 1024 * 1024)) {
            return NativeProbe.Reject("declared size %d is not plausible".format(declared))
        }
        val version = readLe32(data, VERSION_OFFSET).toInt()
        val pesGame = PesGame.forMarker(version)
            ?: return NativeProbe.Reject(
                "version marker $version is not a PES 2017 (25) or PES 2018 (67/80/81) marker"
            )
        val game = gameFor(version)

        val typeCode = readLe32(data, TYPE_OFFSET).toInt()
        val type = NativeSaveType.from(typeCode)
        val expected = DECLARED_BY_VERSION[version]
        val sizeEvidence = when {
            expected == null -> "declared size $declared"
            type == NativeSaveType.SYSTEM -> "declared size $declared matches the payload length"
            declared == expected.toLong() -> "declared size 0x%X matches the %s table".format(declared, pesGame.label)
            else -> "declared size 0x%X differs from the usual 0x%X".format(declared, expected)
        }
        return NativeProbe.Match(
            NativeHeader(
                type = type,
                versionMarker = version,
                declaredSize = declared,
                headerSize = HEADER_TAG,
                game = game,
                pesGame = pesGame,
                gameEvidence = "version marker $version -> ${pesGame.label}; $sizeEvidence",
                integrity = data.copyOfRange(INTEGRITY_OFFSET, INTEGRITY_OFFSET + INTEGRITY_SIZE)
            )
        )
    }

    fun gameFor(version: Int): GameProfile? = when (version) {
        67, 80, 81 -> GameProfile.PES2018
        else -> null
    }

    fun pesGameFor(version: Int): PesGame? = PesGame.forMarker(version)

    /** Reads a fixed-width, NUL-terminated name field. */
    fun decodeName(data: ByteArray, offset: Int, width: Int): String {
        if (offset < 0 || offset >= data.size) return ""
        val end = minOf(offset + width, data.size)
        var stop = offset
        while (stop < end && data[stop] != 0.toByte()) stop++
        if (stop <= offset) return ""
        val slice = data.copyOfRange(offset, stop)
        val utf8 = String(slice, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(slice, Charsets.ISO_8859_1) else utf8
    }

    fun isPlausibleName(value: String): Boolean {
        if (value.length !in 2..45) return false
        if (value.contains('\uFFFD')) return false
        if (value.none { it.isLetter() }) return false
        return value.all { it.code >= 32 && it.code != 127 }
    }

    internal fun writeText(dst: ByteArray, offset: Int, width: Int, value: String) {
        for (i in 0 until width) {
            if (offset + i < dst.size) dst[offset + i] = 0
        }
        // The title stores these fixed-width fields as single-byte text, so they are written
        // back as ISO-8859-1: the field keeps its exact width and no byte grows.
        val encoded = value.toByteArray(Charsets.ISO_8859_1)
        val copy = minOf(encoded.size, width - 1)
        System.arraycopy(encoded, 0, dst, offset, copy)
    }

    /** Short names keep the title's layout: text, NUL terminator, then 0xFF padding. */
    internal fun writeShortName(dst: ByteArray, offset: Int, value: String) {
        for (i in 0 until TEAM_SHORT_BYTES) {
            if (offset + i < dst.size) dst[offset + i] = 0xFF.toByte()
        }
        val encoded = value.toByteArray(Charsets.ISO_8859_1)
        val copy = minOf(encoded.size, TEAM_SHORT_BYTES - 1)
        System.arraycopy(encoded, 0, dst, offset, copy)
        if (offset + copy < dst.size) dst[offset + copy] = 0
    }
}

enum class NativeSaveType(val code: Int, val label: String, val editable: Boolean) {
    MASTER_LEAGUE(10, "Master League", true),
    BECOME_A_LEGEND(11, "Become a Legend", true),
    SYSTEM(16, "System data / settings", false),
    OTHER(-1, "Unknown save type", false);

    companion object {
        fun from(code: Int): NativeSaveType = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

data class NativeHeader(
    val type: NativeSaveType,
    val versionMarker: Int,
    val declaredSize: Long,
    val headerSize: Int,
    /** The Xbox 360 profile, set for PES 2018 only; the native editor uses [pesGame]. */
    val game: GameProfile?,
    val gameEvidence: String,
    val integrity: ByteArray,
    /** The game this payload belongs to, from the version marker. */
    val pesGame: PesGame? = null
) {
    val gameLabel: String get() = pesGame?.label ?: game?.displayName ?: "Unknown PES build"
    val readable: Boolean get() = pesGame != null && type != NativeSaveType.OTHER
}

sealed class NativeProbe {
    data class Match(val header: NativeHeader) : NativeProbe()
    data class Reject(val reason: String) : NativeProbe()
}

class NativeTeam(
    val index: Int,
    val offset: Int,
    val id: Long,
    initialName: String,
    initialShort: String,
    /** Id of the staff entry bound to this club (u32 BE at record+0x1FC), or a sentinel. */
    val staffId: Long = NativeFormat.ID_NO_STAFF
) {
    /** True when the club record points at a real staff entry. */
    val hasStaff: Boolean
        get() = staffId != NativeFormat.ID_NO_STAFF && staffId != NativeFormat.ID_EMPTY && staffId != 0L

    val originalName: String = initialName
    val originalShort: String = initialShort
    var name: String = initialName
    var shortName: String = initialShort

    val isDirty: Boolean get() = name != originalName || shortName != originalShort

    fun revert() {
        name = originalName
        shortName = originalShort
    }
}

class NativePlayer(
    val index: Int,
    val offset: Int,
    val id: Long,
    initialName: String
) {
    val originalName: String = initialName
    var name: String = initialName
    val isDirty: Boolean get() = name != originalName
    fun revert() {
        name = originalName
    }
}

data class NativeVerification(
    val ok: Boolean,
    val issues: List<String>,
    val changedBytes: Int,
    val changedFields: Int,
    val detail: String
)

/**
 * One parsed native-port save file. Editing is limited to fields whose offsets were
 * verified against real backups: team name, team short name and player name.
 */
class NativeSave private constructor(
    val bytes: ByteArray,
    val header: NativeHeader,
    val teams: List<NativeTeam>,
    val players: List<NativePlayer>,
    val playerTableOffset: Int,
    val notes: List<String>
) {
    val saveType: NativeSaveType get() = header.type
    val game: GameProfile? get() = header.game
    val changedCount: Int get() = teams.count { it.isDirty } + players.count { it.isDirty }

    fun editedTeams(): List<NativeTeam> = teams.filter { it.isDirty }
    fun editedPlayers(): List<NativePlayer> = players.filter { it.isDirty }

    /**
     * The staff entry bound to [team] by the id stored at the club record, or null when the
     * club carries the "no staff" sentinel or the id is not present in the table.
     *
     * This is the only player/team association the payload actually encodes; it is resolved
     * from the stored id, never from the array index.
     */
    fun staffFor(team: NativeTeam): NativePlayer? =
        if (!team.hasStaff) null else players.firstOrNull { it.id == team.staffId }

    fun staffForTeamIndex(index: Int): NativePlayer? = teams.getOrNull(index)?.let { staffFor(it) }

    /** The club whose record points at this staff entry, or null when none does. */
    fun clubOf(staff: NativePlayer): NativeTeam? =
        teams.firstOrNull { it.hasStaff && it.staffId == staff.id }

    fun revertAll() {
        teams.forEach { it.revert() }
        players.forEach { it.revert() }
    }

    /** Rebuilds the payload. Only edited name fields are touched; every other byte is copied. */
    fun applyChanges(): ByteArray {
        val out = bytes.copyOf()
        for (team in teams) {
            if (team.name != team.originalName) {
                NativeFormat.writeText(out, team.offset + NativeFormat.TEAM_NAME, NativeFormat.TEAM_NAME_BYTES, team.name)
            }
            if (team.shortName != team.originalShort) {
                NativeFormat.writeShortName(out, team.offset + NativeFormat.TEAM_SHORT, team.shortName)
            }
        }
        for (player in players) {
            if (player.name != player.originalName) {
                NativeFormat.writeText(out, player.offset + NativeFormat.PLAYER_NAME, NativeFormat.PLAYER_NAME_BYTES, player.name)
            }
        }
        return out
    }

    /** Byte- and structure-level check of a rebuilt payload. */
    fun verify(exported: ByteArray, extraRanges: List<IntRange> = emptyList()): NativeVerification {
        val issues = ArrayList<String>()
        if (exported.size != bytes.size) {
            issues.add("Payload size changed (${bytes.size} -> ${exported.size})")
        }
        val probe = NativeFormat.probe(exported)
        if (probe !is NativeProbe.Match) {
            issues.add("Rebuilt file is no longer a native save: ${(probe as NativeProbe.Reject).reason}")
            return NativeVerification(false, issues, 0, 0, "structure rejected")
        }
        if (probe.header.type != header.type) issues.add("Save type changed to ${probe.header.type.label}")
        if (probe.header.game != header.game) issues.add("Detected game changed to ${probe.header.gameLabel}")
        if (!probe.header.integrity.contentEquals(header.integrity)) {
            issues.add("Opaque integrity block at 0x30 changed unexpectedly")
        }

        val reparsed = runCatching { parse(exported) }.getOrElse {
            issues.add("Rebuilt file cannot be re-parsed: ${it.message}")
            return NativeVerification(false, issues, 0, 0, "re-parse failed")
        }
        if (reparsed.teams.size != teams.size) {
            issues.add("Team count changed (${teams.size} -> ${reparsed.teams.size})")
        }
        if (reparsed.players.size != players.size) {
            issues.add("Player record count changed (${players.size} -> ${reparsed.players.size})")
        }
        for (team in editedTeams()) {
            val again = reparsed.teams.getOrNull(team.index) ?: continue
            if (again.name != team.name) issues.add("Team ${team.index} name did not survive (${again.name})")
            if (again.shortName != team.shortName) issues.add("Team ${team.index} short name did not survive (${again.shortName})")
        }
        for (player in editedPlayers()) {
            val again = reparsed.players.getOrNull(player.index) ?: continue
            if (again.name != player.name) issues.add("Player ${player.index} name did not survive (${again.name})")
        }

        val allowed = editedRanges() + extraRanges
        var changed = 0
        var outside = 0
        val limit = minOf(exported.size, bytes.size)
        for (i in 0 until limit) {
            if (exported[i] != bytes[i]) {
                changed++
                if (allowed.none { i in it }) outside++
            }
        }
        if (outside > 0) issues.add("$outside byte(s) changed outside the edited name fields")

        val fields = teams.sumOf { team ->
            (if (team.name != team.originalName) 1 else 0) + (if (team.shortName != team.originalShort) 1 else 0)
        } + players.count { it.name != it.originalName }
        return NativeVerification(
            ok = issues.isEmpty(),
            issues = issues,
            changedBytes = changed,
            changedFields = fields,
            detail = "${header.gameLabel} · ${header.type.label} · $fields edited field(s), $changed byte(s) rewritten"
        )
    }

    /** Byte ranges the name edits are allowed to touch, used by export verification. */
    fun editedRanges(): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        for (team in editedTeams()) {
            ranges.add((team.offset + NativeFormat.TEAM_NAME) until (team.offset + NativeFormat.TEAM_NAME + NativeFormat.TEAM_NAME_BYTES))
            ranges.add((team.offset + NativeFormat.TEAM_SHORT) until (team.offset + NativeFormat.TEAM_SHORT + NativeFormat.TEAM_SHORT_BYTES))
        }
        for (player in editedPlayers()) {
            ranges.add((player.offset + NativeFormat.PLAYER_NAME) until (player.offset + NativeFormat.PLAYER_NAME + NativeFormat.PLAYER_NAME_BYTES))
        }
        return ranges
    }

    companion object {

        /** Parses a native-port payload, or throws [SaveException] explaining why not. */
        fun parse(bytes: ByteArray): NativeSave {
            val probe = NativeFormat.probe(bytes)
            if (probe is NativeProbe.Reject) throw SaveException("Unsupported native-port save: ${probe.reason}")
            val header = (probe as NativeProbe.Match).header
            val notes = ArrayList<String>()
            notes.add(header.gameEvidence)
            notes.add("Save type byte 0x%02X -> %s".format(header.type.code and 0xFF, header.type.label))

            if (header.type == NativeSaveType.SYSTEM) {
                val expected = bytes.size - NativeFormat.HEADER_SIZE
                if (header.declaredSize != expected.toLong()) {
                    throw SaveException(
                        "Corrupted system data: header declares ${header.declaredSize} bytes but the file holds $expected."
                    )
                }
                notes.add("System data: settings only, no team or player tables")
                return NativeSave(bytes, header, emptyList(), emptyList(), -1, notes)
            }

            val teams = readTeams(bytes)
            if (teams.size < 4) {
                throw SaveException(
                    "Corrupted native save: only ${teams.size} team record(s) could be read at 0x50."
                )
            }
            notes.add("${teams.size} team records at 0x50 (stride 0x520)")

            val afterTeams = NativeFormat.TEAM_BASE + teams.size * NativeFormat.TEAM_STRIDE
            val table = findPlayerTable(bytes, afterTeams)
            val players = ArrayList<NativePlayer>()
            var tableOffset = -1
            if (table != null) {
                tableOffset = table.first
                for (index in 0 until table.second) {
                    val offset = tableOffset + index * NativeFormat.PLAYER_STRIDE
                    players.add(
                        NativePlayer(
                            index = index,
                            offset = offset,
                            id = NativeFormat.readBe32(bytes, offset + NativeFormat.PLAYER_ID),
                            initialName = NativeFormat.decodeName(
                                bytes,
                                offset + NativeFormat.PLAYER_NAME,
                                NativeFormat.PLAYER_NAME_BYTES
                            )
                        )
                    )
                }
                notes.add(
                    "%d staff record(s) at 0x%X (stride %d, %d named)".format(
                        players.size, tableOffset, NativeFormat.PLAYER_STRIDE,
                        players.count { it.name.isNotBlank() }
                    )
                )
                // A truncated or differently built career save can still hold valid club names
                // while the 632-byte table is missing or too short. Say so instead of quietly
                // presenting a career save with no staff table as complete.
                if (players.size < NativeFormat.PLAYER_MIN_EXPECTED) {
                    notes.add(
                        "Warning: only ${players.size} staff record(s) were located, fewer than the " +
                            "${NativeFormat.PLAYER_MIN_EXPECTED} expected for a ${header.gameLabel} career save; " +
                            "the file may be truncated or from a different build. Club names remain editable."
                    )
                }
            } else {
                notes.add("No staff record table located - club names are the only editable fields")
            }
            return NativeSave(bytes, header, teams, players, tableOffset, notes)
        }

        private fun readTeams(bytes: ByteArray): List<NativeTeam> {
            val teams = ArrayList<NativeTeam>()
            for (index in 0 until NativeFormat.MAX_TEAMS) {
                val offset = NativeFormat.TEAM_BASE + index * NativeFormat.TEAM_STRIDE
                if (offset + NativeFormat.TEAM_STRIDE > bytes.size) break
                val name = NativeFormat.decodeName(bytes, offset + NativeFormat.TEAM_NAME, NativeFormat.TEAM_NAME_BYTES)
                if (!NativeFormat.isPlausibleName(name)) break
                val short = NativeFormat.decodeName(bytes, offset + NativeFormat.TEAM_SHORT, 4)
                teams.add(
                    NativeTeam(
                        index = index,
                        offset = offset,
                        id = NativeFormat.readBe32(bytes, offset + NativeFormat.TEAM_ID),
                        initialName = name,
                        initialShort = short,
                        staffId = NativeFormat.readBe32(bytes, offset + NativeFormat.TEAM_STAFF)
                    )
                )
            }
            return teams
        }

        private fun signatureAt(data: ByteArray, offset: Int): Boolean {
            val signature = NativeFormat.PLAYER_SIGNATURE
            if (offset < 0 || offset + signature.size > data.size) return false
            for (i in signature.indices) {
                if (data[offset + i] != signature[i]) return false
            }
            return true
        }

        /** A name field is valid when it is a plausible name followed only by NUL padding. */
        private fun nameFieldOk(data: ByteArray, offset: Int): Boolean {
            val start = offset + NativeFormat.PLAYER_NAME
            val end = start + NativeFormat.PLAYER_NAME_BYTES
            if (end > data.size) return false
            var stop = start
            while (stop < end && data[stop] != 0.toByte()) stop++
            for (i in stop until end) if (data[i] != 0.toByte()) return false
            if (stop == start) return true
            return NativeFormat.isPlausibleName(String(data, start, stop - start, Charsets.ISO_8859_1))
        }

        private fun recordOk(data: ByteArray, offset: Int): Boolean =
            signatureAt(data, offset) && nameFieldOk(data, offset)

        /**
         * Locates the player record table: the longest run of consecutive 632-byte records
         * that carry the record signature and a NUL-padded name field. Structural only -
         * never keyed on a filename or on a hard-coded absolute offset.
         */
        private fun findPlayerTable(data: ByteArray, from: Int): Pair<Int, Int>? {
            val stride = NativeFormat.PLAYER_STRIDE
            val last = data.size - stride
            var best: Pair<Int, Int>? = null
            var offset = maxOf(from, 0)
            while (offset <= last) {
                if (!signatureAt(data, offset) || !recordOk(data, offset)) {
                    offset++
                    continue
                }
                var count = 1
                while (offset + count * stride <= last && recordOk(data, offset + count * stride)) count++
                if (count >= NativeFormat.PLAYER_MIN_RECORDS) {
                    val current = best
                    if (current == null || count > current.second) best = offset to count
                }
                // Advance one byte, never a whole record run: a false signature match before
                // the real table used to make the scan jump over the true table start, which
                // silently reported a later base and a smaller record count.
                offset++
            }
            return best
        }
    }
}
