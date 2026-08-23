package com.henry.htmlshell

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared file writer for the HtmlShell bridge AND the DownloadListener fallback.
 * Never hardcodes export.* names — page names are honored; fallbacks are MIME + timestamp.
 */
object HtmlShellSaver {

    data class Result(val privateFile: File, val publicPath: String?)

    /**
     * Write bytes under app external files (files/htmlshell/<appSlug>/<name>)
     * plus a user-visible MediaStore copy in Download/htmlshell/<name> (API 29+).
     */
    fun save(context: Context, bytes: ByteArray, name: String, mime: String): Result {
        val safeName = sanitizeName(name)
        val dir = File(context.getExternalFilesDir("htmlshell"), appSlug(safeName))
        if (!dir.exists()) dir.mkdirs()
        val privateFile = File(dir, safeName)
        privateFile.writeBytes(bytes)
        val publicPath = writePublicCopy(context, bytes, safeName, mime)
        return Result(privateFile, publicPath)
    }

    /** MIME + timestamp fallback name — never "export.jpg" / "export.html" / "export.bin". */
    fun fallbackName(mime: String?): String {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val m = mime?.lowercase()?.substringBefore(';')?.trim() ?: ""
        val ext = when {
            m == "image/jpeg" -> "jpg"
            m == "image/png" -> "png"
            m == "image/webp" -> "webp"
            m == "image/gif" -> "gif"
            m == "image/svg+xml" -> "svg"
            m == "application/json" -> "json"
            m == "text/csv" -> "csv"
            m == "text/plain" -> "txt"
            m == "text/html" -> "html"
            m == "application/pdf" -> "pdf"
            m == "application/zip" -> "zip"
            m == "audio/mpeg" -> "mp3"
            m == "audio/wav" || m == "audio/x-wav" -> "wav"
            m == "audio/mp4" || m == "audio/x-m4a" -> "m4a"
            m.startsWith("audio/") -> "mp3"
            m.startsWith("image/") -> "img"
            else -> "bin"
        }
        val base = when {
            m.startsWith("image/") -> "image"
            m.startsWith("audio/") -> "audio"
            m.startsWith("video/") -> "video"
            m == "application/json" || m == "text/csv" || m == "text/plain" -> "data"
            m == "text/html" -> "page"
            m == "application/pdf" -> "doc"
            m == "application/zip" -> "archive"
            else -> "file"
        }
                return "${base}_$ts.$ext"
    }

    /** Block path traversal and separators; keep one safe file name (extension preserved). */
    fun sanitizeName(raw: String): String {
        var n = raw.trim()
        n = n.replace('\\', '_').replace('/', '_')
        n = n.replace("..", "_")
        n = n.replace(Regex("[\\x00-\\x1f]"), "")
        if (n.isBlank()) n = "file_${System.currentTimeMillis()}"
        return n
    }

    /** appSlug: filename minus extension and a trailing _yyyyMMdd-HHmmss stamp, sanitized. */
    fun appSlug(name: String): String {
        val stem = name.substringBeforeLast('.').trim()
        val slug = stem.replace(TIMESTAMP_SUFFIX, "").trim('.').trim()
        return slug.ifBlank { "export" }
    }

    @SuppressLint("ObsoleteSdkInt", "DEPRECATION")
    private fun writePublicCopy(
        context: Context,
        bytes: ByteArray,
        name: String,
        mime: String
    ): String? {
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/htmlshell")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "htmlshell/$name"
            ).absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "public copy failed", e)
            null
        }
    }

    private const val TAG = "HtmlShellSaver"
    private val TIMESTAMP_SUFFIX = Regex("_\\d{8}-\\d{6}$")
}
