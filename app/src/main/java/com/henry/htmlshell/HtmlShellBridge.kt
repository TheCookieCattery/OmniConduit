package com.henry.htmlshell

import android.content.Context
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.widget.Toast
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exposed to the WebView as window.HtmlShell.
 * Primary save path for in-page exports of ANY MIME type (html/json/csv/image/audio/zip...).
 */
class HtmlShellBridge(private val context: Context) {

    /**
     * JS API: window.HtmlShell.saveFile(name, base64, mime) -> String
     *
     * @param name   full file name with extension, e.g. "note_20260823-120000.json"
     * @param base64 base64-encoded file bytes
     * @param mime   MIME type (inferred from the name extension when empty)
     * @return JSON: {"ok":true,"path":"...","publicPath":"..."} or {"ok":false,"error":"..."}
     *
     * Runs on a WebView background thread — file IO is safe here; UI is posted to main.
     */
    @JavascriptInterface
    fun saveFile(name: String?, base64: String?, mime: String?): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            if (base64.isNullOrBlank()) return fail("empty content")
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val mimeType = mime?.takeIf { it.isNotBlank() } ?: guessMime(name)
            val result = HtmlShellSaver.save(context, bytes, name, mimeType)
            val privatePath = result.privateFile.absolutePath
            val publicPath = result.publicPath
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

    /**
     * JS API: window.HtmlShell.listFiles() -> String (JSON array)
     *
     * Metadata only, no file bodies: [{name, mime, size, mtime}].
     * Walks the same htmlshell folder saveFile writes to, including its
     * one-level <appSlug>/ subdirectories. Duplicate basenames keep the most
     * recently modified file. Each entry is a single path segment.
     */
    @JavascriptInterface
    fun listFiles(): String {
        return try {
            val root = context.getExternalFilesDir("htmlshell")
            val arr = JSONArray()
            if (root != null && root.exists()) {
                val dirs = listOf(root) + (root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList())
                val seen = HashSet<String>()
                for (dir in dirs) {
                    val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
                    for (f in files) {
                        val nm = f.name
                        if (nm.isBlank() || !seen.add(nm)) continue
                        arr.put(JSONObject()
                            .put("name", nm)
                            .put("mime", guessMime(nm))
                            .put("size", f.length())
                            .put("mtime", f.lastModified()))
                    }
                }
            }
            arr.toString()
        } catch (e: Exception) {
            Log.w(TAG, "listFiles failed", e)
            JSONArray().toString()
        }
    }

    /**
     * JS API: window.HtmlShell.readFile(name) -> String (JSON object)
     *
     * {ok:true, name, mime, size, base64} or {ok:false, error}.
     * Rejects empty names, path separators, "..", control chars; refuses to
     * read files over MAX_READ_BYTES instead of truncating them.
     */
    @JavascriptInterface
    fun readFile(name: String?): String {
        return try {
            val clean = validateFileName(name)
            if (clean == null) return fail("invalid filename: single path segment only (no / \\ .. or control chars)")
            val root = context.getExternalFilesDir("htmlshell")
            val hit = findFile(root, clean)
            if (hit == null) return fail("not found: $clean")
            val size = hit.length()
            if (size > MAX_READ_BYTES) return fail("file too large: $size bytes exceeds $MAX_READ_BYTES")
            val bytes = hit.readBytes()
            JSONObject()
                .put("ok", true)
                .put("name", clean)
                .put("mime", guessMime(clean))
                .put("size", size)
                .put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "readFile failed", e)
            fail(e.message ?: "read failed")
        }
    }

    /** Single path segment, no traversal, no control chars; null when invalid. */
    private fun validateFileName(name: String?): String? {
        if (name == null) return null
        val n = name.trim()
        if (n.isEmpty() || n == "." || n == "..") return null
        if (n.length > 255) return null
        if (n.contains("..") || n.any { it == '/' || it == '\\' || it < ' ' }) return null
        return n
    }

    /** Direct child of the htmlshell folder first, then one level down (<appSlug>/<name>). */
    private fun findFile(root: File?, name: String): File? {
        if (root == null || !root.exists()) return null
        val direct = File(root, name)
        if (direct.isFile) return direct
        var best: File? = null
        for (d in root.listFiles()?.filter { it.isDirectory } ?: emptyList()) {
            val f = File(d, name)
            if (f.isFile && (best == null || f.lastModified() > best.lastModified())) best = f
        }
        return best
    }

    /** Best-effort MIME from the file extension when the page passes none. */
    private fun guessMime(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> "text/html"
            "json" -> "application/json"
            "csv" -> "text/csv"
            "txt" -> "text/plain"
            "md" -> "text/markdown"
            "xml" -> "application/xml"
            "yaml", "yml" -> "application/x-yaml"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            else -> "application/octet-stream"
        }
    }

    private fun fail(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()

    private fun postToast(msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        private const val MAX_READ_BYTES = 16 * 1024 * 1024
        private const val TAG = "HtmlShellBridge"
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    }
}
