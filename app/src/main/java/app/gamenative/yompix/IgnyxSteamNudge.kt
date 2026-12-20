package app.gamenative.yompix

import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Ignyx Play: Valve's own Steam client can restart itself once while it starts (its updater), and the
 * restarted client no longer has the "start this game" request it was opened with, so it only shows
 * its window. While Steam runs and the game has not started, the request is sent again the way
 * Windows does it: a second `steam.exe -applaunch <id>` hands it to the running client and exits.
 * Up to [MAX_TRIES] times, a minute apart, only during this launch; stops once the game runs.
 */
object IgnyxSteamNudge {
    private const val FIRST_WAIT_MS = 90_000L
    private const val UI_UP_MS = 30_000L
    private const val GAP_MS = 20_000L
    private const val NUDGE_GAP_MS = 90_000L
    private const val LOOP_LIMIT_MS = 15 * 60_000L
    private const val MAX_TRIES = 6
    @Volatile private var generation = 0
    @Volatile private var activeExe = ""
    @Volatile private var activeSince = 0L
    private const val WAIT_LIMIT_MS = 20 * 60_000L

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
                var uiSince = 0L
                val startedAt = System.currentTimeMillis() - FIRST_WAIT_MS
                val contentLog = File(driveC, "Program Files (x86)/Steam/logs/content_log.txt")
                var lastNudge = 0L
                var seenInLog = false
                while (generation == gen && tries < MAX_TRIES && System.currentTimeMillis() - startedAt < LOOP_LIMIT_MS) {
                    val names = IgnyxWatch.runningNames
                    if (exe in names) {
                        IgnyxTimeline.mark("steam client started the game ($exe)")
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
                    // Only once Steam's window has been up for a while, so its own copy is ready to
                    // take the request instead of a second Steam starting next to it.
                    if ("steamwebhelper.exe" in names) {
                        if (uiSince == 0L) uiSince = System.currentTimeMillis()
                    } else {
                        uiSince = 0L
                    }
                    if ("steam.exe" in names && uiSince != 0L && System.currentTimeMillis() - uiSince >= UI_UP_MS &&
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
