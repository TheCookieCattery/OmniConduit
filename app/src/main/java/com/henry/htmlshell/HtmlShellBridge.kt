package com.henry.htmlshell

import android.content.Context
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exposed to the WebView as window.HtmlShell.
 * Primary save path for in-page exports of ANY MIME type (html/json/csv/image/audio/zip...).
 *
 * All file operations live in public Downloads (Download/OmniConduit/...) — the folder
 * the user browses in Files — backed by MediaStore on API 29+. Layout:
 *   media/                       chat photos (lowercase)
 *   Drafts/                      unsaved / unnamed work (capital D)
 *   <Microapp name>/             saved micro-app files (legacy, still read)
 *   microapps/<slug>/            saved micro-app files (new writes)
 *   codehistory/<title>_<id>/    Code-mode desk: index.html + history/<entryId>.html
 *
 * The 3-arg saveFile() (no folder) routes to Drafts; the 4-arg form honors the
 * sanitized folder, which may carry one "/" for the two parents above and otherwise
 * collapses to a single segment. Names are always single segments. A one-shot migration
 * pulls legacy Android/data/.../files/htmlshell files into Download/OmniConduit.
 *
 * saveUserFile() is the SECOND, deliberate pipe: a micro-app's user-visible save writes
 * MediaStore Downloads only (Download/OmniConduit/<slug>/ by default, or the Download
 * root) and returns the relative path it really used. It never touches app-files, so it
 * reports no Android/data path; readUserFile() reads it back from the same public tree.
 */
class HtmlShellBridge(private val context: Context) {

    /**
     * JS API: window.HtmlShell.saveFile(name, base64, mime) -> String
     * Backward-compatible 3-arg form: no folder -> Download/OmniConduit/Drafts/.
     */
    @JavascriptInterface
    fun saveFile(name: String?, base64: String?, mime: String?): String {
        return saveFileImpl(name, base64, mime, null)
    }

    /**
     * JS API: window.HtmlShell.saveFile(name, base64, mime, folder) -> String
     * folder is sanitized to a single segment (blank -> Drafts); "media" and "Drafts"
     * are real system folders and are honored as-is.
     * Returns {"ok":true,"path":"...","publicPath":"...","folder":"..."}.
     */
    @JavascriptInterface
    fun saveFile(name: String?, base64: String?, mime: String?, folder: String?): String {
        return saveFileImpl(name, base64, mime, folder)
    }

    private fun saveFileImpl(name: String?, base64: String?, mime: String?, folder: String?): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            if (base64.isNullOrBlank()) return fail("empty content")
            // No migrateIfNeeded on this WRITE path: the one-shot migration copies
            // files/htmlshell -> Download/OmniConduit, so leaving it here would re-create
            // the public tree we are moving away from. It still runs from the read
            // entries (listFiles/readFile/deleteFile) only.
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val mimeType = mime?.takeIf { it.isNotBlank() } ?: HtmlShellSaver.guessMime(name)
            val result = HtmlShellSaver.save(context, bytes, name, mimeType, folder)
            val path = result.privateFile.absolutePath
            val publicPath = result.publicPath
            Log.i(TAG, "saved folder=${result.folder} path=$path public=$publicPath (${bytes.size} bytes)")
            // postToast("Saved: ${publicPath ?: path}") // silenced
            val json = JSONObject()
                .put("ok", true)
                .put("path", path)
                .put("folder", result.folder)
            publicPath?.let { json.put("publicPath", it) }
            json.toString()
        } catch (e: Exception) {
            Log.w(TAG, "saveFile failed", e)
            fail(e.message ?: "unknown error")
        }
    }

    /**
     * JS API: window.HtmlShell.saveFileToDownloads(name, base64, mime) -> String
     * Writes to the SYSTEM Downloads root (Download/), NOT Download/OmniConduit/.
     * Used by the chat-photo long-press save so the file lands where a normal
     * browser download would. Returns {"ok":true,"path":...,"publicPath":...}.
     */
    @JavascriptInterface
    fun saveFileToDownloads(name: String?, base64: String?, mime: String?): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            if (base64.isNullOrBlank()) return fail("empty content")
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val mimeType = mime?.takeIf { it.isNotBlank() } ?: HtmlShellSaver.guessMime(name)
            val result = HtmlShellSaver.saveToSystemDownloads(context, bytes, name, mimeType)
            Log.i(TAG, "saved to system Downloads: ${result.publicPath} (${bytes.size} bytes)")
            JSONObject()
                .put("ok", true)
                .put("path", result.privateFile.absolutePath)
                .put("folder", "")
                .put("publicPath", result.publicPath ?: result.privateFile.absolutePath)
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "saveFileToDownloads failed", e)
            fail(e.message ?: "unknown error")
        }
    }

    /**
     * JS API: window.HtmlShell.saveUserFile(name, base64, mime, dest, folder) -> String
     * A USER-VISIBLE save for micro-apps, written to MediaStore Downloads and nowhere
     * else. Unlike saveFile() this never touches Android/data app-files, so the path it
     * returns is one the user can actually browse.
     *
     * dest: "subfolder" (or anything else) -> Download/OmniConduit/<folder>/
     *       "root"                         -> Download/
     * Returns {"ok":true, "relativePath":"Download/OmniConduit/<slug>", "name":..., ...}
     * where relativePath is the RELATIVE_PATH actually written. On failure it returns
     * {"ok":false,"error":...} and NO path — never an app-files fallback, never a guess.
     */
    @JavascriptInterface
    fun saveUserFile(name: String?, base64: String?, mime: String?, dest: String?, folder: String?): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            if (base64.isNullOrBlank()) return fail("empty content")
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val mimeType = mime?.takeIf { it.isNotBlank() } ?: HtmlShellSaver.guessMime(name)
            val target = HtmlShellSaver.parseUserSaveDest(dest)
            val saved = HtmlShellSaver.saveUserFileToDownloads(
                context, bytes, name, mimeType, target, folder
            )
            Log.i(TAG, "saveUserFile dest=$target rel=${saved.relativePath} (${bytes.size} bytes)")
            JSONObject()
                .put("ok", true)
                .put("relativePath", saved.relativePath)
                .put("name", saved.name)
                .put("mime", saved.mime)
                .put("size", saved.size)
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "saveUserFile failed", e)
            fail(e.message ?: "unknown error")
        }
    }

    /**
     * JS API: window.HtmlShell.readUserFile(name, relativePath) -> String (JSON object)
     * Read back ONE file by the relative path saveUserFile reported, from MediaStore
     * Downloads ONLY. Deliberately does NOT consult app-files first (readFile does), so a
     * public save is never shadowed by a stale app-files copy with the same slug+name.
     */
    @JavascriptInterface
    fun readUserFile(name: String?, relativePath: String?): String {
        return try {
            val clean = validateFileName(name)
                ?: return fail("invalid filename: single path segment only (no / \\ .. or control chars)")
            val hit = HtmlShellSaver.readUserFileFromDownloads(context, clean, relativePath.orEmpty())
                ?: return fail("not found: $clean in ${relativePath.orEmpty()}")
            if (hit.size > MAX_READ_BYTES) return fail("file too large: ${hit.size} bytes exceeds $MAX_READ_BYTES")
            val bytes = HtmlShellSaver.readBytes(context, hit) ?: return fail("read failed: $clean")
            JSONObject()
                .put("ok", true)
                .put("name", hit.name)
                .put("relativePath", relativePath.orEmpty())
                .put("mime", hit.mime.ifEmpty { HtmlShellSaver.guessMime(hit.name) })
                .put("size", bytes.size)
                .put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "readUserFile failed", e)
            fail(e.message ?: "read failed")
        }
    }

    /**
     * JS API: window.HtmlShell.listFiles() -> String (JSON array)
     * Every file under the app-files root, plus the old Download/OmniConduit tree as a
     * read-only fallback; NO basename dedupe. Each entry: {name, folder, mime, size, mtime}
     * (folder "" = rows without a subfolder).
     */
    @JavascriptInterface
    fun listFiles(): String {
        return try {
            val arr = JSONArray()
            for (e in HtmlShellSaver.list(context, null)) addEntry(arr, e)
            arr.toString()
        } catch (e: Exception) {
            Log.w(TAG, "listFiles failed", e)
            JSONArray().toString()
        }
    }

    /**
     * JS API: window.HtmlShell.listFiles(folder) -> String (JSON array)
     * One folder only. Blank or null folder -> Drafts.
     */
    @JavascriptInterface
    fun listFiles(folder: String?): String {
        return try {
            val arr = JSONArray()
            for (e in HtmlShellSaver.list(context, HtmlShellSaver.sanitizeFolder(folder))) addEntry(arr, e)
            arr.toString()
        } catch (e: Exception) {
            Log.w(TAG, "listFiles(folder) failed", e)
            JSONArray().toString()
        }
    }

    /**
     * JS API: window.HtmlShell.readFile(name) -> String (JSON object)
     * Newest match across the app-files root, then Download/OmniConduit; result includes
     * its folder: {ok, name, folder, mime, size, base64}.
     */
    @JavascriptInterface
    fun readFile(name: String?): String {
        return try {
            val clean = validateFileName(name)
            if (clean == null) return fail("invalid filename: single path segment only (no / \\ .. or control chars)")
            val hit = HtmlShellSaver.find(context, clean, null)
            if (hit == null) return fail("not found: $clean")
            readResult(context, hit, clean)
        } catch (e: Exception) {
            Log.w(TAG, "readFile failed", e)
            fail(e.message ?: "read failed")
        }
    }

    /**
     * JS API: window.HtmlShell.readFile(name, folder) -> String (JSON object)
     * Exact folder + name. Blank folder -> Drafts.
     *
     * `name` may be a relative path ("history/<id>.html" — the desk-history contract);
     * it is resolved as real directories under the folder, so a snapshot written to
     * files/codehistory/<slug>/history/<id>.html reads back by that same JS name. A plain
     * basename behaves exactly as before. `folder` is passed through sanitizeFolder()'s
     * known two-level rule when it matches one, else the deeper app-files rule.
     */
    @JavascriptInterface
    fun readFile(name: String?, folder: String?): String {
        return try {
            val clean = validateReadName(name)
            if (clean == null) return fail("invalid filename: no \\ .. or control chars")
            val hit = HtmlShellSaver.find(context, clean, HtmlShellSaver.sanitizeFolderOrRelative(folder))
            if (hit == null) return fail("not found: $clean")
            readResult(context, hit, clean)
        } catch (e: Exception) {
            Log.w(TAG, "readFile(folder) failed", e)
            fail(e.message ?: "read failed")
        }
    }

    /**
     * JS API: window.HtmlShell.readFileChunk(name, folder, offset, length) -> String (JSON object)
     * ONE range slice of a stored file. Same resolution rules as readFile(name, folder) —
     * readFileChunk can never see a file that readFile could not — but the MAX_READ_BYTES
     * gate does NOT apply, because nothing whole is ever materialized: `length` bytes are
     * seeked to and returned. This is the large-file door (a 121 MB RAG PDF). Each call
     * allocates only its own slice, so a caller that walks a file in chunks keeps a single
     * chunk of footprint instead of the file's. Never use it to stream an ordinary small
     * read: readFile is cheaper and its cap is the guard rail.
     * Returns {ok, name, folder, mime, size, offset, length, eof, base64} or {ok:false, error}.
     */
    @JavascriptInterface
    fun readFileChunk(name: String?, folder: String?, offset: Long, length: Long): String {
        return try {
            val clean = validateReadName(name)
                ?: return fail("invalid filename: no \\ .. or control chars")
            if (offset < 0 || length <= 0) return fail("bad range: offset=$offset length=$length")
            if (length > MAX_CHUNK_BYTES) {
                return fail("chunk too large: $length bytes exceeds $MAX_CHUNK_BYTES")
            }
            val hit = HtmlShellSaver.find(context, clean, HtmlShellSaver.sanitizeFolderOrRelative(folder))
                ?: return fail("not found: $clean")
            val total = hit.size
            // Past EOF is an empty read, not an error: a caller walking a file it is also
            // rewriting should not have to special-case the tail.
            if (offset >= total) {
                return JSONObject()
                    .put("ok", true).put("name", clean).put("folder", hit.folder)
                    .put("mime", hit.mime.ifEmpty { HtmlShellSaver.guessMime(clean) })
                    .put("size", total).put("offset", offset).put("length", 0)
                    .put("eof", true).put("base64", "")
                    .toString()
            }
            val want = minOf(length, total - offset)
            val bytes = HtmlShellSaver.readChunk(context, hit, offset, want.toInt())
                ?: return fail("read failed: $clean")
            JSONObject()
                .put("ok", true)
                .put("name", clean)
                .put("folder", hit.folder)
                .put("mime", hit.mime.ifEmpty { HtmlShellSaver.guessMime(clean) })
                .put("size", total)
                .put("offset", offset)
                .put("length", bytes.size)
                .put("eof", offset + bytes.size >= total)
                .put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "readFileChunk failed", e)
            fail(e.message ?: "read failed")
        }
    }

    /**
     * JS API: window.HtmlShell.saveFileChunk(name, base64, mime, folder, index, offset) -> String
     * One slice of a CHUNKED write, so JS never has to base64 the whole file. index 0
     * writes (truncating anything already there); every later index APPENDS at `offset`.
     * A caller must send 0,1,2… in order — append at the stated offset is the contract,
     * so a lost or reordered slice fails loudly instead of producing a silently shifted
     * file. The finished bytes are exactly those saveFile(name, …) would have written.
     *
     * The first slice writes through HtmlShellSaver.save() (same media folder, same name
     * rules), which lands in the app-files store — the very path readFileChunk() and
     * readFile() resolve, so the row needs no extra bookkeeping. Later slices append to
     * that same private file. Nothing is ever re-copied: no slice rewrites the bytes
     * already on disk, so a 121 MB write costs one chunk of memory, not one file's.
     *
     * Returns {"ok":true,"path":...,"folder":...,"index":n,"offset":n,"bytes":n} or {ok:false,error}.
     */
    @JavascriptInterface
    fun saveFileChunk(
        name: String?,
        base64: String?,
        mime: String?,
        folder: String?,
        index: Int,
        offset: Long
    ): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            if (base64 == null) return fail("empty content")
            if (index < 0) return fail("bad chunk index: $index")
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (index == 0) {
                val mimeType = mime?.takeIf { it.isNotBlank() } ?: HtmlShellSaver.guessMime(name)
                val result = HtmlShellSaver.save(context, bytes, name, mimeType, folder)
                JSONObject()
                    .put("ok", true)
                    .put("path", result.privateFile.absolutePath)
                    .put("folder", result.folder)
                    .put("index", index)
                    .put("offset", offset)
                    .put("bytes", bytes.size)
                    .toString()
            } else {
                val ok = HtmlShellSaver.appendChunk(context, name, folder, offset, bytes)
                if (!ok) return fail("append failed for chunk $index at $offset")
                JSONObject()
                    .put("ok", true)
                    .put("index", index)
                    .put("offset", offset)
                    .put("bytes", bytes.size)
                    .toString()
            }
        } catch (e: Exception) {
            Log.w(TAG, "saveFileChunk failed at index=$index offset=$offset", e)
            fail(e.message ?: "chunk write failed")
        }
    }

    /**
     * JS API: window.HtmlShell.finishChunkedSave(name, folder) -> String (JSON object)
     * Close out a chunked write: verify the accumulated length, then refresh the public
     * MediaStore mirror once so the user sees the complete file. Returns {ok, name, size}.
     */
    @JavascriptInterface
    fun finishChunkedSave(name: String?, folder: String?): String {
        return try {
            if (name.isNullOrBlank()) return fail("empty filename")
            val size = HtmlShellSaver.finishChunkedSave(context, name, folder)
                ?: return fail("no partial file for $name")
            JSONObject().put("ok", true).put("name", name).put("size", size).toString()
        } catch (e: Exception) {
            Log.w(TAG, "finishChunkedSave failed", e)
            fail(e.message ?: "finish failed")
        }
    }

    /**
     * JS API: window.HtmlShell.deleteFile(name, folder) -> String (JSON object)
     * Deletes one file in one folder (blank folder -> Drafts) from the app-files root,
     * falling back to the old Download/OmniConduit tree.
     * Returns {ok:true, name, folder} or {ok:false, error}.
     */
    @JavascriptInterface
    fun deleteFile(name: String?, folder: String?): String {
        return try {
            val clean = validateFileName(name)
            if (clean == null) return fail("invalid filename: single path segment only (no / \\ .. or control chars)")
            val f = HtmlShellSaver.sanitizeFolder(folder)
            if (!HtmlShellSaver.delete(context, clean, f)) return fail("not found: $clean")
            JSONObject().put("ok", true).put("name", clean).put("folder", f).toString()
        } catch (e: Exception) {
            Log.w(TAG, "deleteFile failed", e)
            fail(e.message ?: "delete failed")
        }
    }

    /**
     * JS API: window.HtmlShell.getAllowlist() -> String (JSON object)
     * { defaults:[...], extras:[...], merged:[...] } — defaults are the hardcoded
     * NetworkPolicy set, extras are the user-added hosts. Read-only.
     */
    @JavascriptInterface
    fun getAllowlist(): String {
        return try {
            val extras = readAllowedHttpsExtras(context)
            val merged = ALLOWED_HTTPS_BUILTINS + extras
            JSONObject()
                .put("defaults", JSONArray(ALLOWED_HTTPS_BUILTINS.toList().sorted()))
                .put("extras", JSONArray(extras.toList().sorted()))
                .put("merged", JSONArray(merged.toList().sorted()))
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "getAllowlist failed", e)
            fail(e.message ?: "getAllowlist failed")
        }
    }

    /**
     * JS API: window.HtmlShell.setAllowlistExtras(jsonArrayString) -> String (JSON object)
     * Replaces the extras set only (defaults are never touched). Accepts a JSON array
     * of host strings; hosts are normalized to bare lowercase. Returns
     * {ok:true, extras:[...]} or {ok:false, error}.
     */
    @JavascriptInterface
    fun setAllowlistExtras(jsonArrayString: String?): String {
        return try {
            if (jsonArrayString.isNullOrBlank()) return fail("empty payload")
            val arr = JSONArray(jsonArrayString)
            val hosts = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val h = normalizeHost(arr.optString(i, null))
                if (h == null) return fail("invalid host at index $i")
                hosts.add(h)
            }
            val stored = writeAllowedHttpsExtras(context, hosts)
            JSONObject()
                .put("ok", true)
                .put("extras", JSONArray(stored.toList().sorted()))
                .toString()
        } catch (e: Exception) {
            Log.w(TAG, "setAllowlistExtras failed", e)
            fail(e.message ?: "invalid JSON array")
        }
    }

    /**
     * JS API: window.HtmlShell.openExternal(url, callbackName) -> void
     *
     * The About page's .about-link handler calls this so a tap LEAVES the WebView. The
     * MainActivity opener applies the NetworkPolicy gate (isAllowedHttps) and fires
     * Intent.ACTION_VIEW at the system browser, then invokes window[callbackName] with
     * the JSON answer {ok:true} or {ok:false, error:"<specific reason>"}. Nothing is ever
     * loaded inside the asset WebView, and a host the policy refuses is reported by name.
     * Same gate as shouldOverrideUrlLoading: one opener, no second allowlist.
     */
    @JavascriptInterface
    fun openExternal(url: String?, callbackName: String?) {
        try {
            val activity = context as? MainActivity
            if (activity != null) {
                activity.openExternalAsync(url, callbackName)
            } else {
                /* No WebView left to call back into; the answer stays a page error and the
                   native Toast carries the reason, so this is never silent. */
                postToast("External open failed: the app is not available.")
            }
        } catch (e: Exception) {
            Log.w(TAG, "openExternal failed", e)
            postToast("External open failed: " + (e.message ?: "unknown error"))
        }
    }

    private fun addEntry(arr: JSONArray, e: HtmlShellSaver.StoredFile) {
        arr.put(JSONObject()
            .put("name", e.name)
            .put("folder", e.folder)
            .put("mime", e.mime)
            .put("size", e.size)
            .put("mtime", e.mtime))
    }

    private fun readResult(context: Context, hit: HtmlShellSaver.StoredFile, clean: String): String {
        if (hit.size > MAX_READ_BYTES) return fail("file too large: ${hit.size} bytes exceeds $MAX_READ_BYTES")
        val bytes = HtmlShellSaver.readBytes(context, hit) ?: return fail("read failed: $clean")
        if (bytes.size > MAX_READ_BYTES) return fail("file too large: ${bytes.size} bytes exceeds $MAX_READ_BYTES")
        return JSONObject()
            .put("ok", true)
            .put("name", clean)
            .put("folder", hit.folder)
            .put("mime", hit.mime.ifEmpty { HtmlShellSaver.guessMime(clean) })
            .put("size", bytes.size)
            .put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .toString()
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

    /**
     * Name for a READ: like validateFileName(), but a relative path with "/" separators is
     * allowed (the desk-history read is readFile("history/<id>.html", "codehistory/<slug>")).
     * Still rejects traversal, backslashes and control chars, so it cannot escape the
     * folder it is joined to. Kept separate from validateFileName() so every WRITE and the
     * delete path keep the strict single-segment rule.
     */
    private fun validateReadName(name: String?): String? {
        if (name == null) return null
        val n = name.trim()
        if (n.isEmpty() || n == "." || n == "..") return null
        if (n.length > 255) return null
        if (n.contains("..") || n.any { it == '\\' || it < ' ' }) return null
        if (n.split('/').any { it.isBlank() || it == "." || it == ".." }) return null
        return n
    }

    private fun fail(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()

    private fun postToast(msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        /**
         * Ceiling for the whole-file doors (readFile / readUserFile). NOT a ceiling for
         * readFileChunk: a file larger than this is read in ranges instead, and the limit
         * that remains is the chunk size. Public so a caller can size a chunk from it.
         */
        const val MAX_READ_BYTES = 16 * 1024 * 1024
        /** Largest single range slice readFileChunk will return. */
        private const val MAX_CHUNK_BYTES = 8 * 1024 * 1024
        private const val TAG = "HtmlShellBridge"
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    }
}
