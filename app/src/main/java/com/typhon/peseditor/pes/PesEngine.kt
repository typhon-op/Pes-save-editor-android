package com.typhon.peseditor.pes

import com.typhon.peseditor.core.BitCursor
import com.typhon.peseditor.crypto.PesKeys

/**
 * The two supported game profiles.
 *
 * Every offset and bit position below is a line-by-line port of the reference 4ccEditor
 * decoder (pes17.cpp / pes18.cpp, zlib licence). A compiled differential harness built from
 * that same source confirmed:
 *   - player record stride  = 188 bytes  (21000 players == 0x3C3E58 - 0x78)
 *   - team record stride    = 480 bytes, team name at +152, short name at +222
 *   - roster stride         = 164 bytes (team id + 32 ids + 32 numbers)
 */
enum class GameProfile(
    val displayName: String,
    val edition: String,
    val key: ByteArray,
    val headerSize: Int,
    val playerStart: Int,
    val playerCountOffset: Int,
    val teamCountOffset: Int,
    val teamIdsStart: Int,
    val rosterStart: Int,
    val recordStride: Int
) {
    PES2018(
        displayName = "PES 2018",
        edition = "Xbox 360 - Europe",
        key = PesKeys.PES18,
        headerSize = 208,
        playerStart = 0x7C,
        playerCountOffset = 96,
        teamCountOffset = 100,
        teamIdsStart = 0x3C3E5C,
        rosterStart = 0x46FF54,
        recordStride = 188
    );

    companion object {
        const val TEAM_STRIDE = 480
        const val TEAM_NAME_OFFSET = 152
        const val TEAM_SHORT_OFFSET = 222
        const val TEAM_NAME_BYTES = 46
        const val ROSTER_STRIDE = 164
    }
}

interface PlayerLayout {
    val profile: GameProfile

    fun parsePlayers(data: ByteArray, count: Int, start: Int): List<PlayerRecord>

    fun writePlayer(data: ByteArray, record: PlayerRecord)

    fun parseTeams(data: ByteArray, count: Int, idsStart: Int, rosterStart: Int): List<TeamRecord> {
        val teams = ArrayList<TeamRecord>(count)
        for (i in 0 until count) {
            val base = idsStart + i * GameProfile.TEAM_STRIDE
            if (base < 0 || base + GameProfile.TEAM_STRIDE > data.size) break
            val id = readLe32(data, base)
            val team = TeamRecord(id)
            team.nameOffset = base + GameProfile.TEAM_NAME_OFFSET
            team.name = readString(data, team.nameOffset, GameProfile.TEAM_NAME_BYTES)
            team.shortName = readString(data, base + GameProfile.TEAM_SHORT_OFFSET, 4)
            teams.add(team)
        }
        val byId = HashMap<Long, TeamRecord>(teams.size * 2)
        for (t in teams) byId[t.id] = t
        for (i in 0 until count) {
            val base = rosterStart + i * GameProfile.ROSTER_STRIDE
            if (base < 0 || base + GameProfile.ROSTER_STRIDE > data.size) break
            val teamId = readLe32(data, base)
            val team = byId[teamId] ?: continue
            for (p in 0 until 32) team.playerIds[p] = readLe32(data, base + 4 + p * 4)
            for (n in 0 until 32) team.numbers[n] = data[base + 132 + n].toInt() and 0xFF
        }
        return teams
    }
}

internal fun readLe32(data: ByteArray, off: Int): Long {
    var v = 0L
    for (i in 0 until 4) v = v or ((data[off + i].toLong() and 0xFF) shl (8 * i))
    return v
}

internal fun readLe16(data: ByteArray, off: Int): Int =
    (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)

internal fun readString(data: ByteArray, off: Int, max: Int): String {
    if (off < 0 || off >= data.size) return ""
    // The final byte of a name field is reserved for the NUL terminator.
    var end = off
    while (end < off + max - 1 && end < data.size && data[end] != 0.toByte()) end++
    val raw = String(data, off, end - off, Charsets.UTF_8)
    return raw.filter { it.code in 32..126 || it.code > 160 }.trim()
}

internal fun writeString(data: ByteArray, off: Int, max: Int, value: String) {
    if (off < 0) return
    val bytes = value.toByteArray(Charsets.UTF_8)
    for (i in 0 until max) {
        if (off + i >= data.size) break
        data[off + i] = if (i < bytes.size && i < max - 1) bytes[i] else 0
    }
}

internal fun applyChange(data: ByteArray, ref: FieldRef, base: Int, value: Int) {
    val c = BitCursor(data, base + ref.byte)
    c.write(value, ref.bit, ref.width)
}

/** Reads a field and remembers its bit position relative to the record start. */
class Recorder(
    private val data: ByteArray,
    private val rec: PlayerRecord,
    private val refs: Array<FieldRef?>
) {
    val cursor = BitCursor(data, rec.base)

    fun field(key: String, startBit: Int, width: Int) {
        val slot = F.slot(key)
        refs[slot] = FieldRef(cursor.index - rec.base, startBit, width)
        val value = cursor.read(startBit, width)
        rec.putRaw(key, value)
        rec.putOriginal(key, value)
    }

    fun u8(key: String) = field(key, 0, 8)
    fun u16(key: String) = field(key, 0, 16)
    fun u32(key: String) = field(key, 0, 32)
    fun skip(n: Int) {
        cursor.index += n
    }
}

/** Shared write logic: only fields that differ from the parsed values are touched. */
abstract class BaseLayout : PlayerLayout {
    internal val refs = arrayOfNulls<FieldRef>(PlayerRecord.FIELD_SLOTS)
    internal var skillRefs = arrayOfNulls<FieldRef>(41)
    internal var comRefs = arrayOfNulls<FieldRef>(7)
    internal var posRefs = arrayOfNulls<FieldRef>(13)

    override fun writePlayer(data: ByteArray, record: PlayerRecord) {
        for (key in F.numericKeys) {
            val slot = F.slot(key)
            val ref = refs[slot] ?: continue
            val old = record.original[slot]
            val new = record.values[slot]
            if (new != old) applyChange(data, ref, record.base, new)
        }
        for (i in 0 until 13) {
            if (record.playable[i] != record.playableOriginal[i]) {
                posRefs.getOrNull(i)?.let { applyChange(data, it, record.base, if (record.playable[i]) 3 else 0) }
            }
        }
        for (i in 0 until 7) {
            if (record.comStyles[i] != record.comStylesOriginal[i]) {
                comRefs.getOrNull(i)?.let { applyChange(data, it, record.base, if (record.comStyles[i]) 1 else 0) }
            }
        }
        for (i in 0 until 41) {
            if (record.skills[i] != record.skillsOriginal[i]) {
                skillRefs.getOrNull(i)?.let { applyChange(data, it, record.base, if (record.skills[i]) 1 else 0) }
            }
        }
        if (record.name != record.originalName) {
            writeString(data, record.nameOffset, record.nameBytes, record.name)
        }
        if (record.shirtName != record.originalShirt) {
            writeString(data, record.shirtOffset, record.shirtBytes, record.shirtName)
        }
    }

    protected fun recordPos(rec: PlayerRecord, index: Int, ref: FieldRef, value: Int) {
        posRefs[index] = ref
        rec.playable[index] = value != 0
        rec.playableOriginal[index] = value != 0
        rec.playableCodes[index] = value
    }

    protected fun recordCom(rec: PlayerRecord, index: Int, ref: FieldRef, value: Int) {
        comRefs[index] = ref
        rec.comStyles[index] = value != 0
        rec.comStylesOriginal[index] = value != 0
    }

    protected fun recordSkill(rec: PlayerRecord, index: Int, ref: FieldRef, value: Int) {
        skillRefs[index] = ref
        rec.skills[index] = value != 0
        rec.skillsOriginal[index] = value != 0
    }

    protected fun readArrayField(rec: PlayerRecord, c: Recorder, startBit: Int, width: Int): Pair<FieldRef, Int> {
        val ref = FieldRef(c.cursor.index - rec.base, startBit, width)
        val value = c.cursor.read(startBit, width)
        return ref to value
    }
}

object Pes2018Layout : BaseLayout() {
    override val profile = GameProfile.PES2018

    override fun parsePlayers(data: ByteArray, count: Int, start: Int): List<PlayerRecord> {
        val out = ArrayList<PlayerRecord>(count)
        for (i in 0 until count) {
            val base = start + i * profile.recordStride
            if (base + profile.recordStride > data.size) break
            val rec = PlayerRecord(base)
            rec.playableRefs = posRefs
            rec.comStyleRefs = comRefs
            rec.skillRefs = skillRefs
            val c = Recorder(data, rec, refs)

            c.u32(F.ID)
            c.skip(6)
            c.u16(F.NATION)
            c.u8(F.HEIGHT)
            c.u8(F.WEIGHT)
            c.u8("gc1")
            c.u8("gc2")

            c.field(F.ATK, 0, 7)
            c.field(F.DEF, 7, 7)
            c.field(F.GK, 6, 7)
            c.field(F.DRIBBLING, 5, 7)
            c.field("fkMotion", 4, 4)
            c.field(F.FINISHING, 0, 7)
            c.field(F.LOW_PASS, 7, 7)
            c.field(F.LOFTED_PASS, 6, 7)
            c.field(F.HEADING, 5, 7)
            c.field(F.FORM, 4, 3)
            c.field("editPlayer", 7, 1)
            c.field(F.SWERVE, 0, 7)
            c.field(F.CATCHING, 7, 7)
            c.field(F.CLEARING, 6, 7)
            c.field(F.REFLEXES, 5, 7)
            c.field(F.INJURY, 4, 2)
            c.field("editBasics", 7, 1)
            c.field(F.BODY_CONTROL, 0, 7)
            c.field(F.PHYSICAL_CONTACT, 7, 7)
            c.field(F.KICKING_POWER, 6, 7)
            c.field(F.EXPLOSIVE_POWER, 5, 7)
            c.field("dribbleMotion", 4, 3)
            c.field("editRegPos", 7, 1)
            c.field(F.AGE, 0, 6)
            c.field(F.REG_POS, 6, 4)
            c.field("unknownC", 2, 1)
            c.field(F.PLAY_STYLE, 3, 5)
            c.field(F.BALL_CONTROL, 0, 7)
            c.field(F.BALL_WINNING, 7, 7)
            c.field(F.WEAK_ACC, 6, 2)
            c.field(F.JUMP, 0, 7)
            c.field("dribbleArmMotion", 7, 2)
            c.field("runArmMotion", 2, 3)
            c.field("cornerKickMotion", 5, 3)
            c.field(F.COVERAGE, 0, 7)
            c.field(F.WEAK_USE, 7, 2)

            val posBits = intArrayOf(1, 3, 5, -1, 0, 2, 4, 6, 0, 2, 4, 6)
            for (p in 0 until 12) {
                if (p == 3) {
                    c.field("editPlayPos", 7, 1)
                    continue
                }
                val (ref, value) = readArrayField(rec, c, posBits[p], 2)
                recordPos(rec, p, ref, value)
            }
            val (ref12, v12) = readArrayField(rec, c, 0, 2)
            recordPos(rec, 12, ref12, v12)
            c.field("hunchDribble", 2, 2)
            c.field("hunchRun", 4, 2)
            c.field("penaltyMotion", 6, 2)

            c.field(F.PLACE_KICKING, 0, 7)
            c.field("editAbility", 7, 1)
            c.field(F.STAMINA, 0, 7)
            val (ref3, v3) = readArrayField(rec, c, 7, 2)
            recordPos(rec, 3, ref3, v3)
            c.field(F.SPEED, 1, 7)

            c.field("editSkill", 0, 1)
            c.field("editStyle", 1, 1)
            c.field("editCom", 2, 1)
            c.field("editMotion", 3, 1)
            c.field("baseCopy", 4, 1)
            c.field(F.STRONG_FOOT, 6, 1)
            // Reference decoder steps over the remaining bits of this flags byte.
            c.cursor.index += 1

            for (s in 0 until 7) {
                val (ref, value) = readArrayField(rec, c, s, 1)
                recordCom(rec, s, ref, value)
            }
            val (sk0ref, sk0) = readArrayField(rec, c, 7, 1)
            recordSkill(rec, 0, sk0ref, sk0)
            for (s in 1 until 28) {
                val (ref, value) = readArrayField(rec, c, (s - 1) % 8, 1)
                recordSkill(rec, s, ref, value)
            }

            c.skip(1)
            rec.nameOffset = c.cursor.index
            rec.name = readString(data, rec.nameOffset, 46)
            rec.originalName = rec.name
            c.skip(46)
            rec.shirtOffset = c.cursor.index
            rec.shirtName = readString(data, rec.shirtOffset, 18)
            rec.originalShirt = rec.shirtName
            c.skip(18)
            c.skip(4)

            c.field("editFace", 0, 1)
            c.field("editHair", 1, 1)
            c.field("editPhysique", 2, 1)
            c.field("editStrip", 3, 1)
            c.field(F.BOOT, 4, 14)
            c.field(F.GLOVE, 2, 14)
            c.field("baseCopyId", 0, 32)
            c.field("neckLength", 0, 4)
            c.field("neckSize", 4, 4)
            c.field("shoulderHeight", 0, 4)
            c.field("shoulderWidth", 4, 4)
            c.field("chest", 0, 4)
            c.field("waist", 4, 4)
            c.field("armSize", 0, 4)
            c.field("armLength", 4, 4)
            c.field("thigh", 0, 4)
            c.field("calf", 4, 4)
            c.field("legLength", 0, 4)
            c.field("headLength", 4, 4)
            c.field("headWidth", 0, 4)
            c.field("headDepth", 4, 4)
            c.field("wristColourLeft", 0, 3)
            c.field("wristColourRight", 3, 3)
            c.field(F.WRIST_TAPE, 6, 2)
            c.field("spectacleColour", 0, 3)
            c.field("spectacleStyle", 3, 3)
            c.field(F.SLEEVE, 6, 2)
            c.field(F.INNERS, 0, 2)
            c.field(F.SOCKS, 2, 2)
            c.field(F.UNDERSHORTS, 4, 2)
            c.field("untucked", 6, 1)
            c.field(F.ANKLE_TAPE, 7, 1)
            c.field("gloves", 0, 1)
            c.field("glovesColour", 1, 3)
            c.skip(1)
            c.skip(22)
            c.field(F.SKIN, 0, 3)
            c.skip(1)
            c.skip(18)
            c.field(F.IRIS, 0, 4)
            c.skip(1 + 7)

            out.add(rec)
        }
        return out
    }
}
