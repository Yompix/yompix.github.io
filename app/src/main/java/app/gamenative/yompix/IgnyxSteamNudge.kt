package app.gamenative.yompix

import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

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
 *
 * What came of the start is written to the game's outcome file ([IgnyxSteamX86]): "started" when the
 * game runs, "refused" when Steam's console log says it could not start the game (Steam's own
 * "LaunchApp failed" line for this game, while signed in), or when Steam never started it after
 * several requests while signed in. After two such refusals in one launch no more requests are sent
 * (each one only asks Steam's server again for the same answer).
 *
 * Valve's current client asks the server to prepare the game's per-account file, is told "pending" and
 * waits three minutes for the file; code 16 (timeout) means that second answer never came. Seen on the
 * phone: the connection drops during that wait and Steam doesn't sign in again by itself. So a Steam that
 * stays signed out is closed the way `steam.exe -shutdown` does it and opened again with the same request.
 * The reason seen for that drop is Steam's helper service hanging in Box64 (see [IgnyxServiceMode]): then
 * the service is ended too and started again with the next Box64 mode.
 */
object IgnyxSteamNudge {
    private const val FIRST_WAIT_MS = 110_000L
    private const val STEAM_STEADY_MS = 40_000L
    private const val GAP_MS = 20_000L
    private const val NUDGE_GAP_MS = 180_000L
    private const val LOOP_LIMIT_MS = 30 * 60_000L
    private const val MAX_TRIES = 8
    private const val UNKNOWN_LOGON_AFTER_MS = 6 * 60_000L
    /** Signed out this long without the game running: Steam (its own retry starts after about 15 s) is opened again. */
    private const val LOGGED_OFF_RESTART_MS = 40_000L
    private const val MAX_RESTARTS = 3
    /** The same when Steam's service hangs: waiting longer changes nothing. */
    private const val HUNG_RESTART_MS = 10_000L
    /** The slow, exact Box64 mode gets this long to finish, also when the connection is gone meanwhile. */
    private const val SLOW_MODE_MS = 240_000L
    /** Steam's service busier than this (percent of a core) after the connection was lost: it hangs. */
    private const val HUNG_CPU = 50
    /** How long after Steam starts preparing the file its service is looked at. */
    private const val PREPARING_LOOK_MS = 25_000L
    /** How often Steam's window is looked at, how busy each of its processes is when it hangs, and how often it is ended. */
    private const val WINDOW_LOOK_MS = 30_000L
    private const val WINDOW_HUNG_CPU = 70
    private const val MAX_WINDOW_ENDS = 4
    private const val WINDOW_OPEN_MS = 60_000L
    private const val TRAFFIC_STEP_MS = 10_000L
    private const val TRAFFIC_SAMPLES = 72
    /** A Steam that was just opened again needs this long to start and sign in; its older "Logged Off" lines don't count until then. */
    private const val REOPEN_GRACE_MS = 180_000L
    /** How long Steam may take to close by itself before its processes are ended. */
    private const val SHUTDOWN_WAIT_MS = 30_000L
    /** "Still preparing" answers (code 16) that are asked again before one counts as a refusal. */
    private const val MAX_PENDING = 4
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
    /** Steam's own "could not start the game" answers in one launch before the requests stop. */
    private const val MAX_REFUSALS = 2
    /** Requests sent while Steam was signed in, without the game starting, that count as a refusal at the end. */
    private const val SIGNED_IN_TRIES_AS_REFUSAL = 3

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

    /**
     * True from the start of a launch through Valve's client until the game itself runs (at most
     * [WAIT_LIMIT_MS]): Steam must not be frozen then, also not while it restarts itself, or Valve's
     * server closes its connection in the middle of preparing the game.
     */
    val keepSteamRunning: Boolean
        get() {
            val exe = activeExe
            return exe.isNotEmpty() && System.currentTimeMillis() - activeSince <= WAIT_LIMIT_MS &&
                exe !in IgnyxWatch.runningNames
        }

    /**
     * @param x86 Steam and the game run on the x86_64 Wine this launch (written into the outcome)
     * @param outcomeFile where what came of this start is written for the next start, or null
     * @param steamArgs what Steam was started with, to open it again the same way; null: it is never restarted
     * @param home the container's home folder, where Box64 reads the settings for Steam's service
     */
    fun start(
        gameId: Int, gameExe: String, driveC: File, x86: Boolean = false, outcomeFile: File? = null,
        steamArgs: String? = null, home: File? = null, run: (String) -> Unit,
    ) {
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
        val consoleLog = File(steamDir, "logs/console_log.txt")
        val consoleOffset = IgnyxSteamSession.offsetOf(consoleLog)
        if (x86) watchTraffic(gen, exe)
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
                var refusals = 0
                var answersSeen = 0
                var connectionLosses = 0
                var signedInTries = 0
                var loggedOffAt = 0L
                var restarts = 0
                var reopenedAt = 0L
                var pendingAnswers = 0
                var snapshots = 0
                val ignyxDir = outcomeFile?.parentFile
                var windowLookedAt = 0L
                var windowHungSeen = 0
                var windowEnds = 0
                var serviceHung = false
                var preparingSeen = 0
                var preparingSince = 0L
                while (generation == gen && tries < MAX_TRIES && System.currentTimeMillis() - startedAt < LOOP_LIMIT_MS) {
                    val names = IgnyxWatch.runningNames
                    if (exe in names) {
                        IgnyxTimeline.mark("steam client started the game ($exe)" + (if (x86) " on the x86_64 Wine" else ""))
                        IgnyxSteamX86.writeOutcome(outcomeFile, IgnyxSteamX86.R_STARTED, x86, "")
                        IgnyxSteamX86.markStarted(outcomeFile)
                        return@runCatching
                    }
                    // Steam's own answer to a start request: "LaunchApp failed" for this game in its
                    // console log (this launch only). Counted only while it is signed in (a client that
                    // isn't signed in can't prepare anything, which is another problem with its own notice),
                    // or when its sign-in can't be read at all (it wrote no connection log this launch).
                    if (lastLogon == IgnyxSteamSession.Logon.LOGGED_ON ||
                        IgnyxSteamSession.offsetOf(IgnyxSteamSession.connectionLog(steamDir)) == connOffset
                    ) {
                        val answers = newLogText(consoleLog, consoleOffset)?.let { IgnyxSteamX86.launchRefusals(it, gameId) }.orEmpty()
                        val losses = if (answers.size > answersSeen) IgnyxSteamSession.connectionLosses(steamDir, connOffset) else connectionLosses
                        if (answers.size > answersSeen && losses > connectionLosses) {
                            // Steam lost its server since the last answer: that says nothing about whether
                            // the game can be prepared here, so it is asked again (still at most MAX_TRIES).
                            answersSeen = answers.size
                            connectionLosses = losses
                            IgnyxTimeline.mark(
                                "steam could not start the game (its answer: ${answers.last().ifEmpty { "no reason given" }}), but it had lost its connection: not counted",
                            )
                        } else if (answers.size > answersSeen && pendingAnswers < MAX_PENDING && IgnyxSteamX86.isStillPreparing(answers.last())) {
                            pendingAnswers++
                            answersSeen = answers.size
                            IgnyxTimeline.mark("steam's server is still preparing the game's file (its answer: ${answers.last()}): asking again")
                        } else if (answers.size > answersSeen) {
                            refusals += answers.size - answersSeen
                            answersSeen = answers.size
                            val reason = answers.last().ifEmpty { "no reason given" }
                            IgnyxTimeline.mark("steam could not start the game (its answer: $reason), $refusals of $MAX_REFUSALS")
                            IgnyxSteamX86.writeOutcome(outcomeFile, IgnyxSteamX86.R_REFUSED, x86, reason)
                            if (refusals >= MAX_REFUSALS) {
                                IgnyxTimeline.mark("no more start requests this launch: steam gave the same answer again")
                                IgnyxLaunchNotice.steamRefused(x86)
                                return@runCatching
                            }
                        }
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
                        IgnyxSteamSession.Logon.LOGGED_OFF -> {
                            loggedOnAt = 0L
                            if (loggedOffAt == 0L && System.currentTimeMillis() - reopenedAt >= REOPEN_GRACE_MS) {
                                loggedOffAt = System.currentTimeMillis()
                                val busy = serviceCpu(snapshot("steam lost its connection"))
                                serviceHung = x86 && busy >= HUNG_CPU
                                if (serviceHung) IgnyxTimeline.mark("steam's service hangs ($busy% of a core)")
                            }
                        }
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
                    if (session.logon != IgnyxSteamSession.Logon.LOGGED_OFF) loggedOffAt = 0L
                    if (session.logon == IgnyxSteamSession.Logon.LOGGED_ON) reopenedAt = 0L
                    // What a healthy, signed-in Steam looks like, to compare with one that lost its connection.
                    if (x86 && snapshots == 0 && session.logon == IgnyxSteamSession.Logon.LOGGED_ON) {
                        snapshots++
                        snapshot("steam is signed in")
                    }
                    // Steam's window hangs (two of its processes busy all the time, twice in a row): it handles no
                    // start request then. Its processes are ended, and Steam opens a new window by itself.
                    if (x86 && "steam.exe" in names && windowEnds < MAX_WINDOW_ENDS &&
                        System.currentTimeMillis() - windowLookedAt >= WINDOW_LOOK_MS
                    ) {
                        windowLookedAt = System.currentTimeMillis()
                        val text = runCatching { runBlocking { IgnyxStuckSnapshot.capture() } }.getOrDefault("")
                        windowHungSeen = if (busyWindows(text) >= 2) windowHungSeen + 1 else 0
                        if (windowHungSeen >= 2) {
                            windowHungSeen = 0
                            windowEnds++
                            val ended = IgnyxStuckSnapshot.end(IgnyxServiceMode.WINDOW_EXE)
                            IgnyxTimeline.mark("steam's window hangs: its processes ended ($ended), steam opens it again ($windowEnds of $MAX_WINDOW_ENDS)")
                            // The next start request comes once the new window had time to open.
                            lastNudge = System.currentTimeMillis() - NUDGE_GAP_MS + WINDOW_OPEN_MS
                        }
                    }
                    // Steam just began to prepare the file: is its service working on it, and how?
                    if (x86) {
                        val preparing = newLogText(consoleLog, consoleOffset)?.lines()
                            ?.count { it.contains("AppID $gameId,") && it.contains("changed task to UpdatingDRM") } ?: 0
                        if (preparing > preparingSeen) {
                            preparingSeen = preparing
                            preparingSince = System.currentTimeMillis()
                        } else if (preparingSince != 0L && System.currentTimeMillis() - preparingSince >= PREPARING_LOOK_MS) {
                            preparingSince = 0L
                            snapshot("steam is preparing the game's file")
                        }
                    }
                    val waitSignedOut = when {
                        !serviceHung -> LOGGED_OFF_RESTART_MS
                        ignyxDir != null && IgnyxServiceMode.isSlow(IgnyxServiceMode.current(ignyxDir)) -> SLOW_MODE_MS
                        else -> HUNG_RESTART_MS
                    }
                    if (steamArgs != null && loggedOffAt != 0L && restarts < MAX_RESTARTS && !bootstrapBusy &&
                        System.currentTimeMillis() - loggedOffAt >= waitSignedOut && generation == gen
                    ) {
                        restarts++
                        IgnyxTimeline.mark("steam did not connect again by itself: opening it again ($restarts of $MAX_RESTARTS)")
                        IgnyxLaunchNotice.steamReconnecting()
                        // Looked at again: a slow mode may have finished meanwhile, and then it is kept.
                        if (serviceHung && ignyxDir != null && serviceCpu(snapshot("before opening steam again")) >= HUNG_CPU) {
                            val next = IgnyxServiceMode.advance(ignyxDir)
                            val ok = home != null && IgnyxServiceMode.write(home, ignyxDir)
                            IgnyxTimeline.mark("next box64 mode for steam's service: ${IgnyxServiceMode.MODES[next].name}" + if (ok) "" else " (not set)")
                        }
                        reopenSteam(gen, driveC, steamArgs, run)
                        serviceHung = false
                        reopenedAt = System.currentTimeMillis()
                        loggedOffAt = 0L
                        firstSteamAt = 0L
                        steamSince = 0L
                        // The new Steam starts with the request itself; the next one waits a full gap.
                        lastNudge = System.currentTimeMillis()
                    }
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
                        if (loggedOnAt != 0L) signedInTries++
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
                    // Signed in, asked again and again, files not reported missing, and still no game:
                    // Steam is not starting it (its log may not name why). Counted like a refusal.
                    if (refusals == 0 && signedInTries >= SIGNED_IN_TRIES_AS_REFUSAL && !steamSaysFilesMissing(contentLog, gameId, logOffset)) {
                        IgnyxSteamX86.writeOutcome(
                            outcomeFile, IgnyxSteamX86.R_REFUSED, x86, "game not started after $signedInTries requests while signed in",
                        )
                    }
                }
            }
        }
    }

    /**
     * What this app and its programs sent and received, every 10 s, one report line a minute: shows whether
     * Steam still talks to its server before the server closes the connection. Counts only, no addresses.
     */
    private fun watchTraffic(gen: Int, exe: String) {
        thread(name = "ignyx-steam-traffic", isDaemon = true) {
            runCatching {
                val uid = android.os.Process.myUid()
                fun sent() = android.net.TrafficStats.getUidTxPackets(uid)
                fun got() = android.net.TrafficStats.getUidRxPackets(uid)
                var tx = sent()
                var rx = got()
                val row = StringBuilder()
                repeat(TRAFFIC_SAMPLES) { n ->
                    Thread.sleep(TRAFFIC_STEP_MS)
                    if (generation != gen || exe in IgnyxWatch.runningNames) return@runCatching
                    val t = sent()
                    val r = got()
                    row.append(' ').append(t - tx).append('/').append(r - rx)
                    tx = t
                    rx = r
                    if (n % 6 == 5) {
                        IgnyxTimeline.mark("packets sent/received each 10 s:$row")
                        row.setLength(0)
                    }
                }
            }
        }
    }

    /** How busy Steam's service is in a snapshot, in percent of a core (0 when it isn't there). */
    internal fun serviceCpu(snapshot: String): Int =
        Regex("(?im)^" + Regex.escape(IgnyxServiceMode.EXE) + " pid .*?, cpu (\\d+)%").find(snapshot)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** How many processes of Steam's window are busy all the time in a snapshot. */
    internal fun busyWindows(snapshot: String): Int =
        Regex("(?im)^" + Regex.escape(IgnyxServiceMode.WINDOW_EXE) + " pid .*?, cpu (\\d+)%").findAll(snapshot)
            .count { (it.groupValues[1].toIntOrNull() ?: 0) >= WINDOW_HUNG_CPU }

    private fun snapshot(why: String): String =
        runCatching {
            val text = runBlocking { IgnyxStuckSnapshot.capture() }
            IgnyxTimeline.mark("snapshot: $why")
            // One entry for each program: an entry is cut at 600 characters.
            text.split(Regex("\n(?=\\S)")).filter { it.startsWith("steam", ignoreCase = true) }.take(6)
                .forEach { IgnyxTimeline.mark(it.replace(Regex("\\s*\n\\s*"), "; ")) }
            text
        }.getOrDefault("")

    /** Closes Steam (its own -shutdown first) and opens it again with [args]. */
    private fun reopenSteam(gen: Int, driveC: File, args: String, run: (String) -> Unit) {
        val steam = "\"C:\\Program Files (x86)\\Steam\\steam.exe\""
        fun batch(name: String, body: String) {
            File(driveC, name).writeText("@echo off\r\n$body\r\n")
            // A command returns only when everything it opened has ended, so none of them is waited for.
            thread(name = "ignyx-steam-reopen", isDaemon = true) { runCatching { run("wine cmd /c C:\\$name") } }
        }
        fun goneWithin(ms: Long): Boolean {
            val until = System.currentTimeMillis() + ms
            while (System.currentTimeMillis() < until && generation == gen) {
                Thread.sleep(3_000L)
                if ("steam.exe" !in IgnyxWatch.runningNames) return true
            }
            return "steam.exe" !in IgnyxWatch.runningNames
        }
        batch("ignyx_steam_close.bat", "start \"\" $steam -shutdown")
        if (!goneWithin(SHUTDOWN_WAIT_MS) && generation == gen) {
            IgnyxTimeline.mark("steam did not close by itself: ending it")
            batch("ignyx_steam_end.bat", "taskkill /f /im steam.exe\r\ntaskkill /f /im steamwebhelper.exe")
            goneWithin(SHUTDOWN_WAIT_MS)
        }
        if (generation != gen) return
        // Steam's service stays behind (and may hang in the job of the Steam that is gone): the new Steam
        // starts it again, with the Box64 mode set now.
        if (IgnyxServiceMode.EXE in IgnyxWatch.runningNames) {
            val ended = IgnyxStuckSnapshot.end(IgnyxServiceMode.EXE)
            IgnyxTimeline.mark("steam's service ended ($ended)")
            Thread.sleep(5_000L)
            if (generation != gen) return
        }
        batch("ignyx_steam_open.bat", "start \"\" $steam $args")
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
