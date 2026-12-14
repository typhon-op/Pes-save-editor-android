package com.typhon.peseditor.save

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
    val original: ByteArray,
    val allowed: List<IntRange>,
    val budget: BudgetFormat? = null,
    val expectedBudget: MlBudget.Values? = null,
    val focus: FocusFormat? = null,
    val expectedFocus: Int? = null
)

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
        val payloads: Map<String, ByteArray>
        if (archived) {
            val outcome = try {
                SaveImporter.import(exported, "export.zip")
            } catch (e: Exception) {
                return "Export stage 're-import' failed: the exported file cannot be read again " +
                    "(${e.message ?: e.javaClass.simpleName}). Nothing was published."
            }
            if (outcome !is ImportOutcome.Native) {
                return "Export stage 'detection' failed: the exported file is no longer a " +
                    "native-port backup. Nothing was published."
            }
            payloads = outcome.backup.packages.associate { it.dataPath to it.bytes }
        } else {
            if (expectations.size != 1) {
                return "Export stage 'package' failed: a single save file cannot hold " +
                    "${expectations.size} packages. Nothing was published."
            }
            payloads = mapOf(expectations.first().dataPath to exported)
        }

        for (expected in expectations) {
            val payload = payloads[expected.dataPath]
                ?: return "Export stage 'package' failed: the export no longer holds " +
                    "${expected.dataPath}. Nothing was published."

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
            if (payload.size != expected.original.size) {
                return "Export stage 'payload size' failed: ${expected.dataPath} holds " +
                    "${payload.size} byte(s), but the imported save holds " +
                    "${expected.original.size}. Nothing was published."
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
            for (i in expected.original.indices) {
                if (expected.original[i] != payload[i] &&
                    expected.allowed.none { i in it }
                ) {
                    outside++
                }
            }
            if (outside > 0) {
                return "Export stage 'byte check' failed: $outside byte(s) of " +
                    "${expected.dataPath} changed outside the edited fields. " +
                    "Nothing was published."
            }
        }
        return null
    }
}
