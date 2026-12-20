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
 *
 * A request is only sent once Steam is signed in to the player's account (its connection log says
 * "Logged On") and has not been updating or restarting itself for a while (its bootstrap log is
 * quiet): a request sent to a client that is not signed in, or is being replaced by its update, is
 * lost or restarts the client. When Steam never starts signing in, or its server refuses the saved
 * sign-in, the player is told to sign in in Steam's own window; the app never asks for or sees a
 * password.
 */
object IgnyxSteamNudge {
    private const val FIRST_WAIT_MS = 110_000L
    private const val STEAM_STEADY_MS = 40_000L
    private const val GAP_MS = 20_000L
    private const val NUDGE_GAP_MS = 180_000L
    private const val LOOP_LIMIT_MS = 30 * 60_000L
    private const val MAX_TRIES = 8
    private const val UNKNOWN_LOGON_AFTER_MS = 6 * 60_000L
    @Volatile private var generation = 0
    @Volatile private var activeExe = ""
    @Volatile private var activeSince = 0L
    private const val WAIT_LIMIT_MS = 35 * 60_000L
    /** Steam's bootstrap log must have been quiet this long before a request (self-update, restart). */
    private const val BOOTSTRAP_QUIET_MS = 90_000L
    /** After Steam signs in, it gets this long to act on the request it was started with. */
    private const val AFTER_LOGON_MS = 60_000L
    /** Steam ran this long in this launch without ever starting to sign in: the player is told. */
    private const val NO_LOGON_NOTICE_MS = 5 * 60_000L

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
        val steamDir = File(driveC, "Program Files (x86)/Steam")
        val connOffset = IgnyxSteamSession.offsetOf(IgnyxSteamSession.connectionLog(steamDir))
        val bootOffset = IgnyxSteamSession.offsetOf(IgnyxSteamSession.bootstrapLog(steamDir))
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
                var firstSteamAt = 0L
                var loggedOnAt = 0L
                var lastLogon: IgnyxSteamSession.Logon? = null
                var signInNoticed = false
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
                    // Steam's own update stopped on missing files (its view of the install differs from
                    // the files on disk): Steam's own file check repairs that, the way a player would
                    // pick "Verify integrity of game files". Only when Steam itself reports it (an
                    // automatic check would also undo mods and translations), once per launch;
                    // requests go on after it.
                    // Like a start request, it is only handed to a signed-in Steam that is not updating itself.
                    val signInUnreadable = IgnyxSteamSession.offsetOf(IgnyxSteamSession.connectionLog(steamDir)) == connOffset ||
                        (lastLogon != IgnyxSteamSession.Logon.REFUSED && steamSince != 0L &&
                            System.currentTimeMillis() - steamSince >= UNKNOWN_LOGON_AFTER_MS)
                    if (!validated && (lastLogon == IgnyxSteamSession.Logon.LOGGED_ON || signInUnreadable) &&
                        !IgnyxSteamSession.bootstrapBusy(steamDir, bootOffset, BOOTSTRAP_QUIET_MS) &&
                        steamSaysFilesMissing(contentLog, gameId, logOffset)
                    ) {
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
                        if (firstSteamAt == 0L) firstSteamAt = System.currentTimeMillis()
                        if (steamSince == 0L) steamSince = System.currentTimeMillis()
                    } else {
                        steamSince = 0L
                    }
                    // Is Steam signed in to the player's account? Only what it wrote during this launch counts.
                    val session = IgnyxSteamSession.logonState(steamDir, connOffset)
                    if (session.logon != lastLogon) {
                        lastLogon = session.logon
                        IgnyxTimeline.mark(
                            "steam sign-in: " + session.logon.name.lowercase().replace('_', ' ') +
                                (if (session.answer.isNotEmpty()) " (steam's answer: ${session.answer})" else ""),
                        )
                    }
                    when (session.logon) {
                        IgnyxSteamSession.Logon.LOGGED_ON -> if (loggedOnAt == 0L) loggedOnAt = System.currentTimeMillis()
                        // Signed out again (Steam lost its server or restarts): wait for the next sign-in.
                        IgnyxSteamSession.Logon.LOGGED_OFF -> loggedOnAt = 0L
                        IgnyxSteamSession.Logon.REFUSED -> {
                            loggedOnAt = 0L
                            if (!signInNoticed) {
                                signInNoticed = true
                                IgnyxTimeline.mark("steam refused the saved sign-in: the player has to sign in in Steam's window")
                                IgnyxLaunchNotice.steamSignInNeeded(refused = true)
                            }
                        }
                        else -> {
                            loggedOnAt = 0L
                            if (!signInNoticed && session.logon == IgnyxSteamSession.Logon.NO_ATTEMPT &&
                                firstSteamAt != 0L && System.currentTimeMillis() - firstSteamAt >= NO_LOGON_NOTICE_MS &&
                                // Only when Steam did write its connection log (so silence there means something).
                                IgnyxSteamSession.offsetOf(IgnyxSteamSession.connectionLog(steamDir)) != connOffset &&
                                !IgnyxSteamSession.bootstrapBusy(steamDir, bootOffset, BOOTSTRAP_QUIET_MS)
                            ) {
                                signInNoticed = true
                                IgnyxTimeline.mark("steam ran ${NO_LOGON_NOTICE_MS / 60_000} min without starting to sign in: the player has to sign in in Steam's window")
                                IgnyxLaunchNotice.steamSignInNeeded(refused = false)
                            }
                        }
                    }
                    val bootstrapBusy = IgnyxSteamSession.bootstrapBusy(steamDir, bootOffset, BOOTSTRAP_QUIET_MS)
                    if (steamSince != 0L && System.currentTimeMillis() - steamSince >= STEAM_STEADY_MS &&
                        System.currentTimeMillis() - lastNudge >= NUDGE_GAP_MS &&
                        // If Steam wrote nothing to its connection log this launch (another client build,
                        // logs elsewhere), its sign-in can't be told: requests go as before then.
                        // A sign-in state that can't be read for long (Steam steady 6 min, not refused) no
                        // longer holds the requests back either.
                        (
                            (loggedOnAt != 0L && System.currentTimeMillis() - loggedOnAt >= AFTER_LOGON_MS) ||
                                IgnyxSteamSession.offsetOf(IgnyxSteamSession.connectionLog(steamDir)) == connOffset ||
                                (lastLogon != IgnyxSteamSession.Logon.REFUSED &&
                                    System.currentTimeMillis() - steamSince >= UNKNOWN_LOGON_AFTER_MS)
                            ) &&
                        !bootstrapBusy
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
                    IgnyxTimeline.mark(
                        if (tries == 0) "no start request sent: steam was never signed in and steady (last sign-in state: ${lastLogon?.name?.lowercase() ?: "none"})"
                        else "steam client did not start the game after $tries requests",
                    )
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
