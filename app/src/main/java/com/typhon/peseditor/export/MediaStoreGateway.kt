package com.typhon.peseditor.export

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import java.io.InputStream
import java.io.OutputStream

/** MediaStore implementation of [MediaGateway]. Android 10 (API 29) and later only. */
class MediaStoreGateway(private val context: Context) : MediaGateway {

    private val resolver = context.contentResolver
    private val collection: Uri =
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun insertPending(displayName: String, mimeType: String, size: Long): String? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, MediaExport.FOLDER)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return resolver.insert(collection, values)?.toString()
    }

    override fun write(uri: String): OutputStream =
        resolver.openOutputStream(Uri.parse(uri), "w")
            ?: throw IllegalStateException("The new Downloads file cannot be opened for writing.")

    override fun read(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri))
            ?: throw IllegalStateException("The new Downloads file cannot be read back.")

    override fun row(uri: String): MediaRow? = query(Uri.parse(uri)).firstOrNull()

    override fun findByToken(token: String): List<MediaRow> {
        val uri = if (Build.VERSION.SDK_INT >= 30) {
            MediaStore.setIncludePending(collection)
        } else {
            MediaStore.setIncludePending(collection)
        }
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?")
            putStringArray(
                android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf("%$token%")
            )
        }
        return query(uri, args)
    }

    override fun setPending(uri: String, pending: Boolean): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, if (pending) 1 else 0)
        }
        return runCatching { resolver.update(Uri.parse(uri), values, null, null) > 0 }.getOrDefault(false)
    }

    override fun delete(uri: String): Boolean =
        runCatching { resolver.delete(Uri.parse(uri), null, null) > 0 }.getOrDefault(false)

    private fun query(uri: Uri, args: Bundle? = null): List<MediaRow> {
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.IS_PENDING,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.OWNER_PACKAGE_NAME
        )
        val cursor = if (args != null) {
            resolver.query(uri, projection, args, null)
        } else {
            resolver.query(uri, projection, null, null, null)
        } ?: return emptyList()
        return cursor.use {
            val idCol = it.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val nameCol = it.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val pendingCol = it.getColumnIndexOrThrow(MediaStore.Downloads.IS_PENDING)
            val sizeCol = it.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
            val ownerCol = it.getColumnIndexOrThrow(MediaStore.Downloads.OWNER_PACKAGE_NAME)
            val out = ArrayList<MediaRow>()
            while (it.moveToNext()) {
                val id = it.getLong(idCol)
                out.add(
                    MediaRow(
                        uri = ContentUris.withAppendedId(collection, id).toString(),
                        ownerPackage = if (it.isNull(ownerCol)) null else it.getString(ownerCol),
                        displayName = it.getString(nameCol),
                        pending = it.getInt(pendingCol) != 0,
                        size = it.getLong(sizeCol),
                        sha256 = null
                    )
                )
            }
            out
        }
    }
}
