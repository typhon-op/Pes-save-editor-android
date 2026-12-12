package com.typhon.peseditor

import com.typhon.peseditor.pes.F
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.pes.Pes2018Layout
import com.typhon.peseditor.pes.PlayerLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Differential test against the reference implementation.
 *
 * src/test/resources/pes1X_expected.txt was produced by compiling the original 4ccEditor
 * decoder (pes17.cpp / pes18.cpp) and running it over pes1X_data.bin. Every field the
 * Android editor exposes is compared value-by-value with that reference output.
 */
class PesLayoutTest {

    private fun resource(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()

    private fun hexToString(hex: String): String {
        if (hex.isEmpty()) return ""
        val out = StringBuilder()
        var i = 0
        while (i + 1 < hex.length) {
            val b = hex.substring(i, i + 2).toInt(16)
            if (b == 0) break
            // Same printable filter the production reader applies.
            if (b >= 32 && (b < 127 || b > 160)) out.append(b.toChar())
            i += 2
        }
        return out.toString()
    }

    private fun layoutOf(profile: GameProfile): PlayerLayout = Pes2018Layout

    private fun verify(profile: GameProfile, dataName: String, expectedName: String) {
        val data = resource(dataName)
        val lines = String(resource(expectedName), Charsets.UTF_8).trim().lines()
        val layout = layoutOf(profile)
        val players = layout.parsePlayers(data, lines.size, profile.playerStart)
        assertEquals(lines.size, players.size)

        for ((index, line) in lines.withIndex()) {
            val f = line.split("|")
            val p = players[index]

            val numericKeys = listOf(
                F.ID, F.NATION, F.HEIGHT, F.WEIGHT, F.AGE, F.REG_POS, F.PLAY_STYLE, F.ATK, F.DEF,
                F.GK, F.DRIBBLING, F.BALL_CONTROL, F.BALL_WINNING, F.LOW_PASS, F.LOFTED_PASS,
                F.FINISHING, F.HEADING, F.PLACE_KICKING, F.SWERVE, F.SPEED, F.EXPLOSIVE_POWER,
                F.JUMP, F.PHYSICAL_CONTACT, F.BODY_CONTROL, F.STAMINA, F.KICKING_POWER, F.CATCHING,
                F.CLEARING, F.REFLEXES, F.COVERAGE, F.INJURY, F.WEAK_ACC, F.WEAK_USE, F.FORM,
                F.STRONG_FOOT
            )
            for ((i, key) in numericKeys.withIndex()) {
                assertEquals("$profile record $index field $key", f[i].toInt(), p.get(key))
            }
            for (i in 0 until 13) {
                assertEquals("$profile record $index playable $i", f[35 + i].toInt(), p.playableCode(i))
            }
            assertEquals("$profile record $index skills", f[48], p.skills.joinToString("") { if (it) "1" else "0" })
            assertEquals("$profile record $index com", f[49], p.comStyles.joinToString("") { if (it) "1" else "0" })
            assertEquals("$profile record $index name", hexToString(f[50]), p.name)
            assertEquals("$profile record $index shirt", hexToString(f[51]), p.shirtName)
            if (profile == GameProfile.PES2018) {
                assertEquals("$profile boot", f[52].toLong(), p.get(F.BOOT).toLong())
                assertEquals("$profile glove", f[53].toLong(), p.get(F.GLOVE).toLong())
                assertEquals("$profile skin", f[54].toInt(), p.get(F.SKIN))
                assertEquals("$profile iris", f[55].toInt(), p.get(F.IRIS))
            }
        }
    }

    @Test
    fun `PES 2018 records match the reference decoder`() {
        verify(GameProfile.PES2018, "pes18_data.bin", "pes18_expected.txt")
    }

    @Test
    fun `record stride is the real 188 byte geometry`() {
        assertEquals(188, GameProfile.PES2018.recordStride)
        assertEquals(0x3C3E5C - 0x7C, 21000 * 188)
    }

    @Test
    fun `write is byte-identical when nothing changed`() {
        for ((profile, name) in listOf(
            GameProfile.PES2018 to "pes18_data.bin"
        )) {
            val data = resource(name)
            val layout = layoutOf(profile)
            val copy = data.copyOf()
            val players = layout.parsePlayers(copy, 3, profile.playerStart)
            players.forEach { layout.writePlayer(copy, it) }
            assertTrue("$profile round-trip changed bytes", data.contentEquals(copy))
        }
    }

    @Test
    fun `edited fields persist and reload`() {
        val data = resource("pes18_data.bin")
        val layout = Pes2018Layout
        val p = layout.parsePlayers(data, 1, GameProfile.PES2018.playerStart)[0]
        p.set(F.SPEED, 95)
        p.set(F.AGE, 21)
        p.name = "TYPHON LHOUCINE"
        p.skills[0] = !p.skills[0]
        layout.writePlayer(data, p)

        val reloaded = layout.parsePlayers(data, 1, GameProfile.PES2018.playerStart)[0]
        assertEquals(95, reloaded.get(F.SPEED))
        assertEquals(21, reloaded.get(F.AGE))
        assertEquals("TYPHON LHOUCINE", reloaded.name)
        assertEquals(p.skills[0], reloaded.skills[0])
    }
}
