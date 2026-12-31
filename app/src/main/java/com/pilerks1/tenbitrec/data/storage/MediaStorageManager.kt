package com.pilerks1.tenbitrec.data.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileDescriptor
import android.os.storage.StorageManager as AndroidStorageManager

sealed interface MediaDestination {
    data object Default : MediaDestination
    data class DocumentTree(val uri: Uri) : MediaDestination

    fun toStorageUri(): String? = when (this) {
        Default -> null
        is DocumentTree -> uri.toString()
    }

    companion object {
        fun fromStorageUri(uri: String?): MediaDestination =
            if (uri == null) Default else DocumentTree(uri.toUri())
    }
}

/** Where a file is written: an open descriptor, or a new MediaStore entry that CameraX creates. */
sealed interface MediaTarget {
    class Document(val descriptor: ParcelFileDescriptor) : MediaTarget
    class MediaStoreEntry(val collection: Uri, val values: ContentValues) : MediaTarget
}

class MediaStorageManager(private val context: Context, private val reporter: ErrorReporter) {
    private val resolver = context.contentResolver

    fun takePersistablePermission(uri: Uri) {
        resolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    }

    /** A saved destination must still have a writable directory and persisted grant. */
    suspend fun checkPresetDestination(value: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            try {
                val uri = value.toUri()
                if (!DocumentsContract.isTreeUri(uri) || resolver.persistedUriPermissions.none {
                        it.uri == uri && it.isReadPermission && it.isWritePermission
                    }) return@withContext Result.success(false)
                val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                val usable = resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR &&
                        cursor.getInt(1) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0
                } ?: false
                Result.success(usable)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }

    /** Call from an IO dispatcher. Custom-folder setup falls back to primary MediaStore storage. */
    fun createOutput(destination: MediaDestination, fileName: String, mimeType: String): MediaOutput {
        createDocument(destination, fileName, mimeType)?.let { return it }
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return MediaOutput(MediaTarget.MediaStoreEntry(collection, entryValues(fileName, mimeType)), MediaDestination.Default)
    }

    /**
     * An open file for one photo, with the same fallback. In the default folder, galleries don't show it until
     * it is complete. Call from an IO dispatcher.
     */
    fun createPhoto(destination: MediaDestination, fileName: String, mimeType: String): MediaOutput {
        createDocument(destination, fileName, mimeType)?.let { return it }
        val values = entryValues(fileName, mimeType).apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val entry = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("MediaStore did not create the requested file")
        try {
            val descriptor = resolver.openFileDescriptor(entry, "rw") ?: error("MediaStore did not open the requested file")
            return MediaOutput(MediaTarget.Document(descriptor), MediaDestination.Default, pendingEntry = entry)
        } catch (error: Exception) {
            deleteEntry(entry)
            throw error
        }
    }

    /** Null for the default folder, and when the chosen one is unusable, which is reported. */
    private fun createDocument(destination: MediaDestination, fileName: String, mimeType: String): MediaOutput? {
        if (destination !is MediaDestination.DocumentTree) return null
        var document: Uri? = null
        var descriptor: ParcelFileDescriptor? = null
        try {
            val directory = DocumentsContract.buildDocumentUriUsingTree(
                destination.uri, DocumentsContract.getTreeDocumentId(destination.uri)
            )
            document = DocumentsContract.createDocument(resolver, directory, mimeType, fileName)
                ?: error("Document provider did not create the requested file")
            descriptor = resolver.openFileDescriptor(document, "rw")
                ?: error("Document provider did not open the requested file")
            return MediaOutput(MediaTarget.Document(descriptor), destination, document)
        } catch (error: Exception) {
            closeDescriptor(descriptor)
            deleteDocument(document)
            reporter.report(IssueCode.STORAGE_FALLBACK, "createOutput", error, mapOf("recovery" to "MediaStore", "destination" to "default"))
            return null
        }
    }

    private fun entryValues(fileName: String, mimeType: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/TenBitRec")
    }

    /** Call from an IO dispatcher. An unavailable measurement is never another drive's space. */
    fun availableBytes(destination: MediaDestination): Long? = try {
        when (destination) {
            MediaDestination.Default -> {
                val directory = context.getSystemService(AndroidStorageManager::class.java)
                    .primaryStorageVolume.directory
                directory?.let { StatFs(it.absolutePath).availableBytes }
            }
            is MediaDestination.DocumentTree -> documentTreeAvailableBytes(destination.uri)
        }
    } catch (error: Exception) {
        reporter.report(IssueCode.TELEMETRY, "availableBytes", error, notify = false)
        null
    }

    /**
     * Document directories cannot be opened as files, and a tree grant does not cover the
     * provider's root metadata. Free space is therefore known only for the platform's external
     * storage provider, whose tree IDs start with the storage volume ("primary" or its UUID).
     * Any other provider reports unavailable (null).
     */
    private fun documentTreeAvailableBytes(tree: Uri): Long? {
        if (tree.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val volumeId = DocumentsContract.getTreeDocumentId(tree).substringBefore(':')
        val volume = context.getSystemService(AndroidStorageManager::class.java).storageVolumes
            .firstOrNull { if (volumeId == "primary") it.isPrimary else it.uuid == volumeId }
        return volume?.directory?.let { StatFs(it.absolutePath).availableBytes }
    }

    /** Retained by its writer until the file is finished; all cleanup is idempotent. */
    inner class MediaOutput internal constructor(
        val target: MediaTarget,
        val destination: MediaDestination,
        private val document: Uri? = null,
        private val pendingEntry: Uri? = null
    ) {
        private val descriptor = (target as? MediaTarget.Document)?.descriptor
        private var finished = false

        /** A photo's file. A recording's may not exist until CameraX creates it. */
        val fileDescriptor: FileDescriptor get() = checkNotNull(descriptor).fileDescriptor

        fun abort() {
            if (finished) return
            finished = true
            closeDescriptor(descriptor)
            deleteDocument(document)
            pendingEntry?.let(::deleteEntry)
        }

        /** Call from an IO dispatcher. Failed recordings retain their files, matching the existing behavior. */
        fun complete() {
            if (finished) return
            closeDescriptor(descriptor)
            pendingEntry?.let(::publishEntry)
            finished = true
        }
    }

    private fun closeDescriptor(descriptor: ParcelFileDescriptor?) {
        try {
            descriptor?.close()
        } catch (error: Exception) {
            reporter.report(IssueCode.STORAGE_CLEANUP, "closeDescriptor", error, notify = false)
        }
    }

    private fun deleteDocument(uri: Uri?) {
        if (uri == null) return
        try {
            check(DocumentsContract.deleteDocument(resolver, uri)) { "Provider refused document deletion" }
        } catch (error: Exception) {
            reporter.report(IssueCode.STORAGE_CLEANUP, "deleteUnusedDocument", error, notify = false)
        }
    }

    private fun publishEntry(entry: Uri) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(resolver.update(entry, values, null, null) == 1) { "MediaStore did not publish the file" }
    }

    private fun deleteEntry(entry: Uri) {
        try {
            check(resolver.delete(entry, null, null) == 1) { "MediaStore did not delete the file" }
        } catch (error: Exception) {
            reporter.report(IssueCode.STORAGE_CLEANUP, "deleteUnusedEntry", error, notify = false)
        }
    }

    private companion object {
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    }
}
