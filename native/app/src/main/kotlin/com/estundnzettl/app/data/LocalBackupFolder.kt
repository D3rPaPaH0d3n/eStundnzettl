package com.estundnzettl.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * User-chosen folder for local backups and the monthly PDF archive.
 * The system folder picker returns a tree URI; the grant is persisted
 * so later backups can write without asking again.
 */
class LocalBackupFolder(
    private val context: Context,
    private val settings: SettingsRepository,
    private val archive: Boolean = false,
) {

    private val treeKey get() = if (archive) KEY_PDF_TREE_URI else KEY_TREE_URI
    private val otherKey get() = if (archive) KEY_TREE_URI else KEY_PDF_TREE_URI

    // Previously enabled PDFs followed the backup folder. Snapshot that destination once,
    // before either picker can change it (including switching off local backup).
    private suspend fun preserveLegacyArchiveFolder() {
        if (settings.getString(KEY_PDF_TREE_URI) == null) {
            settings.setString(KEY_PDF_TREE_URI, legacyArchiveFolder(
                settings.getBoolean(PdfArchiveManager.KEY_LOCAL), settings.getString(KEY_TREE_URI),
            ))
        }
    }

    suspend fun treeUri(): String? = folderLock.withLock {
        preserveLegacyArchiveFolder()
        settings.getString(treeKey)?.takeIf { it.isNotBlank() }
    }

    /** A tree ID is provider-specific. Only Android's external-storage provider has volume:path IDs. */
    suspend fun displayLabel(internal: String, documents: String, fallback: String): String? = withContext(Dispatchers.IO) {
        val uri = readUri() ?: return@withContext null
        if (uri.authority == "com.android.externalstorage.documents") {
            val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            if (id != null && ':' in id) {
                val volume = id.substringBefore(':')
                val label = if (volume == "primary") internal else runCatching {
                    context.getSystemService(android.os.storage.StorageManager::class.java)?.storageVolumes
                        ?.firstOrNull { it.uuid.equals(volume, ignoreCase = true) }?.getDescription(context)
                }.getOrNull()
                return@withContext folderBreadcrumb(label, id.substringAfter(':'), documents).ifBlank { fallback }
            }
        }
        runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
    }

    suspend fun hasPersistedTree(): Boolean {
        val uri = readUri() ?: return false
        return context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == uri && permission.isReadPermission && permission.isWritePermission
        }
    }

    suspend fun persist(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") return@withContext false
        folderLock.withLock {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(uri, PERSIST_FLAGS)
                context.contentResolver.persistedUriPermissions.any { permission ->
                    permission.uri == uri && permission.isReadPermission && permission.isWritePermission
                }
            }.getOrDefault(false)
            if (!granted) return@withContext false
            preserveLegacyArchiveFolder()
            val old = settings.getString(treeKey)
            saveTree(old, uri.toString())
            releaseUnused(old)
        }
        true
    }

    suspend fun clear() = folderLock.withLock {
        preserveLegacyArchiveFolder()
        val old = settings.getString(treeKey)
        saveTree(old, "")
        releaseUnused(old)
    }

    private suspend fun saveTree(old: String?, next: String) {
        // Do not attribute a previous folder's successful write to a new one.
        if (old != next) {
            settings.delete(if (archive) PdfArchiveManager.KEY_LAST_SUCCESS else AutoBackupManager.KEY_LOCAL_LAST_SUCCESS)
            if (!archive) settings.delete(AutoBackupManager.KEY_LOCAL_FAILED)
        }
        settings.setString(treeKey, next)
    }

    private suspend fun releaseUnused(old: String?) {
        if (canReleaseTree(old, settings.getString(treeKey), settings.getString(otherKey))) {
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(old), PERSIST_FLAGS) }
        }
    }

    /** Writes the canonical backup file and one dated copy into the chosen folder. */
    suspend fun writeText(content: String): Boolean = withContext(Dispatchers.IO) {
        val dir = backupDirectory() ?: return@withContext false
        val bytes = content.toByteArray(Charsets.UTF_8)
        val primary = writeFile(dir, FILE_NAME, "application/json", bytes)
        if (primary) writeDatedCopy(dir, bytes)
        primary
    }

    /** Writes a PDF under eStundnzettl/Archiv inside the chosen folder. */
    suspend fun writeArchive(filename: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val backupDir = backupDirectory() ?: return@withContext false
        val archive = findOrCreateDirectory(backupDir, ARCHIVE_DIR) ?: return@withContext false
        writeFile(archive, filename, "application/pdf", bytes)
    }

    /** Reads a backup from a tree the user just picked. Does not store the grant. */
    suspend fun readBackup(uri: Uri): String? = withContext(Dispatchers.IO) {
        val tree = DocumentFile.fromTreeUri(context, uri) ?: return@withContext null
        readFrom(tree) ?: childDirectory(tree, FOLDER_NAME)?.let { readFrom(it) }
    }

    private suspend fun readUri(): Uri? =
        treeUri()?.let { runCatching { Uri.parse(it) }.getOrNull() }

    private suspend fun backupDirectory(): DocumentFile? {
        val uri = readUri() ?: return null
        val tree = DocumentFile.fromTreeUri(context, uri) ?: return null
        val childName = preferredBackupDirectoryName(tree.name)
        return if (childName == null) tree else findOrCreateDirectory(tree, childName)
    }

    private fun writeDatedCopy(dir: DocumentFile, bytes: ByteArray) {
        val today = LocalDate.now().toString()
        val datedName = "estundnzettl_backup_$today.json"
        val alreadyToday = dir.listFiles().any { file ->
            file.name?.startsWith("estundnzettl_backup_$today") == true
        }
        if (!alreadyToday) writeFile(dir, datedName, "application/json", bytes)
        dir.listFiles()
            .filter { file ->
                val name = file.name ?: return@filter false
                name.startsWith("estundnzettl_backup_") && name.endsWith(".json")
            }
            .sortedByDescending { it.name }
            .drop(DATED_COPIES)
            .forEach { file -> runCatching { file.delete() } }
    }

    private fun readFrom(dir: DocumentFile): String? {
        val files = dir.listFiles().filter { it.isFile }
        val chosen = chooseBackupFileName(files.mapNotNull { it.name }) ?: return null
        val file = files.firstOrNull { it.name == chosen } ?: return null
        return runCatching {
            context.contentResolver.openInputStream(file.uri)?.use { stream ->
                stream.readBytes().toString(Charsets.UTF_8)
            }
        }.onFailure { Log.w(TAG, "Backup im Ordner konnte nicht gelesen werden", it) }
            .getOrNull()
    }

    private fun writeFile(dir: DocumentFile, displayName: String, mime: String, bytes: ByteArray): Boolean {
        val base = displayName.substringBeforeLast('.').ifEmpty { displayName }
        val existing = dir.listFiles().firstOrNull { file ->
            val name = file.name ?: return@firstOrNull false
            file.isFile && (name == displayName || name == base || name == "$base.json" || name == "$base.pdf")
        }
        if (existing != null) {
            val overwritten = runCatching {
                context.contentResolver.openOutputStream(existing.uri, "wt")?.use { stream ->
                    stream.write(bytes)
                    true
                } ?: false
            }.getOrDefault(false)
            if (overwritten) return true
        }
        val created = dir.createFile(mime, base) ?: return false
        return runCatching {
            context.contentResolver.openOutputStream(created.uri)?.use { stream ->
                stream.write(bytes)
                true
            } ?: false
        }.getOrDefault(false)
    }

    private fun findOrCreateDirectory(parent: DocumentFile, name: String): DocumentFile? =
        childDirectory(parent, name) ?: parent.createDirectory(name)

    private fun childDirectory(parent: DocumentFile, name: String): DocumentFile? =
        parent.listFiles().firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }

    companion object {
        private const val TAG = "LocalBackupFolder"
        private val folderLock = Mutex()
        const val KEY_PDF_TREE_URI = "local_pdf_archive_tree_uri"
        const val KEY_TREE_URI = "local_backup_tree_uri"
        const val FOLDER_NAME = "eStundnzettl"
        const val FILE_NAME = "estundnzettl_backup.json"
        private const val ARCHIVE_DIR = "Archiv"
        private const val DATED_COPIES = 7
        private const val PERSIST_FLAGS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/** null means the chosen tree is already the backup folder. */
internal fun preferredBackupDirectoryName(treeDisplayName: String?): String? =
    if (treeDisplayName.equals(LocalBackupFolder.FOLDER_NAME, ignoreCase = true)) null
    else LocalBackupFolder.FOLDER_NAME

/** Prefers the canonical file, then the newest dated copy. */
internal fun chooseBackupFileName(names: List<String>): String? {
    if (LocalBackupFolder.FILE_NAME in names) return LocalBackupFolder.FILE_NAME
    return names
        .filter { it.startsWith("estundnzettl_backup_") && it.endsWith(".json") }
        .maxOrNull()
}

internal fun legacyArchiveFolder(localPdfEnabled: Boolean, oldBackupFolder: String?): String =
    if (localPdfEnabled) oldBackupFolder.orEmpty() else ""

internal fun canReleaseTree(old: String?, current: String?, other: String?): Boolean =
    !old.isNullOrBlank() && old != current && old != other

internal fun folderBreadcrumb(volume: String?, path: String, documents: String): String =
    (listOfNotNull(volume) + path.split('/').filter { it.isNotEmpty() }.mapIndexed { index, part ->
        if (index == 0 && part == "Documents") documents else part
    }).joinToString(" › ")
