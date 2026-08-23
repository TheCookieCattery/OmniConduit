package com.henry.htmlshell

import android.content.Context
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.widget.Toast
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
        private const val TAG = "HtmlShellBridge"
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    }
}
