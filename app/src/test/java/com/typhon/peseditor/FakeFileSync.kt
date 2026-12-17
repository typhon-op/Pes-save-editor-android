package com.typhon.peseditor

import com.typhon.peseditor.save.FileSyncEngine
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SyncFailureException
import java.io.File

/**
 * Test double for [FileSyncEngine] that can fail at an exact file operation.
 *
 * The predicates receive the file name or directory so a test can fail the first, a later or a
 * specific temporary file without touching the real filesystem semantics.
 */
class FakeFileSync : FileSyncEngine {

    var failWrite: ((File) -> Boolean)? = null
    var failReplace: ((File, File) -> Boolean)? = null
    var failSyncDirectory: ((File) -> Boolean)? = null
    var beforeWrite: ((File) -> Unit)? = null

    val written = ArrayList<String>()
    val replaced = ArrayList<String>()
    val synced = ArrayList<String>()

    override fun writeDurable(file: File, bytes: ByteArray) {
        beforeWrite?.invoke(file)
        if (failWrite?.invoke(file) == true) throw SaveException("injected write failure: ${file.name}")
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        written.add(file.name)
    }

    override fun syncDirectory(dir: File): Boolean {
        if (failSyncDirectory?.invoke(dir) == true) {
            throw SyncFailureException("injected directory sync failure: ${dir.name}")
        }
        synced.add(dir.absolutePath)
        return true
    }

    override fun replace(source: File, target: File): Boolean {
        if (failReplace?.invoke(source, target) == true) {
            throw SaveException("injected replace failure: ${source.name}")
        }
        if (target.exists() && !target.delete()) {
            throw SaveException("could not delete ${target.name}")
        }
        if (!source.renameTo(target)) throw SaveException("rename failed: ${source.name}")
        replaced.add("${source.name}->${target.name}")
        return true
    }
}
