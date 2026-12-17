package com.typhon.peseditor.save

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * One package an exported backup must still hold, with the values that must read back and the
 * bytes the edit is allowed to touch.
 *
 * [original] is the imported payload, never the working copy, so the byte check proves that the
 * export kept every unrelated byte of the file the user selected.
 */
class ExportExpectation(
    val game: PesGame,
    val saveType: NativeSaveType,
    val dataPath: String,
    original: ByteArray? = null,
    val allowed: List<IntRange>,
    val budget: BudgetFormat? = null,
    val expectedBudget: MlBudget.Values? = null,
    val focus: FocusFormat? = null,
    val expectedFocus: Int? = null,
    private val originalLoader: (() -> ByteArray)? = null
) {
    private val storedOriginal: ByteArray? = original

    /** The imported payload, loaded on demand so many careers are not all in the heap. */
    val original: ByteArray
        get() = originalLoader?.invoke() ?: storedOriginal ?: ByteArray(0)
}

/**
 * Re-imports an export and checks it stage by stage. Returns null when every stage passed, or a
 * message that names the stage that failed.
 *
 * The stages are: the produced bytes are a readable archive again (a bare payload is checked
 * directly), the expected package is present, the save is still detected as the same game and
 * save type, the payload size is unchanged, the edited values read back exactly, and no byte
 * outside the edited fields moved. A message always says which of those failed, so a refusal is
 * never a generic error.
 */
object ExportCheck {

    fun verify(exported: ByteArray, expectations: List<ExportExpectation>): String? {
        if (expectations.isEmpty()) {
            return "Export stage 're-import' failed: no edited package was tracked, so nothing " +
                "was published."
        }

        // A backup imported as a ZIP is exported as a ZIP and must re-import as one. A bare
        // data.bin was imported under the user's own file name, so it is checked directly
        // instead of being re-imported under a name it never had.
        val archived = SaveImporter.isZip(exported)
        if (!archived) {
            if (expectations.size != 1) {
                return "Export stage 'package' failed: a single save file cannot hold " +
                    "${expectations.size} packages. Nothing was published."
            }
            return checkPayload(expectations.first(), exported)
        }

        // Stream the exported archive one entry at a time. Only the payload that belongs to a
        // tracked career is read into memory, so 20 ML and 20 BL saves are not all loaded at once.
        val byPath = expectations.associateBy { it.dataPath }
        val seen = HashSet<String>()
        try {
            ZipInputStream(ByteArrayInputStream(exported)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    val expected = byPath[name]
                    if (expected != null && !entry.isDirectory) {
                        val payload = zip.readBytes()
                        seen.add(name)
                        checkPayload(expected, payload)?.let { return it }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            return "Export stage 're-import' failed: the exported file cannot be read again " +
                "(${e.message ?: e.javaClass.simpleName}). Nothing was published."
        }
        for (expected in expectations) {
            if (expected.dataPath !in seen) {
                return "Export stage 'package' failed: the export no longer holds " +
                    "${expected.dataPath}. Nothing was published."
            }
        }
        return null
    }

    private fun checkPayload(expected: ExportExpectation, payload: ByteArray): String? {
        val save = try {
            NativeSave.parse(payload)
        } catch (e: Exception) {
            return "Export stage 'detection' failed: ${expected.dataPath} is not a " +
                "native-port save any more (${e.message}). Nothing was published."
        }
        if (save.header.pesGame != expected.game) {
            val found = save.header.pesGame?.label ?: "an unknown game"
            return "Export stage 'game detection' failed: the export reads back as $found, " +
                "but ${expected.game.label} was edited. Nothing was published."
        }
        if (save.saveType != expected.saveType) {
            return "Export stage 'save type' failed: the export reads back as " +
                "${save.saveType.label}, but ${expected.saveType.label} was edited. " +
                "Nothing was published."
        }
        val original = expected.original
        if (payload.size != original.size) {
            return "Export stage 'payload size' failed: ${expected.dataPath} holds " +
                "${payload.size} byte(s), but the imported save holds " +
                "${original.size}. Nothing was published."
        }

        expected.expectedBudget?.let { want ->
            val format = expected.budget
                ?: return "Export stage 'budget' failed: no ${expected.game.label} budget " +
                    "layout was given for ${expected.dataPath}."
            val got = format.read(payload)
                ?: return "Export stage 'budget read' failed: the exported salary and " +
                    "transfer block was not recognised. Nothing was published."
            if (got.transfer != want.transfer) {
                return "Export stage 'transfer budget' failed: the export reads " +
                    "back as ${got.transfer}, but ${want.transfer} was written. " +
                    "Nothing was published."
            }
            if (got.salaryCap != want.salaryCap) {
                return "Export stage 'salary budget' failed: the export reads " +
                    "back as ${got.salaryCap}, but ${want.salaryCap} was written. " +
                    "Nothing was published."
            }
        }

        expected.expectedFocus?.let { want ->
            val format = expected.focus
                ?: return "Export stage 'focus points' failed: no ${expected.game.label} " +
                    "focus layout was given for ${expected.dataPath}."
            val got = format.read(payload)
                ?: return "Export stage 'focus points read' failed: the exported focus " +
                    "points block was not recognised. Nothing was published."
            if (got.focusPoints != want) {
                return "Export stage 'focus points' failed: the export reads " +
                    "back as ${got.focusPoints}, but $want were written. " +
                    "Nothing was published."
            }
        }

        var outside = 0
        for (i in original.indices) {
            if (original[i] != payload[i] && expected.allowed.none { i in it }) {
                outside++
            }
        }
        if (outside > 0) {
            return "Export stage 'byte check' failed: $outside byte(s) of " +
                "${expected.dataPath} changed outside the edited fields. " +
                "Nothing was published."
        }
        return null
    }
}
