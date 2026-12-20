package app.gamenative.yompix

import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Ignyx Play: Valve's own Steam client can restart itself once while it starts (its updater), and the
 * restarted client no longer has the "start this game" request it was opened with, so it only shows
 * its window. While Steam runs and the game has not started, the request is sent again the way
 * Windows does it: a second `steam.exe -applaunch <id>` hands it to the running client and exits.
 * Up to [MAX_TRIES] times, three minutes apart (Steam's servers answer "too busy" to a request
 * sent while the last one is still being handled), only during this launch; stops once the game runs.
 */
object IgnyxSteamNudge {
    private const val FIRST_WAIT_MS = 110_000L
    private const val STEAM_STEADY_MS = 40_000L
    private const val GAP_MS = 20_000L
    private const val NUDGE_GAP_MS = 180_000L
    private const val LOOP_LIMIT_MS = 30 * 60_000L
    private const val MAX_TRIES = 8
    private const val UNSTABLE_AFTER_MS = 6 * 60_000L
    @Volatile private var generation = 0
    @Volatile private var activeExe = ""
    @Volatile private var activeSince = 0L
    private const val WAIT_LIMIT_MS = 35 * 60_000L

    /**
     * True while Valve's client runs for this launch and the game has not started yet (Steam can be
     * updating the game or preparing its file then): no "game closed" card should show meanwhile.
     */
    val waitingForSteam: Boolean
        get() {
            val exe = activeExe
            if (exe.isEmpty() || System.currentTimeMillis() - activeSince > WAIT_LIMIT_MS) return false
            val names = IgnyxWatch.runningNames
            return "steam.exe" in names && exe !in names
        }

    fun start(gameId: Int, gameExe: String, driveC: File, run: (String) -> Unit) {
        val gen = ++generation
        val exe = gameExe.replace('\\', '/').substringAfterLast('/').lowercase(Locale.ROOT)
        if (gameId <= 0 || exe.isEmpty()) return
        activeExe = exe
        activeSince = System.currentTimeMillis()
        // Only what Steam writes to its content log from now on counts: older lines (an earlier
        // session that already named the game) must not read as Steam working on it now.
        val contentLogAtStart = File(driveC, "Program Files (x86)/Steam/logs/content_log.txt")
        val logOffset = runCatching { if (contentLogAtStart.isFile) contentLogAtStart.length() else 0L }.getOrDefault(0L)
        thread(name = "ignyx-steam-nudge", isDaemon = true) {
            runCatching {
                Thread.sleep(FIRST_WAIT_MS)
                var tries = 0
                var steamSince = 0L
                val startedAt = System.currentTimeMillis() - FIRST_WAIT_MS
                val contentLog = File(driveC, "Program Files (x86)/Steam/logs/content_log.txt")
                var lastNudge = 0L
                var seenInLog = false
                var validated = false
                var healthNoted = false
                var steamSeen = false
                while (generation == gen && tries < MAX_TRIES && System.currentTimeMillis() - startedAt < LOOP_LIMIT_MS) {
                    val names = IgnyxWatch.runningNames
                    if (exe in names) {
                        IgnyxTimeline.mark("steam client started the game ($exe)")
                        if (!healthNoted) IgnyxSteamClient.recordLaunch(driveC, steamStayedUp = true)
                        return@runCatching
                    }
                    // Steam names every installed game in its content log when it starts, so a line
                    // there doesn't mean it took the request: it is only noted for the report. Asking
                    // again while Steam's window is up is safe (the running Steam takes it and shows
                    // its update or launch dialog), so the requests go on until the game runs.
                    if (!seenInLog && steamHasGame(contentLog, gameId, logOffset)) {
                        seenInLog = true
                        IgnyxTimeline.mark("steam client log names the game")
                    }
                    // Steam's own update stopped on missing files (its view of the install differs from
                    // the files on disk): Steam's own file check repairs that, the way a player would
                    // pick "Verify integrity of game files". Only when Steam itself reports it (an
                    // automatic check would also undo mods and translations), once per launch;
                    // requests go on after it.
                    if (!validated && steamSaysFilesMissing(contentLog, gameId, logOffset)) {
                        validated = true
                        val bat = File(driveC, "ignyx_validate.bat")
                        bat.writeText("@echo off\r\nstart \"\" \"C:\\Program Files (x86)\\Steam\\steam.exe\" -silent steam://validate/$gameId\r\n")
                        IgnyxTimeline.mark("steam reports missing game files: asking Steam to check and repair the game's files")
                        runCatching { run("wine cmd /c C:\\ignyx_validate.bat") }
                        // The next start request waits a full gap, so the file check runs undisturbed.
                        lastNudge = System.currentTimeMillis()
                    }
                    // Only once Steam itself has been running steadily for a while (after its own
                    // restart at about 70-80 s), so the running copy takes the request instead of a
                    // second Steam starting next to it. Steam's web page process keeps restarting on
                    // phone GPUs, so it is not waited for.
                    if ("steam.exe" in names) {
                        steamSeen = true
                        if (steamSince == 0L) steamSince = System.currentTimeMillis()
                    } else {
                        steamSince = 0L
                    }
                    // For the safety net of Steam's self-update: did Steam's client stay running?
                    if (!healthNoted) {
                        if (steamSince != 0L && System.currentTimeMillis() - steamSince >= STEAM_STEADY_MS) {
                            healthNoted = true
                            IgnyxSteamClient.recordLaunch(driveC, steamStayedUp = true)
                        } else if (System.currentTimeMillis() - startedAt >= UNSTABLE_AFTER_MS &&
                            // Only while this launch is still running and Steam did start (and fall):
                            // a player who left, or Wine that never came up, says nothing about Steam.
                            generation == gen && steamSeen && names.isNotEmpty()
                        ) {
                            healthNoted = true
                            IgnyxSteamClient.recordLaunch(driveC, steamStayedUp = false)
                            IgnyxTimeline.mark("steam client did not stay running for ${STEAM_STEADY_MS / 1000} s in the first ${UNSTABLE_AFTER_MS / 60_000} min")
                        }
                    }
                    if (steamSince != 0L && System.currentTimeMillis() - steamSince >= STEAM_STEADY_MS &&
                        System.currentTimeMillis() - lastNudge >= NUDGE_GAP_MS
                    ) {
                        tries++
                        lastNudge = System.currentTimeMillis()
                        val bat = File(driveC, "ignyx_applaunch.bat")
                        bat.writeText("@echo off\r\nstart \"\" \"C:\\Program Files (x86)\\Steam\\steam.exe\" -silent -applaunch $gameId\r\n")
                        IgnyxTimeline.mark("game not started yet: asking the running Steam client to start it (try $tries of $MAX_TRIES)")
                        runCatching { run("wine cmd /c C:\\ignyx_applaunch.bat") }
                    }
                    Thread.sleep(GAP_MS)
                }
                if (generation == gen && exe !in IgnyxWatch.runningNames) {
                    IgnyxTimeline.mark("steam client did not start the game after $MAX_TRIES requests")
                }
            }
        }
    }

    /** True when Steam's content log, since this launch, says this game's files are missing. */
    private fun steamSaysFilesMissing(contentLog: File, gameId: Int, fromOffset: Long): Boolean = runCatching {
        val text = newLogText(contentLog, fromOffset) ?: return false
        text.lines().any { line ->
            line.contains("AppID $gameId ") &&
                (line.contains("Missing game files", ignoreCase = true) ||
                    line.contains("Files Missing", ignoreCase = true) ||
                    // A failed update that lost its own downloaded or written files
                    // ("missing downloaded files", "corrupt update files"): Steam's own
                    // file check rebuilds what is needed.
                    (line.contains("update canceled", ignoreCase = true) &&
                        (line.contains("missing", ignoreCase = true) || line.contains("corrupt", ignoreCase = true))))
        }
    }.getOrDefault(false)

    private fun newLogText(contentLog: File, fromOffset: Long): String? {
        if (!contentLog.isFile) return null
        java.io.RandomAccessFile(contentLog, "r").use { raf ->
            val len = raf.length()
            var start = if (len < fromOffset) 0L else fromOffset
            if (len - start > 262_144L) start = len - 262_144L
            if (len <= start) return null
            raf.seek(start)
            val buf = ByteArray((len - start).toInt())
            raf.readFully(buf)
            return String(buf, Charsets.UTF_8)
        }
    }

    /** True when the part of Steam's content log written since this launch names this game. */
    private fun steamHasGame(contentLog: File, gameId: Int, fromOffset: Long): Boolean = runCatching {
        if (!contentLog.isFile) return false
        java.io.RandomAccessFile(contentLog, "r").use { raf ->
            val len = raf.length()
            // A smaller file was started anew (Steam rotates its logs): all of it is new then.
            var start = if (len < fromOffset) 0L else fromOffset
            if (len - start > 262_144L) start = len - 262_144L
            if (len <= start) return false
            raf.seek(start)
            val buf = ByteArray((len - start).toInt())
            raf.readFully(buf)
            String(buf, Charsets.UTF_8).contains("AppID $gameId ")
        }
    }.getOrDefault(false)

    fun stop() {
        generation++
        activeExe = ""
    }
}
