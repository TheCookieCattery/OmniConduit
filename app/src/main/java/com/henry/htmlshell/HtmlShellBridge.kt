package com.henry.htmlshell

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.widget.Toast
import org.json.JSONObject
import java.io.File

/**
 * Exposed to the WebView as window.HtmlShell.
 * Primary save path for in-page "Export .html" flows (exact JS filename, never "export.html").
 *
 *   private: Android/data/<package>/files/htmlshell/<appSlug>/<name>
 *   public:  /storage/emulated/0/Download/htmlshell/<name>   (MediaStore, API 29+)
 */
class HtmlShellBridge(private val context: Context) {

    /**
     * JS API: window.HtmlShell.saveFile(name, base64, mime) -> String
     *
     * @param name   full file name, e.g. "image-resizer-v1_20260823-130101.html"
     * @param base64 base64-encoded file bytes
     * @param mime   MIME type (falls back to text/html)
     * @return JSON: {"ok":true,"path":"...","publicPath":"..."} or {"ok":false,"error":"..."}
     *
     * Runs on a WebView background thread — file IO is safe here; UI is posted to main.
     */
    @JavascriptInterface
    fun saveFile(name: String?, base64: String?, mime: String?): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            if (base64.isNullOrBlank()) return fail("empty content")
            val safeName = sanitizeName(name)
            val slug = appSlug(safeName)
            val bytes = Base64.decode(base64, Base64.DEFAULT)

            // 1) primary copy — app external files, exact filename
            val dir = File(context.getExternalFilesDir("htmlshell"), slug)
            if (!dir.exists() && !dir.mkdirs()) return fail("cannot create folder")
            val privateFile = File(dir, safeName)
            privateFile.writeBytes(bytes)
            val privatePath = privateFile.absolutePath

            // 2) user-visible copy — MediaStore Downloads (visible in Files by Google)
            val publicPath = writePublicCopy(bytes, safeName, mime ?: "text/html")

            Log.i(TAG, "saved private=$privatePath public=$publicPath (${bytes.size} bytes)")
            postToast("Saved: ${publicPath ?: privatePath}")
            val json = JSONObject().put("ok", true).put("path", privatePath)
            publicPath?.let { json.put("publicPath", it) }
            json.toString()
        } catch (e: Exception) {
            Log.w(TAG, "saveFile failed", e)
            fail(e.message ?: "unknown error")
        }
    }

    /** MediaStore Downloads copy under Download/htmlshell/ — no storage permission needed on API 29+. */
    @Suppress("DEPRECATION")
    private fun writePublicCopy(bytes: ByteArray, name: String, mime: String): String? {
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime.ifEmpty { "text/html" })
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/htmlshell")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return null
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

    /** appSlug: filename minus ".html" and a trailing _yyyyMMdd-HHmmss stamp, sanitized. */
    private fun appSlug(safeName: String): String {
        val stem = safeName.removeSuffix(".html")
        val slug = stem.replace(TIMESTAMP_SUFFIX, "").trim('.').trim()
        return slug.ifBlank { "export" }
    }

    /** Block path traversal and separators; keep one safe file name. */
    private fun sanitizeName(raw: String): String {
        var n = raw.trim()
        n = n.replace('\\', '_').replace('/', '_')
        n = n.replace("..", "_")
        n = n.replace(Regex("[\\x00-\\x1f]"), "")
        if (n.isBlank()) n = "export"
        if (!n.endsWith(".html")) n += ".html"
        return n
    }

    private fun fail(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()

    private fun postToast(msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        private const val TAG = "HtmlShellBridge"
        private val TIMESTAMP_SUFFIX = Regex("_\\d{8}-\\d{6}$")
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    }
}
