package app.gamenative.yompix

import java.io.File

/**
 * Ignyx Play: Valve's own Steam client (the Windows client run under Wine) is allowed to update
 * itself from Valve's servers, like on a PC, so it gets Valve's later fixes (for example for games
 * whose per-account file Steam prepares). The packaged client came with an update block
 * (steam.cfg BootStrapperInhibitAll); that block is taken out of any steam.cfg in the client's
 * folder, whatever its spelling or line endings, and other lines in that file are kept.
 *
 * Safety net: if, after that, Steam's client can't stay running in two launches in a row (each
 * long enough to tell), the packaged client is restored (steam.exe is removed so the launcher
 * unpacks the packaged client again), the update block is put back and updates pause for 7 days.
 * Game files, saves and the Steam account are not touched.
 */
object IgnyxSteamClient {
    private val UPDATE_BLOCK_KEYS = setOf("bootstrapperinhibitall", "bootstrapperforceselfupdate")
    private const val UPDATE_BLOCK = "BootStrapperInhibitAll=Enable\r\nBootStrapperForceSelfUpdate=False\r\n"
    private const val HEALTH_FILE = "ignyx_steam_health.txt"
    private const val PAUSE_FILE = "ignyx_client_update_paused.txt"
    private const val PAUSE_MS = 7L * 24 * 60 * 60 * 1000
    private const val FAILED_LAUNCHES_FOR_ROLLBACK = 2

    /**
     * Before Valve's client starts (and before the launcher unpacks the packaged client when
     * steam.exe is missing). [steamDir] is drive_c/Program Files (x86)/Steam, [driveC] its drive_c.
     */
    fun prepare(steamDir: File, driveC: File) {
        runCatching {
            val pause = File(steamDir, PAUSE_FILE)
            val failedLaunches = readHealth(driveC)
            if (failedLaunches >= FAILED_LAUNCHES_FOR_ROLLBACK && !pause.isFile) {
                // Steam couldn't stay running after updating itself: go back to the packaged client.
                steamDir.mkdirs()
                pause.writeText(System.currentTimeMillis().toString())
                writeUpdateBlock(steamDir)
                // The client's own program files only (the same set the launcher clears before it
                // unpacks a client): top-level .exe/.dll, bin/, win64/ and Steam's update cache
                // package/. steamapps, config, userdata, appcache and logs stay.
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
                writeHealth(driveC, 0)
                IgnyxTimeline.mark(
                    "steam client could not stay running in $failedLaunches launches after updating itself: " +
                        "packaged client restored ($removed items cleared), client updates paused for 7 days",
                )
                return@runCatching
            }
            if (pause.isFile) {
                val since = pause.readText().trim().toLongOrNull() ?: 0L
                if (System.currentTimeMillis() - since < PAUSE_MS) {
                    writeUpdateBlock(steamDir)
                    IgnyxTimeline.mark("steam client updates paused after a failed update (7 days)")
                    return@runCatching
                }
                pause.delete()
                writeHealth(driveC, 0)
            }
            IgnyxTimeline.mark("steam client update: " + removeUpdateBlock(steamDir))
        }.onFailure { IgnyxTimeline.mark("steam client update check failed: ${it.javaClass.simpleName}") }
    }

    /** Called by the launch helper: Steam ran steadily (true) or never did in a long launch (false). */
    fun recordLaunch(driveC: File, steamStayedUp: Boolean) {
        runCatching {
            // While updates are paused the packaged client runs: its troubles are not the update's.
            if (!steamStayedUp && File(driveC, "Program Files (x86)/Steam/$PAUSE_FILE").isFile) return@runCatching
            writeHealth(driveC, if (steamStayedUp) 0 else readHealth(driveC) + 1)
        }
    }

    private fun cfgFiles(steamDir: File): List<File> =
        steamDir.listFiles()?.filter { it.isFile && it.name.equals("steam.cfg", ignoreCase = true) }.orEmpty()

    private fun removeUpdateBlock(steamDir: File): String {
        val files = cfgFiles(steamDir)
        if (files.isEmpty()) return "allowed (no steam.cfg)"
        val notes = files.map { f ->
            if (f.length() > 64 * 1024) return@map "${f.name} too big, left as is"
            val lines = f.readText().removePrefix("\uFEFF").split(Regex("\r?\n"))
            val kept = lines.filter { line ->
                line.substringBefore('=').trim().lowercase() !in UPDATE_BLOCK_KEYS
            }
            when {
                kept.size == lines.size -> "${f.name} has no update block"
                kept.all { it.isBlank() } -> if (f.delete()) "removed ${f.name} (it only blocked updates)" else "could not remove ${f.name}"
                else -> {
                    f.writeText(kept.joinToString("\r\n"))
                    "removed the update block from ${f.name}, other lines kept"
                }
            }
        }
        return "allowed: " + notes.joinToString("; ")
    }

    private fun writeUpdateBlock(steamDir: File) {
        val existing = cfgFiles(steamDir)
        if (existing.isEmpty()) {
            steamDir.mkdirs()
            File(steamDir, "steam.cfg").writeText(UPDATE_BLOCK)
            return
        }
        existing.forEach { f ->
            val lines = f.readText().removePrefix("\uFEFF").split(Regex("\r?\n"))
                .filter { it.substringBefore('=').trim().lowercase() !in UPDATE_BLOCK_KEYS && it.isNotBlank() }
            f.writeText(UPDATE_BLOCK + lines.joinToString("\r\n"))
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

    private fun readHealth(driveC: File): Int =
        runCatching { File(driveC, HEALTH_FILE).readText().trim().toInt() }.getOrDefault(0)

    private fun writeHealth(driveC: File, value: Int) {
        File(driveC, HEALTH_FILE).writeText(value.toString())
    }
}
