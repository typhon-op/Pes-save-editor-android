package com.typhon.peseditor

import com.typhon.peseditor.save.CareerCalibration
import com.typhon.peseditor.save.CareerDiscovery
import com.typhon.peseditor.save.CareerEditor
import com.typhon.peseditor.save.CareerField
import com.typhon.peseditor.save.CareerFieldKind
import com.typhon.peseditor.save.CareerGroup
import com.typhon.peseditor.save.CareerMetadata
import com.typhon.peseditor.save.CareerMode
import com.typhon.peseditor.save.CareerProfile
import com.typhon.peseditor.save.FieldConfidence
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativeSave
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for the career layer: package metadata, the controlled-comparison
 * calibration, the field editor (bounds, neighbours, undo, verification) and runtime
 * resolution of the career club / career player.
 */
class CareerEditingTest {

    // ---------------------------------------------------------------- builders

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putBe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * (3 - i))) and 0xFF).toByte()
    }

    private fun putText(target: ByteArray, offset: Int, width: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        for (i in 0 until width) target[offset + i] = 0
        System.arraycopy(bytes, 0, target, offset, minOf(bytes.size, width - 1))
    }

    private fun nativeSave(type: Int = 10, version: Int = 80, playerNames: List<String> = emptyList()): ByteArray {
        val teams = 8
        val players = maxOf(30, playerNames.size)
        val teamEnd = 0x50 + teams * NativeFormat.TEAM_STRIDE
        val playerBase = teamEnd + 0x200
        val size = playerBase + players * NativeFormat.PLAYER_STRIDE + 0x200
        val out = ByteArray(size)
        putLe32(out, 0, type)
        putBe32(out, 4, 0x50)
        putBe32(out, 8, size - 0x50)
        putBe32(out, 0x0C, 10_000)
        putLe32(out, 0x20, version)
        for (i in 0 until 32) out[0x30 + i] = (i * 7 + 1).toByte()
        for (i in 0 until teams) {
            val base = 0x50 + i * NativeFormat.TEAM_STRIDE
            putBe32(out, base, 1000 + i)
            putText(out, base + 4, 46, if (i == 0) "ARSENAL FC" else "TEAM ${i + 1}")
            putText(out, base + 0x4A, 4, "T${i + 1}")
            out[base + 0x4A + 4] = 0xFF.toByte()
            out[base + 0x4A + 5] = 0xFF.toByte()
        }
        for (i in 0 until players) {
            val base = playerBase + i * NativeFormat.PLAYER_STRIDE
            System.arraycopy(NativeFormat.PLAYER_SIGNATURE, 0, out, base, NativeFormat.PLAYER_SIGNATURE.size)
            val name = playerNames.getOrNull(i) ?: "PLAYER ${i + 1}"
            putText(out, base + NativeFormat.PLAYER_NAME, 46, name)
        }
        return out
    }

    private fun tailOffset(save: ByteArray, index: Int): Int = save.size - 0x100 - index

    private fun inf(title: String, vararg lines: String): ByteArray {
        val out = ByteArray(128 * (1 + lines.size.coerceAtLeast(1)))
        val titleBytes = title.toByteArray()
        System.arraycopy(titleBytes, 0, out, 0, titleBytes.size)
        lines.forEachIndexed { index, line ->
            val bytes = line.toByteArray()
            System.arraycopy(bytes, 0, out, 128 * (index + 1), bytes.size)
        }
        return out
    }

    // ---------------------------------------------------------------- metadata

    @Test
    fun `package description yields club league and season`() {
        val meta = CareerMetadata.parse(inf("Master League", "ARSENAL FC / English League", "01/08/2016", "English League"))
        assertNotNull(meta)
        assertEquals("Master League", meta!!.title)
        assertEquals("ARSENAL FC", meta.club)
        assertEquals("English League", meta.league)
        assertEquals("01/08/2016", meta.seasonDate)
        assertNull(meta.playerName)
    }

    @Test
    fun `become a legend description yields the career player`() {
        val meta = CareerMetadata.parse(inf("Become a Legend", "S. AGÜERO", "MAN BLUE / English League", "1/8/2016"))
        assertNotNull(meta)
        assertEquals("S. AGÜERO", meta!!.playerName)
        assertEquals("MAN BLUE", meta.club)
        assertEquals("1/8/2016", meta.seasonDate)
    }

    // ---------------------------------------------------------------- discovery

    @Test
    fun `career player is resolved by name from the real player table`() {
        val bytes = nativeSave(type = 11, playerNames = listOf("PLAYER A", "S. AGUERO", "PLAYER B"))
        val save = NativeSave.parse(bytes)
        val meta = CareerMetadata.parse(inf("Become a Legend", "S. AGÜERO", "MAN BLUE / English League"))

        val player = CareerDiscovery.careerPlayer(save, meta)
        assertNotNull("career player should resolve through the accent difference", player)
        assertEquals("S. AGUERO", player!!.name)

        val discovered = CareerDiscovery.discoveredFields(save, meta)
        assertEquals(1, discovered.size)
        assertEquals(CareerFieldKind.TEXT, discovered[0].kind)
        assertEquals(FieldConfidence.VERIFIED, discovered[0].confidence)
        assertEquals(player.offset + NativeFormat.PLAYER_NAME, discovered[0].offset)
    }

    @Test
    fun `career club is resolved from the description`() {
        val save = NativeSave.parse(nativeSave())
        val meta = CareerMetadata.parse(inf("Master League", "ARSENAL FC / English League", "01/08/2016"))
        val club = CareerDiscovery.careerClub(save, meta)
        assertNotNull(club)
        assertEquals("ARSENAL FC", club!!.name)
    }

    // ---------------------------------------------------------------- calibration

    @Test
    fun `controlled comparison finds the single changed value`() {
        val baseline = nativeSave()
        val changed = baseline.copyOf()
        val offset = tailOffset(baseline, 0)
        putLe32(changed, offset, 25_000_000)

        val changes = CareerCalibration.changes(baseline, changed)
        assertEquals(1, changes.size)
        assertEquals(offset, changes[0].offset)
        // A little-endian u32 written over zeroes differs in all four of its bytes.
        assertEquals(4, changes[0].length)

        val proposals = CareerCalibration.proposals(baseline, changed)
        assertEquals(1, proposals.size)
        assertEquals(offset, proposals[0].offset)
        assertEquals(CareerFieldKind.U32, proposals[0].kind)
        assertEquals(25_000_000L, proposals[0].after)
        assertEquals(0L, proposals[0].before)
    }

    @Test
    fun `calibration rejects a mismatched save pair`() {
        val a = NativeSave.parse(nativeSave(type = 10))
        val b = NativeSave.parse(nativeSave(type = 11))
        val rejection = CareerCalibration.validatePair(a, b)
        assertNotNull("different save types must be rejected", rejection)

        val identical = CareerCalibration.analyse(a, NativeSave.parse(nativeSave(type = 10)), a.game)
        assertTrue(identical is CareerCalibration.Result.Rejected)
    }

    @Test
    fun `binding a calibration stores the diff offset not a constant`() {
        val profile = CareerProfile.empty(null, CareerMode.MASTER_LEAGUE)
        val field = CareerCalibration.bind(
            CareerCalibration.Role.ML_TRANSFER_FUNDS,
            CareerCalibration.Proposal(0x1234, 4, CareerFieldKind.U32, 1_000, 2_000, null, null, "test")
        )
        assertEquals(0x1234, field.offset)
        assertEquals(FieldConfidence.VERIFIED, field.confidence)
        val updated = CareerCalibration.withField(profile, field)
        assertEquals(1, updated.fields.size)
        assertEquals(0x1234, updated.fields[0].offset)
    }

    // ---------------------------------------------------------------- editing

    private fun moneyProfile(save: ByteArray): CareerProfile = CareerProfile(
        game = null,
        mode = CareerMode.MASTER_LEAGUE,
        fields = listOf(
            CareerField(
                id = "ml.transferFunds",
                label = "Transfer funds",
                group = CareerGroup.FINANCE,
                kind = CareerFieldKind.U32,
                offset = tailOffset(save, 0),
                size = 4,
                min = 0,
                max = 99_999_999_900L,
                confidence = FieldConfidence.VERIFIED,
                currency = true
            ),
            CareerField(
                id = "ml.managerName",
                label = "Manager name",
                group = CareerGroup.IDENTITY,
                kind = CareerFieldKind.TEXT,
                offset = tailOffset(save, 0x20),
                size = 16,
                confidence = FieldConfidence.VERIFIED
            )
        ),
        source = "test"
    )

    @Test
    fun `career edits write only their own bytes and survive verification`() {
        val bytes = nativeSave()
        val save = NativeSave.parse(bytes)
        val editor = CareerEditor(bytes, moneyProfile(bytes), save)

        assertNull(editor.state("ml.transferFunds")!!.setNumber(0, 42_000_000))
        assertNull(editor.state("ml.managerName")!!.setText("L. HOUCINE"))
        assertEquals(2, editor.changedCount)

        val exported = editor.apply()
        assertEquals(bytes.size, exported.size)

        val check = editor.verify(exported)
        assertTrue("verification should pass: ${check.issues}", check.ok)
        assertEquals(2, check.changedFields)

        // Re-read the produced payload and confirm both values.
        val reread = CareerEditor(exported, moneyProfile(bytes), NativeSave.parse(exported))
        assertEquals(42_000_000L, reread.state("ml.transferFunds")!!.value())
        assertEquals("L. HOUCINE", reread.state("ml.managerName")!!.textValue())

        // Neighbouring bytes are untouched.
        val money = tailOffset(bytes, 0)
        val name = tailOffset(bytes, 0x20)
        for (i in 0 until 16) {
            if (money + i !in money..(money + 3)) {
                assertEquals("byte $i after funds", bytes[money + i], exported[money + i])
            }
        }
        for (i in 0 until 32) {
            if (name + i !in name..(name + 15)) {
                assertEquals("byte $i before name", bytes[name + i], exported[name + i])
            }
        }
        // Integrity block preserved.
        assertArrayEquals(
            bytes.copyOfRange(0x30, 0x50),
            exported.copyOfRange(0x30, 0x50)
        )
    }

    @Test
    fun `a career no-op export is byte identical`() {
        val bytes = nativeSave()
        val editor = CareerEditor(bytes, moneyProfile(bytes), NativeSave.parse(bytes))
        val exported = editor.apply()
        assertArrayEquals(bytes, exported)
        assertTrue(editor.verify(exported).ok)
    }

    @Test
    fun `out of range values are refused instead of clamped silently`() {
        val bytes = nativeSave()
        val editor = CareerEditor(bytes, moneyProfile(bytes), NativeSave.parse(bytes))
        val state = editor.state("ml.transferFunds")!!
        assertNotNull(state.setNumber(0, 99_999_999_901L))
        assertNotNull(state.setNumber(0, -1L))
        assertNull(state.setNumber(0, 12L))
        assertEquals(12L, state.value())
        // Text that does not fit the field is refused too.
        assertNotNull(editor.state("ml.managerName")!!.setText("X".repeat(20)))
    }

    @Test
    fun `undo restores the previous value`() {
        val bytes = nativeSave()
        val editor = CareerEditor(bytes, moneyProfile(bytes), NativeSave.parse(bytes))
        val state = editor.state("ml.transferFunds")!!
        editor.recordUndo(state)
        state.setNumber(0, 5_000_000)
        assertEquals(5_000_000L, state.value())
        assertEquals("Transfer funds", editor.undoLast())
        assertEquals(0L, state.value())
        assertFalse(editor.canUndo)
    }
}
