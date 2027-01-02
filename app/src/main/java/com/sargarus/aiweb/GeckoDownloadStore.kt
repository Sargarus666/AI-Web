package com.sargarus.aiweb

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.InputStream
import java.util.Locale

/**
 * Persists a response body delivered by GeckoView without issuing a second HTTP
 * request. Call save() from a worker thread; the supplied stream is always closed.
 */
internal class GeckoDownloadStore(private val context: Context) {

    data class SavedDownload(
        val uri: Uri,
        val displayName: String,
        val mimeType: String
    )

    fun save(
        input: InputStream,
        suggestedName: String?,
        contentType: String?
    ): SavedDownload {
        input.use { stream ->
            val mime = normalizeMimeType(contentType)
            val name = uniqueDisplayName(sanitizeFileName(suggestedName), mime)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveToPublicDownloads(stream, name, mime)
            } else {
                saveToAppDownloads(stream, name, mime)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveToPublicDownloads(
        input: InputStream,
        name: String,
        mime: String
    ): SavedDownload {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            values
        ) ?: throw IllegalStateException("Не удалось создать файл в Загрузках")
        try {
            context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                input.copyTo(output)
            } ?: throw IllegalStateException("Не удалось открыть файл для записи")
            val completed = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            context.contentResolver.update(uri, completed, null, null)
            return SavedDownload(uri, name, mime)
        } catch (error: Exception) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw error
        }
    }

    private fun saveToAppDownloads(
        input: InputStream,
        name: String,
        mime: String
    ): SavedDownload {
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, Environment.DIRECTORY_DOWNLOADS)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не удалось создать папку загрузок")
        }
        val file = File(directory, name)
        try {
            file.outputStream().buffered().use { output -> input.copyTo(output) }
            return SavedDownload(Uri.fromFile(file), name, mime)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private fun sanitizeFileName(raw: String?): String {
        val cleaned = raw.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast(92.toChar())
            .trim()
            .trim('"', 39.toChar())
            .map { character ->
                if (character.code < 32 || character.code in setOf(92, 47, 58, 42, 63, 34, 60, 62, 124)) {
                    '_'
                } else {
                    character
                }
            }
            .joinToString("")
            .trim('.', ' ')
            .take(160)
        return cleaned.ifBlank { "download" }
    }
    private fun normalizeMimeType(raw: String?): String {
        val candidate = raw.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        return candidate.takeIf {
            it.matches(Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+"))
        } ?: "application/octet-stream"
    }

    private fun uniqueDisplayName(baseName: String, mime: String): String {
        val dot = baseName.lastIndexOf('.')
        val hasExtension = dot > 0 && dot < baseName.lastIndex
        val stem = if (hasExtension) baseName.substring(0, dot) else baseName
        val extension = if (hasExtension) baseName.substring(dot) else extensionFor(mime)
        val directory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            null
        } else {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, Environment.DIRECTORY_DOWNLOADS)
        }
        var candidate = stem + extension
        var index = 1
        while (directory?.resolve(candidate)?.exists() == true) {
            candidate = "$stem ($index)$extension"
            index++
        }
        return candidate
    }

    private fun extensionFor(mime: String): String {
        val extension = android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(mime)
        return extension?.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
    }
}
