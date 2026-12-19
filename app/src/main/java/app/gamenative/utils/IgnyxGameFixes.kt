package app.gamenative.utils

import com.winlator.container.Container
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Locale
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play: known first-start fixes for games that stay on a black screen until one of their
 * own settings files is reset. They are data, matched by the game's own executable name, so they
 * work for everyone who owns the game, on any phone and any store copy.
 *
 * Only in safe launch (the player chose it from the black screen card). The original file is
 * kept beside it as `<name>.ignyx-orig` and put back when safe launch is switched off, but only
 * while the file still holds what Ignyx wrote: a setting the player or the game changed since is
 * never overwritten. Saves and executables are never touched; nothing here ever stops a launch.
 */
object IgnyxGameFixes {
    /**
     * [exeNames]: lower-case file names, any of which in the game folder (up to 2 levels deep)
     * marks the game. [userPath]: path under the Windows user profile. [content]: {w} and {h}
     * become the game screen size.
     */
    internal data class ConfigFix(val id: String, val exeNames: Set<String>, val userPath: String, val content: String)

    internal val FIXES = listOf(
        // Mafia II (classic): a black screen after the window opens is fixed by resetting
        // videoconfig.cfg to windowed defaults at the screen size (Wine users, PC fix guides).
        ConfigFix(
            id = "mafia2-videoconfig",
            exeNames = setOf("mafia2.exe"),
            userPath = "AppData/Local/2K Games/Mafia II/Saves/videoconfig.cfg",
            content = "0 0 {w} {h} 0 0 0 0\r\n",
        ),
    )

    private const val MANIFEST = ".ignyx/config-fixes.json"
    private const val BACKUP_SUFFIX = ".ignyx-orig"
    private const val MAX_FILE_BYTES = 64L * 1024
    private const val MAX_MANIFEST_BYTES = 64L * 1024

    /** What was done this launch, for the log. Empty when nothing applied. */
    @Volatile
    var lastApplied: String = ""
        private set

    fun apply(container: Container, gameDir: File?, screenSize: String, safe: Boolean) {
        lastApplied = ""
        runCatching {
            val rootDir = container.rootDir?.canonicalFile ?: return
            val user = File(rootDir, ".wine/drive_c/users/${ImageFs.USER}").canonicalFile
            if (!isInside(user, rootDir)) return
            val manifestFile = File(rootDir, MANIFEST)
            val manifest = readManifest(manifestFile)
            val notes = mutableListOf<String>()
            if (!safe) {
                if (manifest.length() > 0) restoreAll(manifest, manifestFile, user, notes)
                lastApplied = notes.joinToString("; ")
                return
            }
            val parts = screenSize.lowercase(Locale.ROOT).split("x")
            val w = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return
            val h = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return
            if (w !in 320..7680 || h !in 240..4320) return
            val game = gameDir?.takeIf { it.isDirectory } ?: return
            // Built-in fixes, then ones published in our own settings file (data only, checked there);
            // a published fix with the same id as a built-in one is ignored.
            val remote = runCatching { app.gamenative.api.IgnyxStaticBase.configFixes() }.getOrDefault(emptyList())
                .filter { r -> FIXES.none { it.id == r.id } }
                .map { ConfigFix("web-" + it.id, it.exeNames, it.userPath, it.content) }
            for (fix in FIXES + remote) {
                runCatching {
                    if (!hasExe(game, fix.exeNames)) return@runCatching
                    val file = resolve(user, fix.userPath) ?: return@runCatching
                    val wanted = fix.content.replace("{w}", w.toString()).replace("{h}", h.toString())
                    applyOne(fix, file, wanted, manifest, notes)
                }.onFailure { Timber.w(it, "Ignyx game fix %s skipped", fix.id) }
            }
            writeManifest(manifestFile, manifest)
            lastApplied = notes.joinToString("; ")
        }.onFailure { Timber.w(it, "Ignyx game fixes failed") }
    }

    private fun applyOne(fix: ConfigFix, file: File, wanted: String, manifest: JSONObject, notes: MutableList<String>) {
        if (file.exists() && (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() > MAX_FILE_BYTES)) return
        val current = if (file.isFile) file.readText(Charsets.ISO_8859_1) else null
        if (current == wanted) {
            notes += "${fix.id}: already set"
            return
        }
        val backup = File(file.parentFile, file.name + BACKUP_SUFFIX)
        val entry = manifest.optJSONObject(fix.id) ?: JSONObject()
        // Applied once per safe-launch period: once the game or the player changes the file after
        // Ignyx wrote it, their settings stay (safe launch stays on for later launches too).
        if (entry.has("set") && current != null && current != entry.optString("set", "")) {
            notes += "${fix.id}: changed since, left as is"
            return
        }
        if (current != null && !entry.optBoolean("hadOriginal", false)) {
            // The player's file as it is now is what comes back later; a leftover copy from an
            // older safe launch (restore skipped because the file changed) is stale and replaced.
            writeAtomic(backup, current.toByteArray(Charsets.ISO_8859_1))
            entry.put("hadOriginal", true)
        } else if (!entry.has("hadOriginal")) {
            entry.put("hadOriginal", false)
        }
        writeAtomic(file, wanted.toByteArray(Charsets.ISO_8859_1))
        entry.put("path", fix.userPath)
        entry.put("set", wanted)
        manifest.put(fix.id, entry)
        notes += "${fix.id}: set (${wanted.trim()})" + if (current == null) ", file was missing" else ", original kept"
        Timber.i("Ignyx game fix %s applied to %s", fix.id, file.name)
    }

    private fun restoreAll(manifest: JSONObject, manifestFile: File, user: File, notes: MutableList<String>) {
        val keep = JSONObject()
        manifest.keys().forEach { id ->
            val entry = manifest.optJSONObject(id) ?: return@forEach
            val done = runCatching {
                val file = resolve(user, entry.optString("path", ""), create = false) ?: return@runCatching true
                val set = entry.optString("set", "")
                if (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() > MAX_FILE_BYTES) return@runCatching true
                // Changed since by the player or the game: theirs now, left as it is.
                if (file.readText(Charsets.ISO_8859_1) != set) return@runCatching true
                val backup = File(file.parentFile, file.name + BACKUP_SUFFIX)
                if (entry.optBoolean("hadOriginal", false) && backup.isFile && !Files.isSymbolicLink(backup.toPath())) {
                    writeAtomic(file, backup.readBytes())
                    backup.delete()
                    notes += "$id: original put back"
                }
                // No original existed: the game made none before, so the working file stays.
                true
            }.getOrDefault(false)
            if (!done) keep.put(id, entry)
        }
        if (keep.length() == 0) manifestFile.delete() else writeManifest(manifestFile, keep)
    }

    private fun hasExe(game: File, names: Set<String>): Boolean {
        val top = game.listFiles() ?: return false
        for (f in top) {
            if (Files.isSymbolicLink(f.toPath())) continue
            if (f.isFile && f.name.lowercase(Locale.ROOT) in names) return true
            if (f.isDirectory) {
                f.listFiles()?.forEach { c ->
                    if (c.isFile && !Files.isSymbolicLink(c.toPath()) && c.name.lowercase(Locale.ROOT) in names) return true
                }
            }
        }
        return false
    }

    /** The file under the user profile, or null when the path would lead outside it. */
    private fun resolve(user: File, rel: String, create: Boolean = true): File? {
        if (rel.isBlank() || rel.startsWith("/") || rel.contains("..")) return null
        val file = File(user, rel)
        val parent = file.parentFile ?: return null
        // Check the nearest existing folder first, so a link inside the path never makes mkdirs
        // create folders outside the profile.
        var existing: File? = parent
        while (existing != null && !existing.exists()) existing = existing.parentFile
        if (existing == null || !isInside(existing.canonicalFile, user)) return null
        if (create) parent.mkdirs() else if (!parent.isDirectory) return null
        val canonParent = parent.canonicalFile
        if (!isInside(canonParent, user)) return null
        return File(canonParent, file.name)
    }

    private fun isInside(file: File, base: File): Boolean =
        file.path == base.path || file.path.startsWith(base.path + File.separator)

    private fun readManifest(file: File): JSONObject = runCatching {
        if (!file.isFile || file.length() > MAX_MANIFEST_BYTES) JSONObject() else JSONObject(file.readText())
    }.getOrDefault(JSONObject())

    private fun writeManifest(file: File, manifest: JSONObject) {
        if (manifest.length() == 0) {
            file.delete()
            return
        }
        writeAtomic(file, manifest.toString().toByteArray(Charsets.UTF_8))
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".ignyx-tmp")
        // A leftover (or a link someone placed) is removed, never written through.
        if (Files.isSymbolicLink(tmp.toPath()) || tmp.exists()) tmp.delete()
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) throw java.io.IOException("could not replace ${file.name}")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
