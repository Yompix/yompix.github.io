package app.gamenative.mods

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.gamenative.R
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play: a player's own translation or voice-over (ZIP, 7z, RAR, a folder or loose files)
 * put into the game in one step. Files are matched to the game's own files, every game file that
 * gets replaced is kept first, and the newest install can always be undone.
 *
 * Never runs or copies installers, never touches saves (they live in the Windows prefix, not in the
 * game folder), and never places Steam/DRM files, so a pack cannot change how the game is licensed.
 */
object IgnyxTranslation {
    class TranslationException(message: String, cause: Throwable? = null) : IOException(message, cause)

    data class Progress(val text: String, val fraction: Float?)

    data class Plan(
        val sourceName: String,
        val workDir: File,
        val stageDir: File,
        val gameRoot: File,
        /** Staged file -> target path relative to the game folder ('/' separators, real case). */
        val moves: List<Pair<File, String>>,
        val replaced: Int,
        val added: Int,
        val unmatched: Int,
        val skippedPrograms: Int,
        val totalBytes: Long,
        val examples: List<String>,
    )

    data class Installed(val id: String, val name: String, val createdAt: Long, val files: Int, val unfinished: Boolean)

    data class ApplyResult(val replaced: Int, val added: Int, val skipped: Int)

    data class UndoResult(val restored: Int, val removed: Int, val keptNewer: Int)

    private const val ROOT = "ignyx_translations"
    private const val WORK = "_work"
    private const val JOURNAL = "journal.txt"
    private const val META = "meta.json"
    private const val MAX_LOOSE_FILES = 2_000
    private const val MAX_TREE_ENTRIES = ModImportSafetyLimits.MAX_ENTRIES
    private const val MAX_TREE_DEPTH = 32
    private const val MAX_INSTALLS_KEPT = 20
    private const val BUFFER = 1024 * 1024

    private val programExtensions = setOf(
        "exe", "msi", "bat", "cmd", "com", "ps1", "vbs", "scr", "sh", "reg", "lnk", "asi", "jar", "apk",
    )
    private val licenseFilePrefixes = listOf(
        "steam_api", "steamclient", "steam_emu", "steam_appid", "galaxypeer", "uplay_r1", "upc_r2",
        "eossdk", "orbit_api", "cream_api", "smartsteam", "onlinefix", "steamless",
    )
    private val licenseFolders = setOf("steam_settings", "crack", "cracked", "smartsteamemu", "_commonredist")
    private val licenseFileNames = setOf(
        "galaxy.dll", "galaxy64.dll", "codex.ini", "codex.dll", "codex64.dll", "3dmgame.ini", "3dmgame.dll", "ali213.ini", "rld.ini", "rld.dll",
        "cpy.ini", "valve.ini", "hlm.ini", "skidrow.ini", "coldclientloader.ini", "steam_interfaces.txt", "local_save.txt",
    )
    // Loader DLLs that inject code into any game, and graphics/input DLLs the emulator layer provides.
    private val loaderDllNames = setOf(
        "dinput.dll", "dinput8.dll", "version.dll", "winmm.dll", "dsound.dll", "winhttp.dll",
        "xinput1_3.dll", "xinput1_4.dll", "xinput9_1_0.dll", "d3d8.dll", "d3d9.dll", "d3d10.dll", "d3d10_1.dll",
        "d3d10core.dll", "d3d11.dll", "d3d12.dll", "dxgi.dll", "ddraw.dll", "opengl32.dll", "vulkan-1.dll",
    )
    // A pack never touches the player's progress, even for games that keep saves in their own folder.
    private val saveFolders = setOf("save", "saves", "savegame", "savegames", "savedgames", "savedata", "saved", "save games")

    /** True for files that must never go into a game from a player's pack. */
    internal fun isBlocked(relativePath: String): Boolean {
        val lower = relativePath.lowercase(Locale.ROOT).replace('\\', '/')
        val name = lower.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "")
        if (ext in programExtensions || ext == "sav") return true
        if (licenseFilePrefixes.any { name.startsWith(it) }) return true
        if (name in licenseFileNames || name in loaderDllNames) return true
        val folders = lower.split('/').dropLast(1)
        if (folders.any { it in licenseFolders || it in saveFolders }) return true
        return false
    }

    /** Work folders of runs that may still be writing, with the job that writes them. */
    private val workOwners = ConcurrentHashMap<String, Job>()

    /** One install or undo at a time per game, so a rollback and an undo can never overlap. */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lockFor(appId: String): Mutex = locks.getOrPut(appId) { Mutex() }

    private fun appDir(context: Context, appId: String): File {
        val safe = appId.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80).ifBlank { "game" }
        return File(File(context.filesDir, ROOT), safe)
    }

    private fun fail(context: Context, res: Int, vararg args: Any): Nothing =
        throw TranslationException(context.getString(res, *args))

    private fun freeBytes(dir: File): Long {
        var d: File? = dir
        while (d != null && !d.exists()) d = d.parentFile
        return runCatching { StatFs((d ?: dir).path).availableBytes }.getOrDefault(Long.MAX_VALUE)
    }

    private fun friendly(context: Context, e: Throwable): TranslationException {
        if (e is TranslationException) return e
        val text = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase(Locale.ROOT)
        val res = when {
            "no space" in text || "enospc" in text -> R.string.ignyx_tr_err_space
            "encrypted" in text || "password" in text -> R.string.ignyx_tr_err_password
            "unsupported archive" in text || "unrecognized archive" in text -> R.string.ignyx_tr_err_format
            "safety limit" in text || "too many entries" in text -> R.string.ignyx_tr_err_too_big
            "permission" in text || "securityexception" in text || e is SecurityException -> R.string.ignyx_tr_err_access
            else -> R.string.ignyx_tr_err_read
        }
        return TranslationException(context.getString(res), e)
    }

    /**
     * A fresh work folder for this run only. Leftovers from runs that ended (or from before the
     * app was closed) are removed; a cancelled run that is still finishing keeps its own folder
     * and removes it itself, so two runs never share or delete each other's files.
     */
    private suspend fun newWorkDir(context: Context, appId: String): File {
        val base = File(appDir(context, appId), WORK)
        base.listFiles()?.forEach { old ->
            val owner = workOwners[old.path]
            if (owner == null || owner.isCompleted) {
                workOwners.remove(old.path)
                old.deleteRecursively()
            }
        }
        val work = File(base, "${System.currentTimeMillis()}-${System.nanoTime()}")
        if (!work.mkdirs() && !work.isDirectory) throw IOException("Could not create work folder")
        currentCoroutineContext()[Job]?.let { workOwners[work.path] = it }
        return work
    }

    private fun dropWork(work: File) {
        work.deleteRecursively()
        workOwners.remove(work.path)
    }

    /** Drops anything left from an earlier, unfinished preparation. */
    fun discard(plan: Plan?) {
        plan?.workDir?.let { dropWork(it) }
    }

    // ---------------------------------------------------------------- preparing

    suspend fun prepareArchive(
        context: Context,
        appId: String,
        gameRoot: File,
        uri: Uri,
        onProgress: (Progress) -> Unit,
    ): Plan = withContext(Dispatchers.IO) {
        val work = newWorkDir(context, appId)
        try {
            val (name, size) = queryNameAndSize(context, uri)
            val download = File(work, "source.bin")
            if (size != null && size > 0 && freeBytes(work) < size * 3) {
                fail(context, R.string.ignyx_tr_err_space)
            }
            onProgress(Progress(context.getString(R.string.ignyx_tr_reading, name), 0f))
            copyUriToFile(context, uri, download, size) { done ->
                onProgress(Progress(context.getString(R.string.ignyx_tr_reading, name), size?.takeIf { it > 0 }?.let { (done.toFloat() / it).coerceIn(0f, 1f) }))
            }
            if (download.length() == 0L) fail(context, R.string.ignyx_tr_err_empty)
            val head = ByteArray(8)
            val read = download.inputStream().use { it.read(head) }
            val kind = when {
                read >= 2 && head[0] == 'M'.code.toByte() && head[1] == 'Z'.code.toByte() -> fail(context, R.string.ignyx_tr_err_installer)
                read >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() -> "zip"
                read >= 4 && head[0] == 0x37.toByte() && head[1] == 0x7A.toByte() -> "7z"
                read >= 4 && head[0] == 0x52.toByte() && head[1] == 0x61.toByte() && head[2] == 0x72.toByte() -> "rar"
                else -> fail(context, R.string.ignyx_tr_err_format)
            }
            // Named by what the file really is, so a renamed archive is still read the right way.
            val archive = File(work, "source.$kind")
            if (!download.renameTo(archive)) fail(context, R.string.ignyx_tr_err_read)
            val stage = File(work, "files")
            onProgress(Progress(context.getString(R.string.ignyx_tr_unpacking), null))
            // Unpacking is blocking work: stop it at the next block once the run is cancelled.
            val runJob = currentCoroutineContext()[Job]
            ModArchiveExtractor.extract(archive, stage) { p ->
                runJob?.ensureActive()
                val fraction = when {
                    p.totalBytes > 0 -> (p.extractedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f)
                    p.totalEntries > 0 -> (p.entriesProcessed.toFloat() / p.totalEntries).coerceIn(0f, 1f)
                    else -> null
                }
                onProgress(Progress(context.getString(R.string.ignyx_tr_unpacking), fraction))
            }
            archive.delete()
            plan(context, name.substringBeforeLast('.').ifBlank { name }, work, stage, gameRoot, onProgress)
        } catch (e: CancellationException) {
            dropWork(work)
            throw e
        } catch (e: Throwable) {
            dropWork(work)
            Timber.w(e, "Translation archive could not be prepared")
            throw friendly(context, e)
        }
    }

    suspend fun prepareFiles(
        context: Context,
        appId: String,
        gameRoot: File,
        uris: List<Uri>,
        onProgress: (Progress) -> Unit,
    ): Plan = withContext(Dispatchers.IO) {
        val work = newWorkDir(context, appId)
        try {
            val unique = uris.distinct()
            if (unique.isEmpty()) fail(context, R.string.ignyx_tr_err_empty)
            if (unique.size > MAX_LOOSE_FILES) fail(context, R.string.ignyx_tr_err_too_big)
            val stage = File(work, "files").apply { mkdirs() }
            val used = HashSet<String>()
            unique.forEachIndexed { index, uri ->
                currentCoroutineContext().ensureActive()
                val (rawName, size) = queryNameAndSize(context, uri)
                val name = safeName(rawName) ?: return@forEachIndexed
                if (!used.add(name.lowercase(Locale.ROOT))) return@forEachIndexed
                onProgress(Progress(context.getString(R.string.ignyx_tr_copying, index + 1, unique.size), index.toFloat() / unique.size))
                copyUriToFile(context, uri, File(stage, name), size) {}
            }
            plan(context, if (unique.size == 1) queryNameAndSize(context, unique[0]).first else context.getString(R.string.ignyx_tr_files_name, unique.size), work, stage, gameRoot, onProgress)
        } catch (e: CancellationException) {
            dropWork(work)
            throw e
        } catch (e: Throwable) {
            dropWork(work)
            Timber.w(e, "Translation files could not be prepared")
            throw friendly(context, e)
        }
    }

    suspend fun prepareFolder(
        context: Context,
        appId: String,
        gameRoot: File,
        treeUri: Uri,
        onProgress: (Progress) -> Unit,
    ): Plan = withContext(Dispatchers.IO) {
        val work = newWorkDir(context, appId)
        try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootName = queryNameAndSize(context, DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)).first
            val stage = File(work, "files").apply { mkdirs() }
            val files = ArrayList<Pair<Uri, String>>()
            var count = 0
            val seenDirs = HashSet<String>()
            fun visit(parentId: String, prefix: String, depth: Int) {
                if (depth > MAX_TREE_DEPTH || !seenDirs.add(parentId)) return
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                context.contentResolver.query(
                    children,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null, null, null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        if (++count > MAX_TREE_ENTRIES) fail(context, R.string.ignyx_tr_err_too_big)
                        val id = c.getString(0) ?: continue
                        val name = safeName(c.getString(1).orEmpty()) ?: continue
                        val path = if (prefix.isEmpty()) name else "$prefix/$name"
                        if (path.length > ModImportSafetyLimits.MAX_RELATIVE_PATH_LENGTH) continue
                        if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                            visit(id, path, depth + 1)
                        } else {
                            files += DocumentsContract.buildDocumentUriUsingTree(treeUri, id) to path
                        }
                    }
                } ?: fail(context, R.string.ignyx_tr_err_access)
            }
            onProgress(Progress(context.getString(R.string.ignyx_tr_reading, rootName), null))
            visit(rootId, "", 0)
            if (files.isEmpty()) fail(context, R.string.ignyx_tr_err_empty)
            files.forEachIndexed { index, (uri, path) ->
                currentCoroutineContext().ensureActive()
                if (index % 10 == 0) {
                    onProgress(Progress(context.getString(R.string.ignyx_tr_copying, index + 1, files.size), index.toFloat() / files.size))
                }
                val out = File(stage, path)
                if (!out.canonicalPath.startsWith(stage.canonicalPath + File.separator)) return@forEachIndexed
                out.parentFile?.mkdirs()
                copyUriToFile(context, uri, out, null) {}
            }
            plan(context, rootName, work, stage, gameRoot, onProgress)
        } catch (e: CancellationException) {
            dropWork(work)
            throw e
        } catch (e: Throwable) {
            dropWork(work)
            Timber.w(e, "Translation folder could not be prepared")
            throw friendly(context, e)
        }
    }

    private suspend fun plan(
        context: Context,
        sourceName: String,
        work: File,
        stage: File,
        gameRoot: File,
        onProgress: (Progress) -> Unit,
    ): Plan {
        onProgress(Progress(context.getString(R.string.ignyx_tr_matching), null))
        currentCoroutineContext().ensureActive()
        val entries = ModArchiveExtractor.listExtractedEntries(stage)
        val allFiles = entries.filterNot { it.directory }
        if (allFiles.isEmpty()) fail(context, R.string.ignyx_tr_err_empty)
        val blocked = allFiles.filter { isBlocked(it.path) }
        val usable = entries.filterNot { !it.directory && isBlocked(it.path) }
        if (usable.none { !it.directory }) {
            fail(context, if (blocked.any { it.path.lowercase(Locale.ROOT).endsWith(".exe") }) R.string.ignyx_tr_err_installer else R.string.ignyx_tr_err_nomatch)
        }
        val snapshot = GameFileSnapshot.scan(gameRoot)
        if (snapshot.isEmpty) fail(context, R.string.ignyx_tr_err_no_game)
        val index = ModArchiveIndex.build(usable)
        val result = GameFileMatchPlanner.plan(index, snapshot)
        val targets = result?.targets.orEmpty()
        if (targets.isEmpty()) {
            fail(context, if (blocked.any { it.path.lowercase(Locale.ROOT).endsWith(".exe") }) R.string.ignyx_tr_err_installer else R.string.ignyx_tr_err_nomatch)
        }
        val rootCanonical = gameRoot.canonicalFile
        val moves = ArrayList<Pair<File, String>>()
        val usedTargets = HashSet<String>()
        var bytes = 0L
        targets.forEach { (display, target) ->
            // Control characters would break the journal lines that undo reads back.
            if (target.any { it.code < 32 } || isBlocked(target)) return@forEach
            val src = File(stage, display)
            if (!src.isFile || runCatching { Files.isSymbolicLink(src.toPath()) }.getOrDefault(true)) return@forEach
            val dest = File(rootCanonical, target).canonicalFile
            if (!dest.path.startsWith(rootCanonical.path + File.separator)) return@forEach
            if (!usedTargets.add(target.lowercase(Locale.ROOT))) return@forEach
            moves += src to target
            bytes += src.length()
        }
        if (moves.isEmpty()) fail(context, R.string.ignyx_tr_err_nomatch)
        val replaced = moves.count { snapshot.files.containsKey(it.second.lowercase(Locale.ROOT)) }
        val docs = index.files.count { it.role == ArchiveContentRole.DOCUMENTATION }
        return Plan(
            sourceName = sourceName.take(120),
            workDir = work,
            stageDir = stage,
            gameRoot = rootCanonical,
            moves = moves.sortedBy { it.second.lowercase(Locale.ROOT) },
            replaced = replaced,
            added = moves.size - replaced,
            unmatched = (allFiles.size - blocked.size - moves.size - docs).coerceAtLeast(0),
            skippedPrograms = blocked.size,
            totalBytes = bytes,
            examples = moves.map { it.second }.take(8),
        )
    }

    // ---------------------------------------------------------------- applying

    suspend fun install(
        context: Context,
        appId: String,
        plan: Plan,
        onProgress: (Progress) -> Unit,
    ): ApplyResult = withContext(Dispatchers.IO) {
        // The staged files now belong to this run, so a new preparation cannot clear them meanwhile.
        currentCoroutineContext()[Job]?.let { workOwners[plan.workDir.path] = it }
        try {
            lockFor(appId).withLock { installLocked(context, appId, plan, onProgress) }
        } finally {
            discard(plan)
        }
    }

    private suspend fun installLocked(
        context: Context,
        appId: String,
        plan: Plan,
        onProgress: (Progress) -> Unit,
    ): ApplyResult {
        val root = plan.gameRoot
        if (!root.isDirectory) fail(context, R.string.ignyx_tr_err_no_game)
        val replacedBytes = plan.moves.sumOf { (_, t) -> File(root, t).takeIf { it.isFile }?.length() ?: 0L }
        if (freeBytes(context.filesDir) < replacedBytes + 64L * 1024 * 1024 || freeBytes(root) < plan.totalBytes + 64L * 1024 * 1024) {
            fail(context, R.string.ignyx_tr_err_space)
        }
        // Folder names are the install time and must keep growing, so the newest is always undone first.
        var stamp = maxOf(System.currentTimeMillis(), (installed(context, appId).firstOrNull()?.createdAt ?: 0L) + 1)
        while (File(appDir(context, appId), stamp.toString()).exists()) stamp++
        val dir = File(appDir(context, appId), stamp.toString())
        val backup = File(dir, "files")
        val journal = File(dir, JOURNAL)
        var replaced = 0
        var added = 0
        var skipped = 0
        try {
            if (!backup.mkdirs() && !backup.isDirectory) throw IOException("Could not create backup folder")
            writeMeta(dir, plan.sourceName, plan.moves.size, finished = false)
            FileOutputStream(journal, true).bufferedWriter().use { log ->
                plan.moves.forEachIndexed { index, (src, target) ->
                    currentCoroutineContext().ensureActive()
                    if (index % 5 == 0) {
                        onProgress(Progress(context.getString(R.string.ignyx_tr_installing, index + 1, plan.moves.size), index.toFloat() / plan.moves.size))
                    }
                    val dest = File(root, target).canonicalFile
                    if (!dest.path.startsWith(root.path + File.separator) || dest.isDirectory) {
                        skipped++
                        return@forEachIndexed
                    }
                    if (dest.exists()) {
                        log.write("R\t$target\n")
                        log.flush()
                        val kept = File(backup, target)
                        kept.parentFile?.mkdirs()
                        moveFile(dest, kept)
                        replaced++
                    } else {
                        log.write("A\t$target\n")
                        log.flush()
                        added++
                    }
                    dest.parentFile?.mkdirs()
                    moveFile(src, dest)
                    log.write("D\t$target\t${dest.length()}\t${dest.lastModified()}\n")
                    log.flush()
                }
            }
            writeMeta(dir, plan.sourceName, replaced + added, finished = true)
        } catch (e: Throwable) {
            Timber.w(e, "Translation install failed, putting the game back")
            val putBack = runCatching { undoDir(dir, root) }
                .onFailure { Timber.e(it, "Rollback did not finish, kept copies stay for undo") }
                .isSuccess
            // The kept copies are deleted only once every game file is back; otherwise they stay
            // (shown as an unfinished install) so the player can still undo later.
            if (putBack) dir.deleteRecursively()
            if (e is CancellationException) throw e
            throw friendly(context, e)
        }
        trimOld(context, appId)
        return ApplyResult(replaced, added, skipped)
    }

    fun installed(context: Context, appId: String): List<Installed> {
        val dirs = appDir(context, appId).listFiles { f -> f.isDirectory && f.name != WORK && f.name.all(Char::isDigit) }
            ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val meta = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull()
            if (meta == null && !File(dir, JOURNAL).isFile) return@mapNotNull null
            Installed(
                id = dir.name,
                name = meta?.optString("name").orEmpty().ifBlank { "?" },
                createdAt = dir.name.toLongOrNull() ?: 0L,
                files = meta?.optInt("files") ?: 0,
                unfinished = meta?.optBoolean("finished") != true,
            )
        }.sortedByDescending { it.createdAt }
    }

    /**
     * Undoes the newest install. [expectedId] is the install the player saw; if another one became
     * the newest meanwhile (for example a rollback finished first), nothing is changed.
     */
    suspend fun undoLatest(
        context: Context,
        appId: String,
        gameRoot: File,
        expectedId: String?,
        onProgress: (Progress) -> Unit,
    ): UndoResult = withContext(Dispatchers.IO) {
        lockFor(appId).withLock {
            val latest = installed(context, appId).firstOrNull() ?: fail(context, R.string.ignyx_tr_err_nothing)
            if (expectedId != null && latest.id != expectedId) fail(context, R.string.ignyx_tr_err_nothing)
            if (!gameRoot.isDirectory) fail(context, R.string.ignyx_tr_err_no_game)
            onProgress(Progress(context.getString(R.string.ignyx_tr_undoing), null))
            val dir = File(appDir(context, appId), latest.id)
            try {
                val result = undoDir(dir, gameRoot.canonicalFile)
                dir.deleteRecursively()
                result
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                throw friendly(context, e)
            }
        }
    }

    /** Removes kept copies for a game that was uninstalled. */
    fun forget(context: Context, appId: String) {
        runCatching { appDir(context, appId).deleteRecursively() }
    }

    private fun undoDir(dir: File, root: File): UndoResult {
        val journal = File(dir, JOURNAL)
        val backup = File(dir, "files")
        val lines = if (journal.isFile) journal.readLines() else emptyList()
        val placed = HashMap<String, Pair<Long, Long>>()
        val actions = ArrayList<Pair<Char, String>>()
        lines.forEach { line ->
            val parts = line.split('\t')
            when {
                parts.size >= 4 && parts[0] == "D" -> placed[parts[1]] = (parts[2].toLongOrNull() ?: -1L) to (parts[3].toLongOrNull() ?: -1L)
                parts.size == 2 && (parts[0] == "R" || parts[0] == "A") -> actions += parts[0][0] to parts[1]
            }
        }
        var restored = 0
        var removed = 0
        var keptNewer = 0
        actions.asReversed().forEach { (kind, target) ->
            val dest = File(root, target).canonicalFile
            if (!dest.path.startsWith(root.path + File.separator)) return@forEach
            val stamp = placed[target]
            // A file the game itself changed since (an update or file check) is left as it is.
            val changed = stamp != null && dest.isFile && (dest.length() != stamp.first || dest.lastModified() != stamp.second)
            when (kind) {
                'R' -> {
                    val kept = File(backup, target)
                    if (!kept.isFile) return@forEach
                    if (changed) {
                        keptNewer++
                        return@forEach
                    }
                    if (dest.isDirectory) return@forEach
                    // moveFile replaces the pack's file in one step, so the game is never left
                    // without this file if copying fails halfway.
                    dest.parentFile?.mkdirs()
                    moveFile(kept, dest)
                    restored++
                }
                'A' -> {
                    if (changed) {
                        keptNewer++
                        return@forEach
                    }
                    if (dest.isFile && dest.delete()) {
                        removed++
                        // Tidy folders the pack created, only while they are empty.
                        var parent = dest.parentFile
                        while (parent != null && parent.path.startsWith(root.path + File.separator) && parent.list()?.isEmpty() == true) {
                            parent.delete()
                            parent = parent.parentFile
                        }
                    }
                }
            }
        }
        return UndoResult(restored, removed, keptNewer)
    }

    private fun trimOld(context: Context, appId: String) {
        val list = installed(context, appId)
        if (list.size <= MAX_INSTALLS_KEPT) return
        // Only the oldest copies beyond the limit go; the newest installs stay undoable.
        list.drop(MAX_INSTALLS_KEPT).forEach { File(appDir(context, appId), it.id).deleteRecursively() }
    }

    private fun writeMeta(dir: File, name: String, files: Int, finished: Boolean) {
        val tmp = File(dir, "$META.tmp")
        tmp.writeText(JSONObject().put("name", name).put("files", files).put("finished", finished).toString())
        if (!tmp.renameTo(File(dir, META))) {
            File(dir, META).writeText(tmp.readText())
            tmp.delete()
        }
    }

    // ---------------------------------------------------------------- files

    /** Moves a file; across storages it copies, syncs and only then removes the source. */
    private fun moveFile(from: File, to: File) {
        if (from.renameTo(to)) return
        val tmp = File(to.parentFile, ".${to.name}.ignyx-tmp")
        try {
            from.inputStream().use { input ->
                FileOutputStream(tmp).use { out ->
                    input.copyTo(out, BUFFER)
                    out.fd.sync()
                }
            }
            if (tmp.length() != from.length()) throw IOException("Copy of ${to.name} is incomplete")
            // Keep the time stamp, so a later undo can still tell this file from one the game updated.
            tmp.setLastModified(from.lastModified())
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        // A rename replaces an existing file in one step; deleting first is only a fallback. The
        // source is removed last, so a failure here never loses the only copy.
        if (!tmp.renameTo(to) && !(to.isFile && to.delete() && tmp.renameTo(to))) {
            tmp.delete()
            throw IOException("Could not place ${to.name}")
        }
        from.delete()
    }

    private fun safeName(raw: String): String? {
        val name = raw.replace('\\', '/').substringAfterLast('/').trim()
        if (name.isEmpty() || name == "." || name == ".." || name.length > 255) return null
        if (name.any { it.code < 32 }) return null
        return name
    }

    private fun queryNameAndSize(context: Context, uri: Uri): Pair<String, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s).coerceAtLeast(0L)
                }
            }
        }
        val fallback = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.takeIf { it.isNotBlank() } ?: "translation"
        return (name?.takeIf { it.isNotBlank() } ?: fallback) to size
    }

    private suspend fun copyUriToFile(context: Context, uri: Uri, out: File, expected: Long?, onBytes: (Long) -> Unit) {
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            throw TranslationException(context.getString(R.string.ignyx_tr_err_access), e)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            throw TranslationException(context.getString(R.string.ignyx_tr_err_read), e)
        } ?: throw TranslationException(context.getString(R.string.ignyx_tr_err_read))
        var total = 0L
        var lastReport = 0L
        input.use { src ->
            FileOutputStream(out).use { dst ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = src.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    dst.write(buffer, 0, n)
                    total += n
                    if (total > ModImportSafetyLimits.MAX_CONTENT_BYTES) fail(context, R.string.ignyx_tr_err_too_big)
                    if (total - lastReport > 4L * 1024 * 1024) {
                        lastReport = total
                        onBytes(total)
                    }
                }
            }
        }
        if (expected != null && expected > 0 && total < expected) {
            throw TranslationException(context.getString(R.string.ignyx_tr_err_read))
        }
        onBytes(total)
    }
}
