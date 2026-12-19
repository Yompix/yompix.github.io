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
    private const val FIRST_WAIT_MS = 45_000L
    private const val GAP_MS = 60_000L
    private const val MAX_TRIES = 4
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
        thread(name = "ignyx-steam-nudge", isDaemon = true) {
            runCatching {
                Thread.sleep(FIRST_WAIT_MS)
                var tries = 0
                while (generation == gen && tries < MAX_TRIES) {
                    val names = IgnyxWatch.runningNames
                    if (exe in names) {
                        IgnyxTimeline.mark("steam client started the game ($exe)")
                        return@runCatching
                    }
                    if ("steam.exe" in names) {
                        tries++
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

    fun stop() {
        generation++
        activeExe = ""
    }
}
