package app.gamenative.yompix

import java.io.File

/**
 * Ignyx Play: Valve's own Steam client (the Windows client run under Wine) is kept at the version
 * the app ships, with its self-update blocked (steam.cfg BootStrapperInhibitAll), as the app it is
 * based on does. Valve's current client (fully 64-bit since December 2025) can't open its window
 * (steamwebhelper) under the phone's Windows layer and then never signs in, so a game can't start
 * at all (seen in 0.9.24, client 1769731672).
 *
 * A client that already updated itself (it has the 64-bit `win64` folder the packaged one lacks) is
 * put back once: its own program files (top-level exe/dll, bin, win64 and the update cache package)
 * are removed, so the launcher unpacks the packaged client again. steamapps (games), config,
 * userdata (saves, settings), appcache and logs are not touched; the saved sign-in stays.
 *
 * The one exception: a game whose per-account file Steam refused to prepare on the usual layer runs
 * Steam on the x86_64 Wine ([IgnyxSteamX86]); there Valve's client may update itself to its current
 * version (that is the point of that mode), so nothing is put back and the update block is taken out.
 * When that game goes back to the usual layer, the next launch puts the packaged client back as above.
 */
object IgnyxSteamClient {
    private val UPDATE_BLOCK_KEYS = setOf("bootstrapperinhibitall", "bootstrapperforceselfupdate")
    private const val UPDATE_BLOCK = "BootStrapperInhibitAll=Enable\r\nBootStrapperForceSelfUpdate=False\r\n"

    private const val PACKAGED_HAS_WIN64 = ".ignyx_packaged_has_win64"
    private const val X86_UPDATED = ".ignyx_x86_updated"
    @Volatile private var restoredThisLaunch = false

    /**
     * Called twice per launch: before the launcher unpacks the packaged client ([afterExtract] false:
     * puts a self-updated client back) and right after ([afterExtract] true: the update block is in
     * the folder even on a first launch, and a packaged client that itself has `win64` is noted so it
     * is never cleared again).
     */
    fun prepare(context: android.content.Context, steamDir: File, afterExtract: Boolean = false, allowUpdate: Boolean = false) {
        runCatching {
            steamDir.mkdirs()
            if (allowUpdate) {
                restoredThisLaunch = false
                // Noted so that, back on the usual layer, the client this mode updated is always put back
                // (even when the packaged client itself has a win64 folder).
                File(steamDir, X86_UPDATED).writeText("1")
                // Valve's current client comes from the app's own download (IgnyxValveClient); its updater, which
                // can't reach Valve's servers from inside Wine, is then left out. Without it, Steam tries itself.
                val current = IgnyxValveClient.isInstalled(steamDir) ||
                    (afterExtract && IgnyxValveClient.install(context, steamDir) { clearProgramFiles(steamDir) })
                if (current) {
                    writeUpdateBlock(steamDir)
                    if (afterExtract) IgnyxTimeline.mark("steam client: Valve's current one, installed by the app (x86_64 Wine)")
                } else {
                    removeUpdateBlock(steamDir)
                    if (afterExtract) IgnyxTimeline.mark("steam client may update itself this launch (x86_64 Wine)")
                }
                return@runCatching
            }
            val win64 = File(steamDir, "win64")
            val win64Present = win64.isDirectory && !java.nio.file.Files.isSymbolicLink(win64.toPath())
            if (afterExtract) {
                if (restoredThisLaunch && win64Present) File(steamDir, PACKAGED_HAS_WIN64).writeText("1")
                restoredThisLaunch = false
            } else if (File(steamDir, X86_UPDATED).isFile || (win64Present && !File(steamDir, PACKAGED_HAS_WIN64).isFile)) {
                File(steamDir, X86_UPDATED).delete()
                IgnyxValveClient.forget(steamDir)
                val removed = clearProgramFiles(steamDir)
                restoredThisLaunch = true
                IgnyxTimeline.mark("steam client had updated itself to a version that can't run here: packaged client restored ($removed items cleared)")
            }
            writeUpdateBlock(steamDir)
        }.onFailure { IgnyxTimeline.mark("steam client check failed: ${it.javaClass.simpleName}") }
    }

    /** Removes the client's program files (top-level exe/dll, bin, win64, package); games, config and saves stay. */
    private fun clearProgramFiles(steamDir: File): Int {
        var removed = 0
        steamDir.listFiles()?.forEach { f ->
            val n = f.name.lowercase()
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) return@forEach
            if (f.isFile && (n.endsWith(".dll") || n.endsWith(".exe") || n.endsWith(".old") || n.endsWith(".crypt"))) {
                if (f.delete()) removed++
            } else if (f.isDirectory && (n == "bin" || n == "win64" || n == "package")) {
                if (deleteTreeNoFollow(f)) removed++
            }
        }
        return removed
    }

    /** Takes only our two update-block lines out of steam.cfg (other lines stay; an empty file is removed). */
    private fun removeUpdateBlock(steamDir: File) {
        steamDir.listFiles()?.filter { it.isFile && it.name.equals("steam.cfg", ignoreCase = true) }?.forEach { f ->
            if (f.length() > 64 * 1024) return@forEach
            val text = f.readText()
            val other = text.removePrefix("\uFEFF").split(Regex("\r?\n"))
                .filter { it.substringBefore('=').trim().lowercase() !in UPDATE_BLOCK_KEYS && it.isNotBlank() }
            if (other.isEmpty()) f.delete() else if (other.joinToString("\r\n") != text) f.writeText(other.joinToString("\r\n"))
        }
    }

    private fun writeUpdateBlock(steamDir: File) {
        val existing = steamDir.listFiles()?.filter { it.isFile && it.name.equals("steam.cfg", ignoreCase = true) }.orEmpty()
        if (existing.isEmpty()) {
            File(steamDir, "steam.cfg").writeText(UPDATE_BLOCK)
            return
        }
        existing.forEach { f ->
            if (f.length() > 64 * 1024) { f.writeText(UPDATE_BLOCK); return@forEach }
            val other = f.readText().removePrefix("\uFEFF").split(Regex("\r?\n"))
                .filter { it.substringBefore('=').trim().lowercase() !in UPDATE_BLOCK_KEYS && it.isNotBlank() }
            val text = UPDATE_BLOCK + other.joinToString("\r\n")
            if (f.readText() != text) f.writeText(text)
        }
    }

    /** Deletes a folder tree; a link inside is removed as a link, its target is never touched. */
    private fun deleteTreeNoFollow(dir: File): Boolean = runCatching {
        java.nio.file.Files.walkFileTree(dir.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                java.nio.file.Files.deleteIfExists(file); return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
                runCatching { java.nio.file.Files.deleteIfExists(file) }; return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
                java.nio.file.Files.deleteIfExists(dir); return java.nio.file.FileVisitResult.CONTINUE
            }
        })
        true
    }.getOrDefault(false)
}
