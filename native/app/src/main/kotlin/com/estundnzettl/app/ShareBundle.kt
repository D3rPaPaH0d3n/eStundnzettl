package com.estundnzettl.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.TimeUnit

/** Each URI refers to one export, even if its recipient opens it after the next export. */
internal fun createReportShareDirectory(cacheDir: File, nowMillis: Long = System.currentTimeMillis()): File {
    val root = File(cacheDir, "reports/share-bundles").toPath()
    Files.createDirectories(root)
    val cutoff = nowMillis - TimeUnit.DAYS.toMillis(7)
    Files.newDirectoryStream(root, "bundle-*").use { bundles ->
        for (bundle in bundles) {
            try {
                if (Files.isDirectory(bundle, NOFOLLOW_LINKS) && Files.getLastModifiedTime(bundle, NOFOLLOW_LINKS).toMillis() < cutoff) {
                    // Files.walk does not follow symbolic links. Delete children before parents.
                    Files.walk(bundle).use { paths ->
                        paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                    }
                }
            } catch (_: IOException) {
                // Best effort: another cleanup may have removed it already.
            } catch (_: java.io.UncheckedIOException) {
                // An entry disappeared during the lazy walk; retry on a later share.
            }
        }
    }
    return Files.createTempDirectory(root, "bundle-").toFile()
}

/**
 * Narrowest MIME type covering every file of a share bundle.
 *
 * Receivers match on the advertised type, so the bundle names e.g.
 * `application/pdf` whenever all files agree and only falls back to a
 * wildcard for mixed types. Messengers such as WhatsApp drop a mixed
 * bundle entirely, which is why photos are shared as PDFs.
 */
internal fun commonShareMimeType(mimeTypes: List<String>): String {
    val normalized = mimeTypes.map { it.trim().lowercase() }.filter { '/' in it }
    if (normalized.isEmpty()) return "*/*"
    if (normalized.all { it == normalized.first() }) return normalized.first()
    val topLevel = normalized.map { it.substringBefore('/') }
    return if (topLevel.all { it == topLevel.first() }) "${topLevel.first()}/*" else "*/*"
}

/**
 * Readable, unique file name for a shared original, e.g.
 * `2026-10-14_Krankenstand.pdf` instead of the internal storage id.
 * [taken] collects the names already used in this bundle.
 */
internal fun attachmentShareFileName(
    label: String,
    date: String?,
    mimeType: String,
    storagePath: String,
    taken: MutableSet<String>,
): String {
    val extension = when (mimeType.lowercase()) {
        "application/pdf" -> "pdf"
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> storagePath.substringAfterLast('/').substringAfterLast('.', "bin").lowercase()
    }
    val safeLabel = label.trim()
        .replace(Regex("[^\\p{L}\\p{N}._-]+"), "_")
        .trim('_', '.')
        .take(60)
        .ifEmpty { "Dokument" }
    val base = listOfNotNull(date?.takeIf { it.isNotBlank() }, safeLabel).joinToString("_")
    var name = "$base.$extension"
    var counter = 2
    while (!taken.add(name.lowercase())) {
        name = "${base}_$counter.$extension"
        counter++
    }
    return name
}
