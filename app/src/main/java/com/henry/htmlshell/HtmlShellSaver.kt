package com.henry.htmlshell

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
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
 *
 * STORAGE CONTRACT — the library IS public Downloads, not app-private storage.
 * One level under Download/OmniConduit (what the user browses in Files), plus a
 * second level for exactly three parents:
 *   Download/OmniConduit/media/                      chat photos (lowercase "media")
 *   Download/OmniConduit/Drafts/                     unsaved / unnamed work (capital "Drafts")
 *   Download/OmniConduit/<Microapp name>/            saved micro-app files (legacy layout)
 *   Download/OmniConduit/microapps/<slug>/           NEW saved micro-app files
 *   Download/OmniConduit/codehistory/<title>_<id>/   NEW Code-mode desk (index.html +
 *                                                    history/<entryId>.html)
 *   Download/OmniConduit/chats/<file>.json           NEW workspace exports (chats/ parent)
 * Old un-prefixed folders are never moved or rewritten: readers keep resolving them
 * from the folder recorded on the micro-app item / chat. Only new writes use the
 * two prefixed parents, and nothing deeper than those two levels is stored or listed.
 *
 * Android 10+ (API 29+): everything goes through MediaStore.Downloads
 * (RELATIVE_PATH = "Download/OmniConduit/<folder>/"). No dual-write, no extra
 * public-copy helper — Download IS the store.
 * Android 9 and below (API < 29): scoped storage does not exist and we
 * deliberately do not request WRITE_EXTERNAL_STORAGE, so save/list/read/delete
 * fall back to the app-private getExternalFilesDir("htmlshell") store — the
 * only permission-free option on those devices. This is a fallback, not a
 * second write: one store is used per device, never both.
 *
 * A one-shot migration copies legacy Android/data/.../files/htmlshell files
 * into Download/OmniConduit (old lowercase "drafts" -> "Drafts", root files ->
 * "Drafts", app-slug folders kept as-is) and leaves the old copies in place.
 */
object HtmlShellSaver {

    const val DRAFTS_FOLDER = "Drafts"
    const val MEDIA_FOLDER = "media"

    /** The only parents allowed a second level (microapps/<slug>, codehistory/<slug>,
     *  chats/<file>). Everything else stays a single segment.
     *  "chats" is flat on purpose for now: workspace exports land as chats/<file>.json
     *  beside the future per-chat files. Live transcripts still live in localStorage. */
    const val MICROAPPS_FOLDER = "microapps"
    const val CODEHISTORY_FOLDER = "codehistory"
    const val CHATS_FOLDER = "chats"

    /** Third level under codehistory/<slug>/, holding one file per desk history entry. */
    private const val HISTORY_FOLDER = "history"

    private val NESTED_PARENTS = setOf(
        MICROAPPS_FOLDER.lowercase(),
        CODEHISTORY_FOLDER.lowercase(),
        CHATS_FOLDER.lowercase()
    )

    /** MediaStore RELATIVE_PATH prefix, e.g. "Download/OmniConduit/". */
    private val RELATIVE_BASE = Environment.DIRECTORY_DOWNLOADS + "/OmniConduit/"

    /** MediaStore RELATIVE_PATH for the system Downloads ROOT, e.g. "Download/". */
    private val RELATIVE_ROOT = Environment.DIRECTORY_DOWNLOADS + "/"

    /** Legacy prefix for files saved under the old htmlshell folder. Read-only fallback. */
    private val LEGACY_RELATIVE_BASE = Environment.DIRECTORY_DOWNLOADS + "/htmlshell/"

    /** Metadata of one stored file; uri is null on the pre-Q legacy fallback and on
     *  every app-files row (those are read by savedPath, set only by appFileRow). */
    data class StoredFile(
        val name: String,
        val folder: String,
        val mime: String,
        val size: Long,
        val mtime: Long,
        val uri: Uri?,
        val savedPath: String = ""
    )

    data class Result(val privateFile: File, val publicPath: String?, val folder: String)

    /**
     * Write bytes into the current store. folder is sanitized; blank -> Drafts.
     *
     * On API 29+ new library writes go to the app-owned external files dir
     * (Android/data/<pkg>/files/<folder>/<name>) via saveToAppFiles. An existing file at
     * the same folder+name is overwritten in place (plain File write, no "file (1).html").
     *
     * The NAME may be a relative path ("history/<id>.html"): on the app-files path it is
     * resolved as real directories, so the desk history lands at
     * files/codehistory/<slug>/history/<id>.html. sanitizeName() (single segment, "/" -> "_")
     * is still what the flat callers get — saveLegacy below, saveToSystemDownloads and the
     * MediaStore DISPLAY_NAME writers — so no separator can ever reach a single-segment
     * destination. Only the folder is normalized by sanitizeFolder()'s two-level rule.
     *
     * saveToDownloads() (MediaStore/Download/OmniConduit) is deliberately NOT called here
     * anymore. It is retained unchanged as the READER for the old public tree until the
     * remaining read paths move over.
     *
     * Note: if saveToAppFiles fails (returns null) this now throws. The existing bridge
     * catch already turns that into {"ok":false,...}; it must not silently fall back to
     * Download/OmniConduit or files/htmlshell, so that no new file ever lands there again.
     * Pre-Q (API < 29) is unchanged: saveLegacy into getExternalFilesDir("htmlshell").
     */
    fun save(context: Context, bytes: ByteArray, name: String, mime: String, folder: String? = null): Result {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // App-files writes keep the caller's relative NAME intact so the desk-history
            // contract (saveFile("history/<id>.html", ..., "codehistory/<slug>")) creates a
            // real history/ directory. sanitizeRelativeName() splits on "/" and sanitizes
            // each segment, so this is the same single-segment safety net as sanitizeName()
            // plus real nesting — NOT a loosened sanitizer. flattening the name here first
            // (sanitizeName) is exactly what used to produce the flat "history_<id>.html".
            val folderName = sanitizeAppFilesFolder(folder)
            saveToAppFiles(context, bytes, name, mime, folderName)
                ?: throw java.io.IOException("saveToAppFiles failed: $folderName/$name")
        } else {
            // Pre-Q legacy store is a flat single-segment tree: one directory, one name.
            val safeName = sanitizeName(name)
            saveLegacy(context, bytes, safeName, mime, sanitizeFolder(folder))
        }
    }

    /**
     * Write bytes into the SYSTEM Downloads root (Download/), NOT Download/OmniConduit/.
     * Used for user-facing downloads (e.g. long-press a chat photo) so the file shows up
     * exactly where a normal browser download lands. No subfolder is created.
     * On API 29+ MediaStore.Downloads needs no permission (scoped storage, app-owned row).
     */
    fun saveToSystemDownloads(context: Context, bytes: ByteArray, name: String, mime: String): Result {
        val safeName = sanitizeName(name)
        val mimeType = mime.ifBlank { guessMime(safeName) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = Environment.DIRECTORY_DOWNLOADS + "/"
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType.ifEmpty { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val existing = findRow(resolver, relPath, safeName)
            val uri = if (existing != null) {
                resolver.update(existing, values, null, null)
                existing
            } else {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw java.io.IOException("MediaStore insert failed")
            }
            try {
                resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                    ?: throw java.io.IOException("MediaStore open failed")
            } finally {
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            val publicPath = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                safeName
            ).absolutePath
            return Result(File(publicPath), publicPath, "")
        }
        // Pre-Q: public Downloads dir, no MediaStore.
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val out = File(dir, safeName)
        out.parentFile?.mkdirs()
        out.writeBytes(bytes)
        return Result(out, out.absolutePath, "")
    }

    // ---------------- Public user-file saves (MicroApp.saveUserFile) ----------------
    //
    // A SECOND, DELIBERATE pipe beside save(). save() owns app-owned library writes and
    // keeps its no-fallback throw; this one owns USER-VISIBLE saves and must never touch
    // app-files, so a caller can promise the user a path they can browse. Two destinations:
    //   "subfolder" (default) -> Download/OmniConduit/<slug>/   (reuses saveToDownloads)
    //   "root"                -> Download/                       (reuses saveToSystemDownloads)
    // The relative path returned is the one MediaStore was actually given, so a caller
    // never has to compose (and therefore never has to lie about) the location.

    /** Destination selector for saveUserFileToDownloads(). */
    enum class UserSaveDest { SUBFOLDER, ROOT }

    /** Parsed destination: unknown/blank input -> SUBFOLDER (the documented default). */
    fun parseUserSaveDest(raw: String?): UserSaveDest =
        if (raw?.trim().equals("root", ignoreCase = true)) UserSaveDest.ROOT else UserSaveDest.SUBFOLDER

    /**
     * A public save and the path it really used. relativePath is the MediaStore
     * RELATIVE_PATH with its trailing "/" removed, e.g. "Download/OmniConduit/md-truncator"
     * or "Download" — always the value handed to the store, never a recomposed guess.
     */
    data class UserSave(
        val relativePath: String,
        val name: String,
        val mime: String,
        val size: Long
    )

    /**
     * MediaStore Downloads writer for MicroApp.saveUserFile(). Reuses the two existing
     * writers rather than adding a third: saveToDownloads for the OmniConduit subfolder,
     * saveToSystemDownloads for the Download root. Both already clear IS_PENDING and
     * overwrite a same-folder+name row in place.
     *
     * Never falls back to app-files and never fabricates a path: on API 29+ a failed
     * insert throws out of saveToDownloads()/saveToSystemDownloads() and the bridge turns
     * that into {"ok":false,...}. Pre-Q writes the public Downloads dir directly (no
     * MediaStore row), which is the same pre-Q behaviour the rest of the class has.
     */
    fun saveUserFileToDownloads(
        context: Context,
        bytes: ByteArray,
        name: String,
        mime: String,
        dest: UserSaveDest,
        folder: String?
    ): UserSave {
        val safeName = sanitizeName(name)
        val mimeType = mime.ifBlank { guessMime(safeName) }
        val slug = sanitizeSegment(folder.orEmpty()).ifBlank { DRAFTS_FOLDER }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return when (dest) {
                UserSaveDest.ROOT -> {
                    saveToSystemDownloads(context, bytes, safeName, mimeType)
                    UserSave(RELATIVE_ROOT.trimEnd('/'), safeName, mimeType, bytes.size.toLong())
                }
                UserSaveDest.SUBFOLDER -> {
                    saveToDownloads(context, bytes, safeName, mimeType, slug)
                    UserSave((RELATIVE_BASE + slug).trimEnd('/'), safeName, mimeType, bytes.size.toLong())
                }
            }
        }
        // Pre-Q: public Downloads, real directories, no MediaStore row. No relative path is
        // claimed because no MediaStore RELATIVE_PATH exists on this path.
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = when (dest) {
            UserSaveDest.ROOT -> base
            UserSaveDest.SUBFOLDER -> File(base, "OmniConduit/$slug")
        }
        dir.mkdirs()
        File(dir, safeName).writeBytes(bytes)
        return UserSave("", safeName, mimeType, bytes.size.toLong())
    }

    /**
     * Read back ONE file by the relative path a UserSave reported, from MediaStore
     * Downloads ONLY. This is the deliberate counterpart to list()/find(): those try
     * app-files first, which would shadow a public save that shares a name with a stale
     * app-files copy of the same slug. Only saveUserFile callers use this.
     *
     * relPath is the exact string UserSave.relativePath returned, but it is still
     * re-validated here (single "Download/..." prefix, no traversal) so a page cannot
     * aim this at an arbitrary directory.
     */
    fun readUserFileFromDownloads(context: Context, name: String, relPath: String): StoredFile? {
        val safeName = sanitizeName(name)
        val rel = relPath.trim().trimEnd('/')
        if (rel != RELATIVE_ROOT.trimEnd('/') && !rel.startsWith(RELATIVE_BASE.trimEnd('/') + "/")) return null
        if (rel.contains("..") || rel.any { it < ' ' }) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        // folder "" -> the exact-match branch with base + "" + "/" == rel + "/", which is
        // the RELATIVE_PATH UserSave reported. Passing null here would widen it to a LIKE.
        return findFromDownloadsBase(context, safeName, "", rel + "/")
    }

    /** List files. On Q+: app-files root FIRST (Android/data/<pkg>/files/...), then the old
     *  Download/OmniConduit tree as a read-only fallback so files saved before the move
     *  still appear. Nothing is copied between the two roots.
     *  folder == null -> everything (folder "" for rows without a subfolder);
     *  folder != null -> only that exact folder. */
    fun list(context: Context, folder: String?): List<StoredFile> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val out = ArrayList<StoredFile>()
            out.addAll(listFromAppFiles(context, folder))
            out.addAll(listFromDownloads(context, folder))
            out.sortWith(compareBy<StoredFile> { it.folder }.thenByDescending { it.mtime })
            out
        } else {
            listLegacy(context, folder)
        }
    }

    /** Newest row matching name. On Q+: app-files first (folder == null -> across the whole
     *  app-files root, else that exact folder at any depth), then Download/OmniConduit. */
    fun find(context: Context, name: String, folder: String?): StoredFile? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            findFromAppFiles(context, name, folder)
                ?: findFromDownloads(context, name, folder)
        } else {
            findLegacy(context, name, folder)
        }
    }

    /**
     * Read [length] bytes starting at [offset] from one stored row — a RANGE read, so the
     * caller never has to hold the whole file. Resolves the row exactly as readBytes() does
     * (app-files by savedPath, MediaStore by uri, pre-Q by folder+name) but only allocates
     * the slice it returns. Returns null on failure; a short slice at EOF is returned as-is
     * so a caller can walk to the end without knowing the exact size.
     */
    fun readChunk(context: Context, stored: StoredFile, offset: Long, length: Int): ByteArray? {
        if (offset < 0 || length < 0) return null
        return try {
            if (stored.savedPath.isNotEmpty()) {
                val f = File(stored.savedPath)
                if (f.isFile) readFileRange(f, offset, length) else null
            } else {
                val uri = stored.uri
                if (uri != null) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        input.skipFully(offset)
                        readAtMost(input, length)
                    }
                } else {
                    val root = context.getExternalFilesDir("htmlshell")
                    val f = if (root != null) File(File(root, stored.folder), stored.name) else null
                    if (f != null && f.isFile) readFileRange(f, offset, length) else null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "chunk read failed: ${stored.name} @$offset+$length", e)
            null
        }
    }

    private fun readFileRange(f: File, offset: Long, length: Int): ByteArray? =
        java.io.RandomAccessFile(f, "r").use { raf ->
            raf.seek(offset)
            readAtMost(raf, length)
        }

    /** Position a stream at [offset], falling back to reading when skip() stalls (some
     *  content providers report a skip of 0), so a range read never lands in the wrong place. */
    private fun java.io.InputStream.skipFully(offset: Long) {
        var left = offset
        val buf = ByteArray(64 * 1024)
        while (left > 0) {
            val n = skip(left)
            if (n > 0) { left -= n; continue }
            val r = read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) return   // shorter than the offset: readAtMost returns what is left
            left -= r
        }
    }

    /** Up to [length] bytes from a file already seeked to the offset; a SHORT array at EOF
     *  rather than an exception or a padded buffer. */
    private fun readAtMost(raf: java.io.RandomAccessFile, length: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(length, 1 shl 20))
        val buf = ByteArray(64 * 1024)
        var left = length
        while (left > 0) {
            val r = raf.read(buf, 0, minOf(buf.size, left))
            if (r < 0) break
            out.write(buf, 0, r)
            left -= r
        }
        return out.toByteArray()
    }

    /** Up to [length] bytes from any binary stream; a SHORT array at EOF rather than an
     *  exception or a padded buffer, so a caller walks the tail without knowing the size. */
    private fun readAtMost(src: java.io.InputStream, length: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(length, 1 shl 20))
        val buf = ByteArray(64 * 1024)
        var left = length
        while (left > 0) {
            val r = src.read(buf, 0, minOf(buf.size, left))
            if (r < 0) break
            out.write(buf, 0, r)
            left -= r
        }
        return out.toByteArray()
    }

    fun readBytes(context: Context, stored: StoredFile): ByteArray? {
        // App-files rows are identified by savedPath (uri is null for them, same as the
        // pre-Q rows) and are always read from disk.
        if (stored.savedPath.isNotEmpty()) return readAppFile(context, stored)
        val uri = stored.uri
        if (uri != null) {
            return try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: Exception) {
                Log.w(TAG, "read failed", e)
                null
            }
        }
        // pre-Q legacy fallback: uri is null, path is derived from folder+name
        return try {
            val root = context.getExternalFilesDir("htmlshell") ?: return null
            File(File(root, stored.folder), stored.name).readBytes()
        } catch (e: Exception) {
            Log.w(TAG, "legacy read failed", e)
            null
        }
    }

    /** Delete one file in one folder. On Q+: app-files first, then Download/OmniConduit.
     *  Returns false when neither store has a matching file. */
    fun delete(context: Context, name: String, folder: String): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            deleteFromAppFiles(context, name, folder) || deleteFromDownloads(context, name, folder)
        } else {
            deleteLegacy(context, name, folder)
        }
    }

    /** One-shot migration of legacy Android/data/.../files/htmlshell into Download/OmniConduit.
     *  Old copies are kept. Returns the number of files copied (0 when already done). */
    fun migrateIfNeeded(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val prefs = context.getSharedPreferences(MIGRATION_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(MIGRATION_DONE_KEY, false)) return 0
        var copied = 0
        try {
            val oldRoot = context.getExternalFilesDir("htmlshell")
            if (oldRoot != null && oldRoot.exists()) {
                val dirs = listOf(oldRoot) +
                    (oldRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList())
                for (d in dirs) {
                    val folder = when {
                        d == oldRoot -> DRAFTS_FOLDER
                        d.name.equals("drafts", ignoreCase = true) -> DRAFTS_FOLDER
                        else -> d.name
                    }
                    for (f in d.listFiles()?.filter { it.isFile } ?: emptyList()) {
                        try {
                            save(context, f.readBytes(), f.name, guessMime(f.name), folder)
                            copied++
                        } catch (e: Exception) {
                            Log.w(TAG, "migration copy failed: ${f.absolutePath}", e)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "migration failed", e)
        }
        prefs.edit().putBoolean(MIGRATION_DONE_KEY, true).apply()
        Log.i(TAG, "htmlshell migration: copied $copied file(s) into Download/OmniConduit")
        return copied
    }

    // ---------------- API 29+ : MediaStore.Downloads is the store ----------------

    @SuppressLint("ObsoleteSdkInt", "DEPRECATION")
    private fun saveToDownloads(
        context: Context,
        bytes: ByteArray,
        name: String,
        mime: String,
        folder: String
    ): Result {
        val resolver = context.contentResolver
        val relPath = RELATIVE_BASE + folder + "/"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
            put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        // Overwrite an existing row with the same folder+name instead of creating "name (1)".
        val existing = findRow(resolver, relPath, name)
        val uri = if (existing != null) {
            resolver.update(existing, values, null, null)
            existing
        } else {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("MediaStore insert failed")
        }
        try {
            resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                ?: throw java.io.IOException("MediaStore open failed")
        } finally {
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        }
        val publicPath = publicFilePath(folder, name)
        return Result(File(publicPath), publicPath, folder)
    }

    /** Display path, e.g. /storage/emulated/0/Download/OmniConduit/<folder>/<name>. */
    @SuppressLint("ObsoleteSdkInt", "DEPRECATION")
    private fun publicFilePath(folder: String, name: String): String =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "OmniConduit/$folder/$name"
        ).absolutePath

    private fun findRow(resolver: ContentResolver, relPath: String, name: String): Uri? {
        val projection = arrayOf(MediaStore.Downloads._ID)
        val sel = "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} = ?"
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, sel,
            arrayOf(relPath, name), null
        )?.use { c ->
            if (c.moveToFirst()) {
                return ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
            }
        }
        return null
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun listFromDownloads(context: Context, folder: String?): List<StoredFile> {
        val out = ArrayList<StoredFile>()
        out.addAll(listFromDownloadsBase(context, folder, RELATIVE_BASE))
        out.addAll(listFromDownloadsBase(context, folder, LEGACY_RELATIVE_BASE))
        out.sortWith(compareBy<StoredFile> { it.folder }.thenByDescending { it.mtime })
        return out
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun listFromDownloadsBase(context: Context, folder: String?, base: String): List<StoredFile> {
        val out = ArrayList<StoredFile>()
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.RELATIVE_PATH,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED
        )
        val sel = if (folder != null) {
            "${MediaStore.Downloads.RELATIVE_PATH} = ?"
        } else {
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        }
        val args = if (folder != null) arrayOf(base + folder + "/")
        else arrayOf(base + "%")
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, sel, args, null
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val iRel = c.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
            val iMod = c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
            while (c.moveToNext()) {
                val rel = c.getString(iRel) ?: continue
                val name = c.getString(iName) ?: continue
                if (name.isBlank()) continue
                val sub = subfolderOf(rel, base) ?: continue
                if (sub.count { it == '/' } > 1) continue // at most one level: <parent>/<slug>
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(iId))
                out.add(
                    StoredFile(
                        name, sub, c.getString(iMime) ?: guessMime(name),
                        c.getLong(iSize), c.getLong(iMod) * 1000L, uri
                    )
                )
            }
        }
        return out
    }

    /** "Download/OmniConduit/" -> "" ; "Download/OmniConduit/Drafts/" -> "Drafts". Null when not under base. */
    private fun subfolderOf(relPath: String, base: String = RELATIVE_BASE): String? {
        if (!relPath.startsWith(base)) return null
        var rest = relPath.substring(base.length)
        if (rest.endsWith("/")) rest = rest.dropLast(1)
        return rest
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun findFromDownloads(context: Context, name: String, folder: String?): StoredFile? {
        return findFromDownloadsBase(context, name, folder, RELATIVE_BASE)
            ?: findFromDownloadsBase(context, name, folder, LEGACY_RELATIVE_BASE)
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun findFromDownloadsBase(context: Context, name: String, folder: String?, base: String): StoredFile? {
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.RELATIVE_PATH,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED
        )
        val sel = if (folder != null) {
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?"
        } else {
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        }
        val args = if (folder != null) arrayOf(name, base + folder + "/")
        else arrayOf(name, base + "%")
        val order = "${MediaStore.Downloads.DATE_MODIFIED} DESC, ${MediaStore.Downloads._ID} DESC"
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, sel, args, order
        )?.use { c ->
            if (c.moveToFirst()) {
                val rel = c.getString(c.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)) ?: return null
                val sub = subfolderOf(rel, base) ?: return null
                val nm = c.getString(c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)) ?: name
                val uri = ContentUris.withAppendedId(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Downloads._ID))
                )
                return StoredFile(
                    nm, sub,
                    c.getString(c.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)) ?: guessMime(nm),
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)),
                    c.getLong(c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)) * 1000L,
                    uri
                )
            }
        }
        return null
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun deleteFromDownloads(context: Context, name: String, folder: String): Boolean {
        val sel = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?"
        val rows = context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, sel,
            arrayOf(name, RELATIVE_BASE + folder + "/")
        )
        return rows > 0
    }

    // ---------------- App-files root (Chunk 1: helpers only, NOT wired up) ----------------
    //
    // Intended destination for library writes, replacing Download/OmniConduit/:
    //   context.getExternalFilesDir(null)/<folder>/<name>
    // i.e. /storage/emulated/0/Android/data/<applicationId>/files/<folder>/<name>
    //
    // These functions have NO caller yet: save(), list(), find(), readBytes() and
    // delete() still use MediaStore/Download/OmniConduit (saveToDownloads) and the pre-Q
    // fallback (legacyRoot). Wiring them in is a later chunk, so device behaviour is
    // unchanged by this section. Deliberately unrelated to legacyRoot()/("htmlshell").

    /**
     * Root for app-owned library writes: files/ directly under the app's external dir.
     * Null when external storage is unavailable — callers must treat that as a failure.
     * NOTE: this tree is removed on uninstall and on "Clear data".
     */
    fun appFilesRoot(context: Context): File? = context.getExternalFilesDir(null)

    /**
     * Absolute path for a stored file: appFilesRoot/<folder>/<name>.
     * folder may carry additional "/" segments (e.g. "codehistory/<slug>/history"), which
     * are honored as REAL nested directories. Returns null when the root is unavailable or
     * the resolved path would escape the root. Display/reporting only — never creates.
     */
    fun appFilesPath(context: Context, name: String, folder: String): String? {
        val root = appFilesRoot(context) ?: return null
        val f = resolveUnderRoot(
            root,
            joinRelative(sanitizeRelativeFolder(folder), sanitizeRelativeName(name))
        ) ?: return null
        return f.absolutePath
    }

    /**
     * Write bytes under appFilesRoot/<folder>/<name>. Mirror of saveToDownloads() minus
     * MediaStore: plain java.io.File, real nested directories, and the file's own absolute
     * path reported as BOTH privateFile and publicPath.
     *
     * The caller passes the folder string unchanged — it is echoed back in Result.folder
     * exactly as received, so callers comparing folder strings keep working.
     *
     * Returns null instead of throwing when the root is missing, the folder is unusable
     * (empty / "." / ".." / absolute / escaping the root), or mkdirs()/write fails.
     * The bridge maps null to fail() -> {"ok":false,...}.
     */
    fun saveToAppFiles(
        context: Context,
        bytes: ByteArray,
        name: String,
        mime: String,
        folder: String
    ): Result? {
        val root = appFilesRoot(context) ?: return null
        // A name may carry its own relative path ("history/<id>.html" — the desk history
        // contract). Sanitize it AS A PATH so those become real directories instead of
        // being flattened to "history_<id>.html". A plain basename is unaffected.
        val rel = joinRelative(sanitizeRelativeFolder(folder), sanitizeRelativeName(name))
        val target = resolveUnderRoot(root, rel) ?: return null
        val dir = target.parentFile ?: return null
        if (!dir.exists() && !dir.mkdirs()) return null
        if (!dir.isDirectory) return null
        return try {
            target.writeBytes(bytes)
            val path = target.absolutePath
            Result(target, path, folder)
        } catch (e: Exception) {
            Log.w(TAG, "saveToAppFiles failed: ${target.absolutePath}", e)
            null
        }
    }

    /**
     * Sanitize a RELATIVE folder path of one or more path segments ("a", "a/b",
     * "codehistory/<slug>/history"). Each segment goes through sanitizeSegment; "" and
     * "." / ".." segments are dropped. Unlike sanitizeFolder() this does NOT collapse to
     * Drafts, does NOT restrict to the two known parents, and does NOT cap the depth — it
     * only guarantees a safe path. Returns "" for a root-level (no-subfolder) target.
     * sanitizeSegment() already maps both "/" and "\" to "_", so no segment can smuggle
     * a separator through.
     */
    private fun sanitizeRelativeFolder(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isBlank()) return ""
        val out = ArrayList<String>()
        for (part in t.split('/')) {
            val seg = sanitizeSegment(part)
            if (seg.isNotEmpty() && seg != "." && seg != "..") out.add(seg)
        }
        return out.joinToString("/")
    }

    /**
     * Folder for the JSON APIs (find/list/read/delete). sanitizeFolder() first, so every
     * existing caller keeps the exact two-segment behaviour and the Drafts mapping; when
     * it collapses a deeper path (only "codehistory/<slug>/history" and similar reach
     * here), fall back to the app-files rule that preserves the given segments.
     */
    fun sanitizeFolderOrRelative(raw: String?): String {
        val strict = sanitizeFolder(raw)
        val t = raw?.trim().orEmpty()
        if (t.count { it == '/' } < 2) return strict
        return sanitizeAppFilesFolder(t)
    }

    /**
     * Folder for an app-files write. sanitizeFolder() only understands the two-segment
     * "<known parent>/<slug>" shapes, so a deeper request — the desk-history write passes
     * folder "codehistory/<slug>/history" — would fall through to its single-segment rule
     * and collapse to "codehistory_slug_history", losing the slug. This preserves every
     * segment given (the same rule sanitizeRelativeFolder applies to the name), and keeps
     * sanitizeFolder()'s Drafts mapping for blank/unknown input so a blank folder still
     * means Drafts rather than the root.
     *
     * Nothing is loosened: each segment still goes through sanitizeSegment().
     */
    private fun sanitizeAppFilesFolder(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isBlank()) return sanitizeFolder(raw)
        val out = ArrayList<String>()
        for (part in t.split('/')) {
            val seg = sanitizeSegment(part)
            if (seg.isNotEmpty() && seg != "." && seg != "..") out.add(seg)
        }
        if (out.isEmpty()) return sanitizeFolder(raw)
        // First segment keeps sanitizeFolder()'s normalization for the known single-segment
        // sentinels (legacy lowercase "drafts" -> "Drafts") and the reserved-name guard.
        val first = out[0]
        if (out.size == 1) return sanitizeFolder(first)
        out[0] = if (first.lowercase() in NESTED_PARENTS) first.lowercase() else first
        return out.joinToString("/")
    }

    /**
     * Sanitize a file NAME that may itself be a relative path ("history/<id>.html").
     * Splits on "/" and sanitizes each segment, so a multi-segment name builds real
     * directories. A segment that sanitizes to nothing contributes nothing (no empty
     * path component). The LAST surviving segment keeps sanitizeName()'s safety net
     * (a fully mangled name still becomes "file_<ts>" rather than an empty string).
     *
     * Why not sanitizeName() alone: that is a SINGLE-SEGMENT sanitizer and maps "/" to "_"
     * on purpose, which is exactly how "history/<id>.html" became the flat
     * "history_<id>.html". It stays untouched for the MediaStore and single-segment
     * callers; only this app-files path treats the name as a path.
     */
    private fun sanitizeRelativeName(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isBlank()) return sanitizeName(t)
        val out = ArrayList<String>()
        for (part in t.split('/')) {
            val seg = sanitizeSegment(part)
            if (seg.isNotEmpty() && seg != "." && seg != "..") out.add(seg)
        }
        if (out.isEmpty()) return sanitizeName(t)
        return out.joinToString("/")
    }

    /** Join two sanitized relative paths, skipping an empty side. */
    private fun joinRelative(a: String, b: String): String =
        if (a.isEmpty()) b else if (b.isEmpty()) a else "$a/$b"

    /**
     * Build a File under root, or null when the result would escape it. Defense in depth
     * on top of sanitizeSegment(): canonical-path prefix check (also catches symlink
     * tricks). `rel` is a single relative path whose every segment has already been
     * sanitized by sanitizeRelativeFolder()/sanitizeRelativeName().
     */
    private fun resolveUnderRoot(root: File, rel: String): File? {
        val target = if (rel.isEmpty()) root else File(root, rel)
        return try {
            val rootPath = root.canonicalPath
            val targetPath = target.canonicalPath
            if (targetPath != rootPath && !targetPath.startsWith(rootPath + File.separator)) null
            else target
        } catch (e: Exception) {
            Log.w(TAG, "resolveUnderRoot failed: $rel", e)
            null
        }
    }

    // ---------------- Chunked-write support (large RAG attachments) ----------------

    /** Private file a chunked write accumulates into — resolved the same way readChunk()
     *  reads it back, so save → append → read all agree on one path. Mirrors save()'s own
     *  branch: the app-files root on Q+, the flat legacy store below it. */
    private fun partFile(context: Context, name: String, folder: String?): File? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val root = legacyRoot(context) ?: return null
            return File(File(root, sanitizeFolder(folder)), sanitizeName(name))
        }
        val root = appFilesRoot(context) ?: return null
        val rel = joinRelative(sanitizeAppFilesFolder(folder), sanitizeRelativeName(name))
        return resolveUnderRoot(root, rel)
    }

    /**
     * Append one slice at [offset] to a file whose first slice save() already wrote.
     * Returns false — never a silent partial — when the file is missing or its current
     * length is not exactly [offset], which is what a lost, duplicated or reordered
     * slice looks like. That guard is why the JS side must send 0,1,2… in order.
     */
    fun appendChunk(context: Context, name: String, folder: String?, offset: Long, bytes: ByteArray): Boolean {
        val f = partFile(context, name, folder) ?: return false
        return try {
            if (!f.isFile) return false
            if (f.length() != offset) {
                Log.w(TAG, "appendChunk offset mismatch for $name: file=${f.length()} expected=$offset")
                return false
            }
            java.io.FileOutputStream(f, true).use { it.write(bytes); it.flush() }
            true
        } catch (e: Exception) {
            Log.w(TAG, "appendChunk failed: $name @$offset", e)
            false
        }
    }

    /**
     * Verify the accumulated length of a chunked write. The app-files store IS the file
     * the reader resolves (saveToAppFiles writes exactly this path and nothing else), so
     * the "finish" step only has to confirm the bytes landed — no second copy is made,
     * which matters because that copy would be the whole file. Returns the final size,
     * or null when no file exists (caller treats that as a failed save).
     */
    fun finishChunkedSave(context: Context, name: String, folder: String?): Long? {
        val f = partFile(context, name, folder) ?: return null
        if (!f.isFile) return null
        return f.length()
    }

    // ---------------- App-files readers (Chunk 3: read side of the app-files root) ----------------

    /**
     * List files under appFilesRoot. folder == null -> everything reachable under the root;
     * folder != null -> exactly that directory, non-recursive.
     *
     * Unlike the MediaStore fallback this walks REAL directories, so there is no
     * one-nested-level cap: a 3-level folder ("codehistory/<slug>/history") lists fine.
     * Rows carry uri == null, so readBytes() resolves them by path on any API level.
     * Returns an empty list (never throws) when the root is missing or unreadable.
     */
    private fun listFromAppFiles(context: Context, folder: String?): List<StoredFile> {
        val root = appFilesRoot(context) ?: return emptyList()
        val out = ArrayList<StoredFile>()
        try {
            if (folder != null) {
                val rel = sanitizeRelativeFolder(folder)
                val dir = if (rel.isEmpty()) root else File(root, rel)
                collectAppFilesDir(out, dir, rel)
                // A requested folder ("codehistory/<slug>") also contains a real
                // history/ subdirectory of snapshots: report those rows too, with the
                // deeper folder so a by-path read resolves them. Nested rows are appended
                // AFTER the direct ones rather than sorting them away.
                for (g in dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()) {
                    if (g.name.equals(HISTORY_FOLDER, ignoreCase = true)) {
                        collectAppFilesDir(out, g, joinRelative(rel, g.name))
                    }
                }
                return out
            }
            if (!root.exists()) return emptyList()
            collectAppFilesDir(out, root, "")
            for (d in root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()) {
                collectAppFilesDir(out, d, d.name)
                // Recurse into reserved parents so microapps/<slug> and
                // codehistory/<slug>/history are visible in a full listing.
                if (d.name.lowercase() in NESTED_PARENTS) {
                    for (g in d.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()) {
                        collectAppFilesDir(out, g, d.name + "/" + g.name)
                        // <parent>/<slug>/history/<id>.html — one real level deeper.
                        if (g.name.equals(HISTORY_FOLDER, ignoreCase = true)) {
                            collectAppFilesDir(out, g, d.name + "/" + g.name)
                            continue
                        }
                        for (h in g.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()) {
                            if (h.name.equals(HISTORY_FOLDER, ignoreCase = true)) {
                                collectAppFilesDir(out, h, d.name + "/" + g.name + "/" + h.name)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "listFromAppFiles failed", e)
        }
        return out
    }

    /**
     * Newest file matching name under appFilesRoot. folder != null -> exactly that
     * directory (works at any depth); folder == null -> search every reachable directory
     * and take the newest mtime, mirroring findFromDownloads(folder = null).
     */
    private fun findFromAppFiles(context: Context, name: String, folder: String?): StoredFile? {
        val root = appFilesRoot(context) ?: return null
        return try {
            if (folder != null) {
                val rel = sanitizeRelativeFolder(folder)
                // A multi-segment name ("history/<id>.html") maps to a real nested path;
                // a leading plain name maps to rel/<name>.
                val f = resolveUnderRoot(root, joinRelative(rel, sanitizeRelativeName(name)))
                    ?: return null
                appFileRow(f, rel)
                    ?: flatHistoryFallback(context, name, rel)?.let { appFileRow(it, rel) }
            } else {
                // folder == null: match the basename, or the FLAT pre-fix name
                // ("history_<id>.html") so old snapshots are still findable by their
                // original "history/<id>.html" lookup name.
                listFromAppFiles(context, null)
                    .filter { it.name == sanitizeName(name) || it.savedPath.endsWith(sanitizeName(name)) }
                    .maxByOrNull { it.mtime }
            }
        } catch (e: Exception) {
            Log.w(TAG, "findFromAppFiles failed", e)
            null
        }
    }

    /**
     * Read one app-files row by absolute path (rows from listFromAppFiles/findFromAppFiles).
     * Falls back to the FLAT pre-fix name ("history_<id>.html") so snapshots written before
     * the multi-segment name fix still load.
     */
    private fun readAppFile(context: Context, stored: StoredFile): ByteArray? {
        val root = appFilesRoot(context)
        val rel = sanitizeRelativeFolder(stored.folder)
        val f = if (stored.savedPath.isNotEmpty()) File(stored.savedPath)
                else resolveUnderRoot(root ?: return null, joinRelative(rel, sanitizeRelativeName(stored.name)))
        return try {
            if (f != null && f.isFile) f.readBytes()
            else {
                val flat = flatHistoryFallback(context, stored.name, rel)
                if (flat != null && flat.isFile) flat.readBytes() else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "app-files read failed: ${f?.absolutePath}", e)
            null
        }
    }

    /** Delete one app-files row. Returns false when no regular file matched.
     *  Also removes the FLAT pre-fix name ("history_<id>.html") when that is what exists. */
    private fun deleteFromAppFiles(context: Context, name: String, folder: String): Boolean {
        val root = appFilesRoot(context) ?: return false
        return try {
            val rel = sanitizeRelativeFolder(folder)
            val f = resolveUnderRoot(root, joinRelative(rel, sanitizeRelativeName(name)))
            if (f != null && f.isFile && f.delete()) return true
            val flat = flatHistoryFallback(context, name, rel)
            flat != null && flat.isFile && flat.delete()
        } catch (e: Exception) {
            Log.w(TAG, "app-files delete failed", e)
            false
        }
    }

    /**
     * Legacy flat-name fallback for a missing nested path. Before the multi-segment name
     * fix, saveFile("history/<id>.html", ..., "codehistory/<slug>") wrote the separator
     * flattened to "_" — one directory UP from the intended parent. So map
     * <folder>/history/<id>.html -> <folder>/history_<id>.html. Returns null when the name
     * has no parent segment to fold, so ordinary single-segment names are unaffected.
     * Read-only: never rewrites or moves the old file.
     */
    private fun flatHistoryFallback(context: Context, name: String, relFolder: String): File? {
        val relName = sanitizeRelativeName(name)
        val idx = relName.lastIndexOf('/')
        if (idx <= 0 || idx >= relName.length - 1) return null
        val parent = relName.substring(0, idx)
        val base = relName.substring(idx + 1)
        val flat = parent.replace('/', '_') + "_" + base
        val root = appFilesRoot(context) ?: return null
        return resolveUnderRoot(root, joinRelative(relFolder, flat))
    }

    /** One directory, non-recursive. Records each row's absolute path for a by-path read. */
    private fun collectAppFilesDir(out: MutableList<StoredFile>, dir: File, folder: String) {
        for (f in dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()) {
            appFileRow(f, folder)?.let { out.add(it) }
        }
    }

    private fun appFileRow(f: File, folder: String): StoredFile? {
        if (!f.isFile || f.name.isBlank()) return null
        return StoredFile(f.name, folder, guessMime(f.name), f.length(), f.lastModified(), null, f.absolutePath)
    }

    // ---------------- API < 29 : legacy app-private fallback ----------------

    @SuppressLint("ObsoleteSdkInt")
    private fun legacyRoot(context: Context): File? = context.getExternalFilesDir("htmlshell")

    private fun saveLegacy(
        context: Context,
        bytes: ByteArray,
        name: String,
        mime: String,
        folder: String
    ): Result {
        val root = legacyRoot(context)
        val dir = File(root, folder)
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, name)
        f.writeBytes(bytes)
        return Result(f, null, folder)
    }

    private fun listLegacy(context: Context, folder: String?): List<StoredFile> {
        val root = legacyRoot(context) ?: return emptyList()
        if (!root.exists()) return emptyList()
        val out = ArrayList<StoredFile>()
        if (folder != null) {
            collectLegacyDir(out, File(root, folder), folder)
        } else {
            collectLegacyDir(out, root, "")
            for (d in root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()) {
                collectLegacyDir(out, d, d.name)
                // One nested level, matching the API 29+ layout (microapps/<slug>, codehistory/<slug>).
                if (d.name.lowercase() in NESTED_PARENTS) {
                    for (g in d.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()) {
                        collectLegacyDir(out, g, d.name + "/" + g.name)
                    }
                }
            }
        }
        out.sortWith(compareBy<StoredFile> { it.folder }.thenByDescending { it.mtime })
        return out
    }

    private fun collectLegacyDir(out: MutableList<StoredFile>, dir: File, folder: String) {
        for (f in dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()) {
            if (f.name.isBlank()) continue
            out.add(StoredFile(f.name, folder, guessMime(f.name), f.length(), f.lastModified(), null))
        }
    }

    private fun findLegacy(context: Context, name: String, folder: String?): StoredFile? {
        val all = if (folder != null) listLegacy(context, folder) else listLegacy(context, null)
        return all.filter { it.name == name }.maxByOrNull { it.mtime }
    }

    private fun deleteLegacy(context: Context, name: String, folder: String): Boolean {
        val root = legacyRoot(context) ?: return false
        val f = File(File(root, folder), name)
        return f.isFile && f.delete()
    }

    // ---------------- names / MIME ----------------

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

    /**
     * Folder path, at most two segments and only for the known parents:
     *   "media" / "Drafts" / "<appSlug>"        -> single segment, as before
     *   "microapps/<slug>" / "codehistory/<slug>" / "chats/<file>" -> two levels
     * Each segment is sanitized on its own (no separators, no "..", no control chars,
     * 64 chars max); a "/" is never normalized into "_" for those parents, and any
     * other parent, extra slash, blank, or "." collapses back to the single-segment rules
     * (blank -> Drafts, a legacy lowercase "drafts" -> "Drafts").
     */
    fun sanitizeFolder(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isBlank()) return DRAFTS_FOLDER
        val parts = t.split('/')
        if (parts.size == 2) {
            val parent = parts[0].trim().lowercase()
            if (parent in NESTED_PARENTS) {
                val child = sanitizeSegment(parts[1])
                // "microapps/", "microapps/." and "microapps/.." have no usable slug:
                // never emit a mangled "microapps_" / "microapps/_" segment — fall back
                // to Drafts like a blank folder. A real slug keeps a letter or a digit.
                return if (child.any { it.isLetterOrDigit() }) "$parent/$child" else DRAFTS_FOLDER
            }
        }
        val one = sanitizeSegment(t)
        if (one.isBlank() || one.equals("drafts", ignoreCase = true)) return DRAFTS_FOLDER
        return one
    }

    /** Strip separators / traversal / control chars from ONE path segment. "" when
     *  nothing usable survives. Never maps to Drafts — the caller decides that. */
    private fun sanitizeSegment(raw: String): String {
        var f = raw.trim()
        f = f.replace('\\', '_').replace('/', '_')
        f = f.replace("..", "_")
        f = f.replace(Regex("[\\x00-\\x1f]"), "")
        if (f == ".") return ""
        if (f.length > MAX_FOLDER_LEN) f = f.take(MAX_FOLDER_LEN)
        return f.trim()
    }

    /**
     * App-slug folder name (app titles only): sanitizeFolder() plus the reserved-name
     * guard — an app literally named "media" or "drafts" gets "-app" appended so it can
     * never collide with the system folders. Blank input still maps to Drafts.
     */
    fun sanitizeAppSlugFolder(raw: String?): String {
        if (raw.isNullOrBlank()) return DRAFTS_FOLDER
        val f = sanitizeFolder(raw)
        return if (f.lowercase() in RESERVED_FOLDERS) f + "-app" else f
    }

    /** Display slug only — filename minus extension and a trailing _yyyyMMdd-HHmmss stamp,
     *  sanitized. NOT used as a save destination anymore; kept for display/naming purposes. */
    fun appSlug(name: String): String {
        val stem = name.substringBeforeLast('.').trim()
        val slug = stem.replace(TIMESTAMP_SUFFIX, "").trim('.').trim()
        return slug.ifBlank { "export" }
    }

    /** Best-effort MIME from the file extension. */
    fun guessMime(name: String): String {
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

    private const val TAG = "HtmlShellSaver"
    private const val MAX_FOLDER_LEN = 64
    private const val MIGRATION_PREFS = "htmlshell_migration"
    private const val MIGRATION_DONE_KEY = "downloaded_v2"
    private val RESERVED_FOLDERS = setOf(MEDIA_FOLDER, "drafts", MICROAPPS_FOLDER, CODEHISTORY_FOLDER)
    private val TIMESTAMP_SUFFIX = Regex("_\\d{8}-\\d{6}$")
}
