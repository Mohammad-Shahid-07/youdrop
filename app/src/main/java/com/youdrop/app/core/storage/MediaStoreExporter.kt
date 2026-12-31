package com.youdrop.app.core.storage

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class ExportResult(
    val contentUri: String,
    val displayPath: String,
    val sizeBytes: Long = 0L
)

data class RenameFileResult(
    val success: Boolean,
    val contentUri: String? = null,
    val displayPath: String? = null,
    val errorMessage: String? = null
)

/**
 * Manages the 2-stage Android 10–16 Scoped Storage Pipeline:
 * Stage 1: App-private sandbox directory (File(externalFilesDir, "work_queue/$taskId"))
 *          where yt-dlp, FFmpeg, and aria2c can freely write, resume .part files, and mux.
 * Stage 2: MediaStore public export to /storage/emulated/0/Download/YouDrop with IS_PENDING = 0,
 *          MediaScannerConnection indexing, and fail-safe filesystem fallback.
 */
object MediaStoreExporter {

    fun getTaskWorkDir(context: Context, taskId: String): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, "work_queue/$taskId")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun cleanupTaskWorkDir(context: Context, taskId: String) {
        try {
            val dir = getTaskWorkDir(context, taskId)
            if (dir.exists()) {
                dir.deleteRecursively()
                Timber.d("Cleaned up sandbox work directory for taskId: %s", taskId)
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to clean sandbox dir for taskId: %s", taskId)
        }
    }

    /**
     * Recursively locates the largest completed media file, filtering out control/partial files.
     */
    fun findFinishedMediaFile(workDir: File): File? {
        val validExtensions = setOf("mp4", "mkv", "webm", "m4a", "mp3", "opus", "flv", "ts")

        val files = workDir.walkTopDown()
            .filter { file ->
                file.isFile &&
                        !file.name.endsWith(".part") &&
                        !file.name.endsWith(".ytdl") &&
                        !file.name.endsWith(".aria2") &&
                        !file.name.endsWith(".json") &&
                        !file.name.endsWith(".txt") &&
                        file.extension.lowercase() in validExtensions
            }
            .toList()

        return files.maxByOrNull { it.length() }
    }

    /**
     * Locates the finished WebVTT sidecar in the task sandbox. Used only when the user explicitly
     * asked for a subtitle file next to the media; `.part`/temporary files are ignored and the
     * largest plausible VTT wins when yt-dlp wrote multiple languages before deleting extras.
     */
    fun findFinishedSubtitleFile(workDir: File): File? {
        val candidates = workDir.walkTopDown()
            .filter { file ->
                file.isFile &&
                    file.extension.equals("vtt", ignoreCase = true) &&
                    !file.name.endsWith(".part") &&
                    file.length() > 30L
            }
            .toList()
        // The engine's validated prefetch file always wins over any leftover yt-dlp subtitle.
        return candidates.firstOrNull { it.name == "youdrop-subtitles.vtt" }
            ?: candidates.maxByOrNull { it.length() }
    }

    fun exportToPublicDownloads(
        context: Context,
        sourceFile: File,
        title: String,
        isAudioOnly: Boolean,
        fallbackExt: String,
        targetFolder: String? = null
    ): ExportResult {
        // Detect actual extension produced by yt-dlp (e.g. .mkv or .webm if mp4 merge failed)
        val actualExt = sourceFile.extension.ifBlank { fallbackExt }
        val sanitizedTitle = sanitizeExportTitle(title)
        val extSuffix = if (actualExt.isNotBlank()) ".$actualExt" else ""

        val effectiveFolder = targetFolder?.trim('/')?.takeIf { it.isNotBlank() } ?: (if (isAudioOnly) "Music/YouDrop" else "Download/YouDrop")
        val baseDirType = if (effectiveFolder.startsWith("Music", ignoreCase = true)) {
            Environment.DIRECTORY_MUSIC
        } else if (effectiveFolder.startsWith("Movies", ignoreCase = true)) {
            Environment.DIRECTORY_MOVIES
        } else {
            Environment.DIRECTORY_DOWNLOADS
        }
        val rawSubName = effectiveFolder.substringAfter('/', "YouDrop")
        var subName = rawSubName.replace(Regex("[^A-Za-z0-9 _.-]"), "_")
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
            .ifBlank { "YouDrop" }

        val basePublicDir = Environment.getExternalStoragePublicDirectory(baseDirType)
        var publicDir = File(basePublicDir, subName)
        val baseCanonical = runCatching { basePublicDir.canonicalPath }.getOrNull()
        val dirCanonical = runCatching { publicDir.canonicalPath }.getOrNull()
        val isWithinBase = baseCanonical != null && dirCanonical != null && (
            dirCanonical == baseCanonical ||
                dirCanonical.startsWith(
                    if (baseCanonical.endsWith(File.separator)) baseCanonical else baseCanonical + File.separator
                )
            )
        if (!isWithinBase) {
            Timber.w("Path traversal detected in folder: %s; falling back to YouDrop", rawSubName)
            subName = "YouDrop"
            publicDir = File(basePublicDir, subName)
        }

        val fileName = "$sanitizedTitle$extSuffix"
        val mimeType = resolveMimeType(actualExt, isAudioOnly)
        val relativeSubDir = "$baseDirType/$subName"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativeSubDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

                val collectionUri = if (baseDirType == Environment.DIRECTORY_MUSIC) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else if (baseDirType == Environment.DIRECTORY_MOVIES) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI
                }

                val itemUri = resolver.insert(collectionUri, contentValues)
                    ?: throw IllegalStateException("Failed to create MediaStore entry in $relativeSubDir")

                resolver.openOutputStream(itemUri)?.use { outStream ->
                    FileInputStream(sourceFile).use { inStream ->
                        val outChannel = (outStream as? FileOutputStream)?.channel
                        if (outChannel != null) {
                            inStream.channel.transferTo(0, sourceFile.length(), outChannel)
                        } else {
                            inStream.copyTo(outStream)
                        }
                    }
                } ?: throw IllegalStateException("Could not open output stream for MediaStore URI: $itemUri")

                contentValues.clear()
                contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, contentValues, null, null)

                val displayPath = "/storage/emulated/0/$relativeSubDir/$fileName"
                MediaScannerConnection.scanFile(context, arrayOf(displayPath), arrayOf(mimeType), null)
                val exportedBytes = querySizeBytes(context, itemUri).takeIf { it > 0L }
                    ?: sourceFile.length()
                Timber.i("Successfully exported to MediaStore: %s -> %s (%d bytes)", fileName, itemUri, exportedBytes)

                return ExportResult(
                    contentUri = itemUri.toString(),
                    displayPath = displayPath,
                    sizeBytes = exportedBytes
                )
            } catch (e: Exception) {
                Timber.w(e, "MediaStore export failed; executing fail-safe legacy export")
                return try {
                    exportViaDirectFilesystem(context, sourceFile, fileName, mimeType, publicDir)
                } catch (ex: Exception) {
                    Timber.e(ex, "Direct filesystem export also failed. Preserving completed file in private app storage.")
                    ExportResult(
                        contentUri = Uri.fromFile(sourceFile).toString(),
                        displayPath = sourceFile.absolutePath,
                        sizeBytes = sourceFile.length()
                    )
                }
            }
        } else {
            return try {
                exportViaDirectFilesystem(context, sourceFile, fileName, mimeType, publicDir)
            } catch (ex: Exception) {
                Timber.e(ex, "Direct filesystem export failed. Preserving completed file in private app storage.")
                ExportResult(
                    contentUri = Uri.fromFile(sourceFile).toString(),
                    displayPath = sourceFile.absolutePath,
                    sizeBytes = sourceFile.length()
                )
            }
        }
    }

    private fun exportViaDirectFilesystem(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        publicDir: File
    ): ExportResult {
        if (!publicDir.exists()) publicDir.mkdirs()

        var targetFile = File(publicDir, fileName)
        if (targetFile.exists()) {
            val baseName = targetFile.nameWithoutExtension
            val ext = targetFile.extension.let { if (it.isNotBlank()) ".$it" else "" }
            var counter = 1
            while (targetFile.exists()) {
                targetFile = File(publicDir, "$baseName ($counter)$ext")
                counter++
            }
        }

        FileInputStream(sourceFile).use { inStream ->
            FileOutputStream(targetFile).use { outStream ->
                inStream.channel.transferTo(0, sourceFile.length(), outStream.channel)
            }
        }

        MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
        val uri = Uri.fromFile(targetFile).toString()

        Timber.i("Exported via direct filesystem: %s", targetFile.absolutePath)
        return ExportResult(
            contentUri = uri,
            displayPath = targetFile.absolutePath,
            sizeBytes = targetFile.length()
        )
    }

    /**
     * Renames the exported file for a completed task while preserving its extension. Handles both
     * MediaStore `content://` URIs (DISPLAY_NAME update) and direct `file://` paths on disk.
     */
    fun renameCompletedFile(
        context: Context,
        contentUri: String?,
        displayPath: String?,
        newTitle: String,
        fallbackExt: String?
    ): RenameFileResult {
        val sanitizedBase = sanitizeExportTitle(newTitle)
        if (sanitizedBase.isBlank()) {
            return RenameFileResult(success = false, errorMessage = "Title cannot be empty")
        }

        val trimmedUri = contentUri?.trim().orEmpty()
        val trimmedPath = displayPath?.trim().orEmpty()
        val parsedUri = trimmedUri
            .takeIf { it.isNotEmpty() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }

        if (parsedUri?.scheme.equals("content", ignoreCase = true)) {
            return renameMediaStoreFile(
                context = context,
                uri = parsedUri!!,
                contentUri = trimmedUri,
                oldDisplayPath = trimmedPath,
                sanitizedBase = sanitizedBase,
                fallbackExt = fallbackExt
            )
        }

        val sourceFile = sequenceOf(
            parsedUri
                ?.takeIf { it.scheme.equals("file", ignoreCase = true) }
                ?.path
                ?.takeIf { it.isNotBlank() }
                ?.let(::File),
            trimmedPath.takeIf { it.isNotBlank() }?.let(::File)
        ).filterNotNull().firstOrNull { it.isFile }
            ?: return RenameFileResult(
                success = false,
                errorMessage = "Completed file is unavailable"
            )

        val extension = sourceFile.extension.ifBlank {
            fallbackExt?.trim()?.trimStart('.') ?: ""
        }
        val targetFile = nextAvailableRenameTarget(sourceFile, sanitizedBase, extension)
        if (targetFile.absolutePath == sourceFile.absolutePath) {
            return RenameFileResult(
                success = true,
                contentUri = trimmedUri.takeIf { it.isNotEmpty() }
                    ?: Uri.fromFile(sourceFile).toString(),
                displayPath = trimmedPath.takeIf { it.isNotEmpty() } ?: sourceFile.absolutePath
            )
        }

        val renamed = runCatching { sourceFile.renameTo(targetFile) }.getOrDefault(false)
        if (!renamed) {
            Timber.w("Could not rename direct file: %s -> %s", sourceFile.absolutePath, targetFile.absolutePath)
            return RenameFileResult(
                success = false,
                errorMessage = "Could not rename the saved file"
            )
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(sourceFile.absolutePath, targetFile.absolutePath),
            null,
            null
        )
        Timber.i("Renamed completed file: %s -> %s", sourceFile.absolutePath, targetFile.absolutePath)
        return RenameFileResult(
            success = true,
            contentUri = Uri.fromFile(targetFile).toString(),
            displayPath = targetFile.absolutePath
        )
    }

    private fun renameMediaStoreFile(
        context: Context,
        uri: Uri,
        contentUri: String,
        oldDisplayPath: String,
        sanitizedBase: String,
        fallbackExt: String?
    ): RenameFileResult {
        val resolver = context.contentResolver
        val oldDisplayName = queryMediaString(resolver, uri, OpenableColumns.DISPLAY_NAME)
        val extension = oldDisplayName
            ?.substringAfterLast('.', "")
            ?.takeIf { it.isNotBlank() }
            ?: fallbackExt?.trim()?.trimStart('.')?.takeIf { it.isNotBlank() }
            ?: ""
        val extSuffix = if (extension.isNotBlank()) ".$extension" else ""

        var actualDisplayName: String? = null
        var lastError: Exception? = null
        val maxAttempts = 20
        for (attempt in 0 until maxAttempts) {
            val candidate = if (attempt == 0) {
                "$sanitizedBase$extSuffix"
            } else {
                "$sanitizedBase ($attempt)$extSuffix"
            }
            if (candidate == oldDisplayName) {
                actualDisplayName = candidate
                break
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, candidate)
            }
            try {
                val rows = resolver.update(uri, values, null, null)
                if (rows > 0) {
                    actualDisplayName = queryMediaString(resolver, uri, OpenableColumns.DISPLAY_NAME)
                        ?.takeIf { it.isNotBlank() }
                        ?: candidate
                    break
                }
                lastError = IllegalStateException("MediaStore did not rename the file")
                break
            } catch (e: SecurityException) {
                lastError = e
                break
            } catch (e: Exception) {
                // A colliding display name is rejected by MediaProvider; retry with " (n)".
                lastError = e
            }
        }

        if (actualDisplayName == null) {
            Timber.w(lastError, "Could not rename MediaStore file: %s", contentUri)
            return RenameFileResult(
                success = false,
                errorMessage = "Could not rename the saved file"
            )
        }

        val newDisplayPath = resolveRenamedDisplayPath(
            oldDisplayPath = oldDisplayPath,
            uri = uri,
            resolver = resolver,
            newDisplayName = actualDisplayName
        )
        Timber.i("Renamed MediaStore file: %s -> %s", contentUri, actualDisplayName)
        return RenameFileResult(
            success = true,
            contentUri = contentUri,
            displayPath = newDisplayPath ?: oldDisplayPath
        )
    }

    private fun resolveRenamedDisplayPath(
        oldDisplayPath: String,
        uri: Uri,
        resolver: ContentResolver,
        newDisplayName: String
    ): String? {
        if (oldDisplayPath.isNotBlank()) {
            val parentDir = File(oldDisplayPath).parent
            if (!parentDir.isNullOrBlank()) {
                return File(parentDir, newDisplayName).absolutePath
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativePath = queryMediaString(resolver, uri, MediaStore.MediaColumns.RELATIVE_PATH)
            if (!relativePath.isNullOrBlank()) {
                return "/storage/emulated/0/${relativePath.trim('/')}/$newDisplayName"
            }
        }
        return null
    }

    private fun queryMediaString(
        resolver: ContentResolver,
        uri: Uri,
        column: String
    ): String? {
        return try {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(column)
                    if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Timber.d(e, "Could not query MediaStore column %s for %s", column, uri)
            null
        }
    }

    internal fun nextAvailableRenameTarget(
        sourceFile: File,
        baseName: String,
        extension: String
    ): File {
        val parentDir = sourceFile.parentFile ?: return sourceFile
        val extSuffix = if (extension.isNotBlank()) ".$extension" else ""
        val directTarget = File(parentDir, "$baseName$extSuffix")
        if (directTarget.absolutePath == sourceFile.absolutePath) return sourceFile

        var candidate = directTarget
        var counter = 1
        while (candidate.exists()) {
            candidate = File(parentDir, "$baseName ($counter)$extSuffix")
            counter++
        }
        return candidate
    }

    internal fun sanitizeExportTitle(title: String): String {
        return title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120)
    }

    /**
     * Builds an [Intent.ACTION_VIEW] for a completed download, converting `file://` URIs via
     * [FileProvider] to prevent `FileUriExposedException` on Android 7.0–9 (API 24–28).
     */
    fun createViewMediaIntent(
        context: Context,
        uriString: String?,
        isAudioOnly: Boolean = false,
        fallbackExt: String? = null
    ): Intent? {
        if (uriString.isNullOrBlank()) return null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val viewUri = if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path?.takeIf { it.isNotBlank() } ?: return null
            val file = File(path)
            if (!file.exists() || !file.isFile) {
                Timber.w("Media file missing or not a file for view intent: %s", path)
                return null
            }
            try {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            } catch (e: Exception) {
                Timber.w(e, "Failed to map file via FileProvider: %s", file.absolutePath)
                return null
            }
        } else {
            uri
        }

        val resolvedType = runCatching { context.contentResolver.getType(viewUri) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() && !it.equals("application/octet-stream", ignoreCase = true) }
        val ext = uri.path?.let { File(it).extension.trim().lowercase() }?.takeIf { it.isNotBlank() }
            ?: fallbackExt?.trim()?.trimStart('.')?.lowercase()?.takeIf { it.isNotBlank() }
        val mimeType = resolvedType
            ?: ext?.let { resolveMimeType(it, isAudioOnly) }
            ?: if (isAudioOnly) "audio/*" else "video/*"

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(viewUri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Reads the byte count MediaStore/OpenableColumns reports for a content or file URI. */
    fun sizeBytesOf(context: Context, uriString: String?): Long {
        if (uriString.isNullOrBlank()) return 0L
        return try {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                "file" -> uri.path?.let { File(it).length() } ?: 0L
                "content" -> querySizeBytes(context, uri)
                else -> 0L
            }
        } catch (e: Exception) {
            Timber.d(e, "Could not read size for %s", uriString)
            0L
        }
    }

    /**
     * Reads the runtime of an exported media file in whole seconds. Used to backfill the
     * thumbnail length badge for tasks whose metadata did not include a duration.
     */
    fun readDurationSeconds(context: Context, uriString: String?, fallbackPath: String? = null): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            var loaded = false
            if (!uriString.isNullOrBlank()) {
                val uri = Uri.parse(uriString)
                when (uri.scheme) {
                    "content" -> runCatching { retriever.setDataSource(context, uri) }
                        .onSuccess { loaded = true }
                    "file" -> uri.path?.takeIf { File(it).isFile }?.let { path ->
                        runCatching { retriever.setDataSource(path) }
                            .onSuccess { loaded = true }
                    }
                }
            }
            if (!loaded && !fallbackPath.isNullOrBlank() && File(fallbackPath).isFile) {
                runCatching { retriever.setDataSource(fallbackPath) }
                    .onSuccess { loaded = true }
            }
            if (!loaded) return 0L
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.trim()
                ?.toLongOrNull()
                ?: 0L
            if (ms > 0L) (ms / 1000L).coerceAtLeast(1L) else 0L
        } catch (e: Exception) {
            Timber.d(e, "Could not read duration for %s", uriString ?: fallbackPath)
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun querySizeBytes(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
                    } else 0L
                } ?: 0L
        } catch (e: Exception) {
            Timber.d(e, "Could not query MediaStore size for %s", uri)
            0L
        }
    }

    private fun resolveMimeType(ext: String, isAudioOnly: Boolean): String {
        return when (ext.lowercase()) {
            "mp4" -> if (isAudioOnly) "audio/mp4" else "video/mp4"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "opus" -> "audio/ogg"
            "ogg" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            "webm" -> if (isAudioOnly) "audio/webm" else "video/webm"
            "mkv" -> "video/x-matroska"
            "vtt" -> "text/vtt"
            else -> if (isAudioOnly) "audio/*" else "video/*"
        }
    }
}
