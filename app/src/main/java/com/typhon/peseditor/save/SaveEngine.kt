package com.typhon.peseditor.save

import com.typhon.peseditor.crypto.PesCrypt
import com.typhon.peseditor.crypto.PesSave
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.pes.Pes2018Layout
import com.typhon.peseditor.pes.PlayerLayout
import com.typhon.peseditor.pes.PlayerRecord
import com.typhon.peseditor.pes.TeamRecord
import com.typhon.peseditor.pes.readLe16
import com.typhon.peseditor.pes.readLe32
import com.typhon.peseditor.stfs.StfsFile
import com.typhon.peseditor.stfs.StfsPackage
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** Result of decrypting and identifying a save payload. */
data class DecodedSave(
    val profile: GameProfile,
    val container: PesSave,
    val confidence: Int,
    val notes: List<String>
)

data class DetectionScore(val profile: GameProfile, val score: Int, val notes: List<String>)

object SaveDetector {

    fun decrypt(bytes: ByteArray): List<DecodedSave> {
        val results = ArrayList<DecodedSave>(2)
        for (profile in GameProfile.entries) {
            val attempt = runCatching { PesCrypt.decrypt(bytes, profile.key, profile.headerSize) }
            attempt.onSuccess { save ->
                val score = score(save.data, profile)
                results.add(DecodedSave(profile, save, score.score, score.notes))
            }
        }
        return results.sortedByDescending { it.confidence }
    }

    /** Structural plausibility of a decrypted PES data block for a given profile. */
    fun score(data: ByteArray, profile: GameProfile): DetectionScore {
        val notes = ArrayList<String>()
        if (data.size < profile.teamCountOffset + 4) {
            return DetectionScore(profile, 0, listOf("Data block too small"))
        }
        val players = readLe16(data, profile.playerCountOffset)
        val teams = readLe16(data, profile.teamCountOffset)
        var score = 0

        if (players in 5000..40000) score += 35 else notes.add("Player count $players outside expected range")
        if (teams in 100..5000) score += 20 else notes.add("Team count $teams outside expected range")

        val playerEnd = profile.playerStart.toLong() + players.toLong() * profile.recordStride
        if (playerEnd <= data.size) score += 20 else notes.add("Player table overruns the data block")
        val teamEnd = profile.teamIdsStart.toLong() + teams.toLong() * 480L
        if (teamEnd <= data.size) score += 10 else notes.add("Team table overruns the data block")

        // Sample the first records: real entries carry a non-zero id and a readable name.
        var readable = 0
        val sample = minOf(40, players)
        for (i in 0 until sample) {
            val base = profile.playerStart + i * profile.recordStride
            if (base + profile.recordStride > data.size) break
            val id = readLe32(data, base)
            if (id in 1..50_000_000) readable++
        }
        if (sample > 0) {
            val ratio = readable.toDouble() / sample
            score += (ratio * 15).toInt()
            if (ratio < 0.9) notes.add("Only ${(ratio * 100).toInt()}% of sampled records look valid")
        }
        return DetectionScore(profile, score, notes)
    }

    /**
     * Full import pipeline: STFS package, ZIP archive or raw payload.
     */
    fun load(bytes: ByteArray, fileName: String): LoadedSave {
        if (StfsPackage.isStfs(bytes)) {
            val packageBytes = bytes.copyOf()
            val stfs = StfsPackage.parse(packageBytes)
            val file = stfs.findFile { it.atRoot && it.name.startsWith("EDIT", true) }
                ?: stfs.files.filter { !it.isDirectory && it.size > 0 }.maxByOrNull { it.size }
                ?: throw SaveException("The Xbox 360 package contains no files.")
            val inner = stfs.readFile(file)
            val decoded = bestDecoding(inner, file.name)
            return LoadedSave(decoded, packageBytes, stfs, file, SaveSource.XBOX360_PACKAGE, fileName)
        }

        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val entries = readZip(bytes)
            if (entries.isEmpty()) throw SaveException("The ZIP archive is empty.")
            var lastError: Exception? = null
            for ((name, content) in entries) {
                try {
                    val decoded = bestDecoding(content, name)
                    return LoadedSave(decoded, content, null, null, SaveSource.ZIP_ENTRY, "$fileName::$name")
                } catch (e: Exception) {
                    lastError = e
                }
            }
            throw SaveException("No PES save found inside the archive. ${lastError?.message ?: ""}")
        }

        val decoded = bestDecoding(bytes, fileName)
        return LoadedSave(decoded, bytes.copyOf(), null, null, SaveSource.RAW_FILE, fileName)
    }

    private fun bestDecoding(payload: ByteArray, name: String): DecodedSave {
        val candidates = decrypt(payload)
        if (candidates.isEmpty()) {
            throw SaveException(
                "This file is not a readable PES 2018 save. The header could not be decrypted " +
                    "with either game key."
            )
        }
        val best = candidates.first()
        if (best.confidence < 55) {
            throw SaveException(
                "Decryption succeeded but the content does not match a PES 2018 edit payload " +
                    "(${best.confidence}% confidence). It may be a career or system save that uses a " +
                    "different internal layout."
            )
        }
        return best
    }

    private fun readZip(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            var guard = 0
            while (entry != null && guard++ < 64) {
                if (!entry.isDirectory && entry.size < 256L * 1024 * 1024) {
                    val content = zip.readBytes()
                    if (content.isNotEmpty()) out.add(entry.name to content)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return out
    }
}

enum class SaveSource { XBOX360_PACKAGE, ZIP_ENTRY, RAW_FILE }

open class SaveException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class LoadedSave(
    val decoded: DecodedSave,
    val originalBytes: ByteArray,
    val stfs: StfsPackage?,
    val stfsFile: StfsFile?,
    val source: SaveSource,
    val displayName: String
)

/** Parsed player/team database over a decrypted data block. */
class PesDatabase(val profile: GameProfile, val data: ByteArray) {
    val layout: PlayerLayout = Pes2018Layout
    val playerCount: Int = readLe16(data, profile.playerCountOffset)
    val teamCount: Int = readLe16(data, profile.teamCountOffset)
    val players: List<PlayerRecord>
    val teams: List<TeamRecord>

    init {
        players = layout.parsePlayers(data, playerCount.coerceAtMost(40000), profile.playerStart)
        teams = layout.parseTeams(data, teamCount.coerceAtMost(6000), profile.teamIdsStart, profile.rosterStart)
        val byId = players.associateBy { it.get(com.typhon.peseditor.pes.F.ID).toLong() }
        for (team in teams) {
            for (pid in team.playerIds) {
                if (pid == 0L) continue
                byId[pid]?.let { it._club = team }
            }
        }
    }

    fun dirtyPlayers(): List<PlayerRecord> = players.filter { it.isDirty() }

    fun changesCount(): Int = dirtyPlayers().size

    /** Writes every modified record back into the data block. */
    fun applyChanges(): Int {
        var count = 0
        for (p in players) {
            if (p.isDirty()) {
                layout.writePlayer(data, p)
                count++
            }
        }
        return count
    }

    fun findPlayer(id: Long): PlayerRecord? = players.firstOrNull { it.get(com.typhon.peseditor.pes.F.ID).toLong() == id }
}

/** An editing session over one opened save: rebuild, verify, compare. */
class EditSession(val loaded: LoadedSave) {
    val profile: GameProfile = loaded.decoded.profile
    val container: PesSave = loaded.decoded.container
    val database: PesDatabase = PesDatabase(profile, container.data)

    val isStfs: Boolean get() = loaded.stfs != null

    /** Rebuilds the export bytes (encrypted payload, or the full re-hashed package). */
    fun buildExport(): ByteArray {
        val applied = database.applyChanges()
        val payload = PesCrypt.encrypt(container, profile.key)
        val stfs = loaded.stfs
        val file = loaded.stfsFile
        if (stfs != null && file != null) {
            val packageBytes = stfs.bytes.copyOf()
            val target = StfsPackage.parse(packageBytes)
            val targetFile = target.files.firstOrNull { it.name == file.name && it.size == file.size }
                ?: throw SaveException("The original package file is no longer present.")
            target.writeFile(targetFile, payload)
            return packageBytes
        }
        require(applied >= 0)
        return payload
    }

    /** Round-trip verification of the produced bytes. */
    fun verify(exported: ByteArray): ExportVerification {
        val issues = ArrayList<String>()
        val payload: ByteArray
        var rehashed = false
        if (StfsPackage.isStfs(exported)) {
            val stfs = runCatching { StfsPackage.parse(exported) }.getOrElse {
                return ExportVerification(false, listOf("Exported package could not be parsed: ${it.message}"))
            }
            val verification = runCatching { stfs.verifyHashes() }.getOrNull()
            rehashed = verification?.isValid == true
            if (verification != null && !verification.isValid) {
                issues.add("${verification.blocksBad} STFS hash block(s) failed verification")
            }
            val file = stfs.findFile { it.name == loaded.stfsFile?.name }
                ?: return ExportVerification(false, listOf("Exported package lost its data file"))
            payload = runCatching { stfs.readFile(file) }.getOrElse {
                return ExportVerification(false, listOf("Exported package file unreadable: ${it.message}"))
            }
        } else {
            payload = exported
        }

        val reopened = runCatching { PesCrypt.decrypt(payload, profile.key, profile.headerSize) }.getOrElse {
            return ExportVerification(false, listOf("Re-encrypted payload cannot be decrypted again: ${it.message}"))
        }
        val originalData = container.data
        if (reopened.data.size != originalData.size) {
            issues.add("Payload size changed (${originalData.size} -> ${reopened.data.size})")
        }
        val identical = reopened.data.contentEquals(originalData)
        if (!identical) issues.add("Reopened payload differs from the edited working copy")

        val reopenedDb = runCatching { PesDatabase(profile, reopened.data) }.getOrNull()
        if (reopenedDb == null) {
            issues.add("Reopened payload could not be re-parsed")
        } else {
            var mismatched = 0
            for (record in database.players.filter { it.isDirty() }) {
                val again = reopenedDb.findPlayer(record.get(com.typhon.peseditor.pes.F.ID).toLong())
                if (again == null) { mismatched++; continue }
                if (again.name != record.name) mismatched++
                for (key in com.typhon.peseditor.pes.F.numericKeys) {
                    if (again.get(key) != record.get(key)) mismatched++
                }
            }
            if (mismatched > 0) issues.add("$mismatched edited value(s) did not survive the round trip")
        }
        return ExportVerification(issues.isEmpty(), issues, rehashed)
    }
}

data class ExportVerification(
    val ok: Boolean,
    val issues: List<String>,
    val stfsHashesValid: Boolean = false
)

/** Byte-level comparison between the imported original and the current working state. */
object SaveComparator {

    data class DiffRegion(val offset: Int, val length: Int)

    data class Report(
        val identical: Boolean,
        val diffBytes: Int,
        val regions: List<DiffRegion>,
        val fieldChanges: List<String>
    )

    fun compare(original: ByteArray, modified: ByteArray, database: PesDatabase?): Report {
        if (original.contentEquals(modified)) {
            return Report(true, 0, emptyList(), emptyList())
        }
        val regions = ArrayList<DiffRegion>()
        var diffs = 0
        var start = -1
        var run = 0
        val max = minOf(original.size, modified.size)
        for (i in 0 until max) {
            if (original[i] != modified[i]) {
                diffs++
                if (start < 0) start = i
                run++
            } else if (start >= 0) {
                regions.add(DiffRegion(start, run))
                start = -1
                run = 0
            }
        }
        if (start >= 0) regions.add(DiffRegion(start, run))
        val fieldChanges = database?.dirtyPlayers()?.flatMap { p ->
            p.numericChanges().map { "${p.displayName()}: ${it.label} ${it.oldValue} → ${it.newValue}" } +
                p.stringChanges().map { "${p.displayName()}: ${it.label} '${it.oldValue}' → '${it.newValue}'" } +
                p.skillChanges().map { "${p.displayName()}: skill ${it.label} ${if (it.newValue == 1) "on" else "off"}" } +
                p.comStyleChanges().map { "${p.displayName()}: COM ${it.label} ${if (it.newValue == 1) "on" else "off"}" }
        } ?: emptyList()
        return Report(false, diffs, regions, fieldChanges)
    }
}
