package app.gamenative.yompix

import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.service.SteamService
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import com.winlator.fexcore.FEXCorePreset
import java.io.File
import java.io.RandomAccessFile
import timber.log.Timber

/**
 * Ignyx Play: a faster CPU translation mode for 64-bit games that run slowly, tried once per game,
 * with a safety net. For every Steam game on every phone, not one title.
 *
 * Heavy 64-bit games (Mafia II: Definitive Edition, for example) are held back by the CPU side: the
 * x86-64 code is translated for the phone's ARM cores, and the default FEX mode keeps x86 memory
 * ordering exact (TSO), which costs a lot. The faster mode (FEX "Performance") skips that ordering;
 * most games run fine and noticeably faster, a few become unstable.
 *
 * - A try starts at a launch, only when the game's last run was long and slower than [SLOW_FPS] on average,
 *   with the default FEX mode, an arm64ec Wine and a 64-bit game exe, on the Steam emulator path, and while
 *   the app's own per-game tuning isn't active. A 32-bit game (BioShock, for example) never gets it.
 * - The player's own mode is saved and comes back by itself when a run in the faster mode ends any way but
 *   from the in-game menu; the game is then marked and never tried again.
 * - Two long runs ended from the in-game menu keep it; once kept, two early ends in a row still undo it.
 *   A mode the player picks by hand always wins and ends the try.
 */
object IgnyxSpeedTry {
    private const val K_STATE = "ignyxFexFast" // "", "try", "ok", "bad", "player"
    private const val K_PREV = "ignyxFexFastPrev"
    private const val K_GOOD = "ignyxFexFastGood"
    private const val K_EARLY = "ignyxFexFastEarly"
    /** Set at a launch in the faster mode, cleared when that run is judged: still set = the run never ended normally. */
    private const val K_PENDING = "ignyxFexFastPending"
    private const val SLOW_FPS = 28.0
    private const val CRASH_WINDOW_MS = 4 * 60_000L

    /** Exits the player chose (the in-game menu), not crashes. */
    private val PLAYER_EXITS = setOf("quick_menu")

    /**
     * After a run of a game. [frames] and [ranMs] describe the run. Returns a string resource id of a short
     * notice for the player, or null.
     */
    fun afterRun(context: Context, container: Container, appId: String, reason: String, ranMs: Long, frames: Long?): Int? =
        runCatching { judgeRun(container, reason, ranMs, frames ?: 0L) }
            .onFailure { Timber.w(it, "speed try check failed") }
            .getOrNull()

    /** The app's own average FPS of the run that just ended (kept in the container before this runs). */
    private fun lastRunFps(container: Container): Double? =
        container.getSessionMetadata("avg_fps", "").toDoubleOrNull()?.takeIf { it > 0.0 }

    /** Wine builds where 64-bit game code runs through FEX with the preset (arm64ec). */
    private fun fexRuns64Bit(container: Container): Boolean =
        runCatching { container.wineVersion.orEmpty().contains("arm64ec", ignoreCase = true) }.getOrDefault(false)

    /** A step of the app's own per-game tuning is active: it owns the settings then, so no try. */
    private fun tuningActive(container: Container): Boolean = runCatching {
        app.gamenative.optimize.OptimizeStore(container.rootDir).read().activeProfile != null
    }.getOrDefault(true)

    private fun restorePrev(container: Container, state: String, why: String) {
        val prev = container.getExtra(K_PREV).ifEmpty { FEXCorePreset.INTERMEDIATE }
        if (container.getFEXCorePreset() == FEXCorePreset.PERFORMANCE) container.setFEXCorePreset(prev)
        save(container, K_STATE to state, K_PREV to null, K_GOOD to null, K_EARLY to null, K_PENDING to null)
        IgnyxTimeline.mark("speed try: back to $prev ($why)")
    }

    /**
     * After a run while the faster mode is on. Only a long run ended from the in-game menu, with frames drawn,
     * counts as good; any other end counts against it: during the try once is enough to undo it, once kept
     * two in a row undo it.
     */
    private fun judgeRun(container: Container, reason: String, ranMs: Long, frames: Long): Int? {
        val state = container.getExtra(K_STATE)
        if (state != "try" && state != "ok") return null
        container.putExtra(K_PENDING, null)
        if (container.getFEXCorePreset() != FEXCorePreset.PERFORMANCE) {
            // The player picked another mode by hand: theirs from now on.
            save(container, K_STATE to "player", K_PREV to null, K_GOOD to null, K_EARLY to null)
            return null
        }
        val fps = lastRunFps(container) ?: 0.0
        val good = ranMs >= CRASH_WINDOW_MS && reason in PLAYER_EXITS && frames > 0 && fps >= 5.0
        val playerQuitEarly = ranMs < CRASH_WINDOW_MS && reason in PLAYER_EXITS
        if (good) {
            val n = (container.getExtra(K_GOOD).toIntOrNull() ?: 0) + 1
            if (state == "try" && n >= 2) {
                save(container, K_STATE to "ok", K_GOOD to n.toString(), K_EARLY to null)
                IgnyxTimeline.mark("speed try: faster CPU mode kept after two good runs")
            } else {
                save(container, K_GOOD to n.toString(), K_EARLY to null)
            }
            return null
        }
        // A short visit the player ended from the menu says nothing either way.
        if (playerQuitEarly) {
            container.saveData()
            return null
        }
        val bad = (container.getExtra(K_EARLY).toIntOrNull() ?: 0) + 1
        if (state == "try" || bad >= 2) {
            restorePrev(container, "bad", "run ended by $reason after ${ranMs / 1000} s")
            return app.gamenative.R.string.ignyx_speed_try_reverted
        }
        save(container, K_EARLY to bad.toString())
        return null
    }

    /**
     * Before a launch (background thread). Starts the try when the game has none yet and its last recorded
     * run (kept by the app in the container) was long and slow; undoes the faster mode when the game now
     * goes through Valve's own client, or when something put it back after it was undone.
     * Returns true when the faster mode was switched on now.
     */
    fun beforeLaunch(container: Container, appId: String): Boolean = runCatching {
        val state = container.getExtra(K_STATE)
        val preset = container.getFEXCorePreset()
        if ((state == "try" || state == "ok") && (container.isLaunchRealSteam || container.isLaunchBionicSteam)) {
            restorePrev(container, "player", "the game now starts through Steam's own client")
            return@runCatching false
        }
        if ((state == "try" || state == "ok") && container.getExtra(K_PENDING) == "1" &&
            preset == FEXCorePreset.PERFORMANCE
        ) {
            // The last run in the faster mode never ended normally (the app was closed or stopped during it).
            val bad = (container.getExtra(K_EARLY).toIntOrNull() ?: 0) + 1
            if (state == "try" || bad >= 2) {
                restorePrev(container, "bad", "the last run in the faster mode did not end normally")
                return@runCatching false
            }
            save(container, K_EARLY to bad.toString())
        }
        if ((state == "try" || state == "ok") && preset == FEXCorePreset.PERFORMANCE) {
            save(container, K_PENDING to "1")
            return@runCatching false
        }
        if (state.isNotEmpty()) return@runCatching false
        if (container.isLaunchRealSteam || container.isLaunchBionicSteam) return@runCatching false
        if (!fexRuns64Bit(container) || tuningActive(container)) return@runCatching false
        if (preset != FEXCorePreset.INTERMEDIATE) return@runCatching false
        val lengthSec = container.getSessionMetadata("session_length_sec", "").toDoubleOrNull() ?: return@runCatching false
        val fps = lastRunFps(container) ?: return@runCatching false
        if (lengthSec * 1000 < CRASH_WINDOW_MS || fps >= SLOW_FPS) return@runCatching false
        if (!is64BitGame(container, appId)) return@runCatching false
        container.setFEXCorePreset(FEXCorePreset.PERFORMANCE)
        save(container, K_STATE to "try", K_PREV to preset, K_PENDING to "1")
        IgnyxTimeline.mark("speed try: last run %.1f FPS average, this run uses the faster CPU mode".format(fps))
        true
    }.onFailure { Timber.w(it, "speed try check before launch failed") }.getOrDefault(false)

    private fun save(container: Container, vararg kv: Pair<String, String?>) {
        kv.forEach { (k, v) -> container.putExtra(k, v) }
        container.saveData()
    }

    /** The Steam game's main exe is a 64-bit (x86-64) Windows program. Unknown counts as no. */
    internal fun is64BitGame(container: Container, appId: String): Boolean = runCatching {
        if (ContainerUtils.extractGameSourceFromContainerId(appId) != GameSource.STEAM) return@runCatching false
        val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
        val rel = container.executablePath.orEmpty().trim()
            .removePrefix("A:\\").removePrefix("A:/").removePrefix("a:\\").removePrefix("a:/")
            .ifBlank { SteamService.getInstalledExe(gameId) }
        if (rel.isBlank()) return@runCatching false
        val exe = File(SteamService.getAppDirPath(gameId), rel.replace('\\', '/'))
        if (!exe.isFile) return@runCatching false
        RandomAccessFile(exe, "r").use { f ->
            if (f.length() < 0x40) return@runCatching false
            val mz = ByteArray(2).also { f.readFully(it) }
            if (mz[0] != 'M'.code.toByte() || mz[1] != 'Z'.code.toByte()) return@runCatching false
            f.seek(0x3C)
            val peOff = readU32(f)
            if (peOff <= 0 || peOff > f.length() - 6) return@runCatching false
            f.seek(peOff)
            val sig = ByteArray(4).also { f.readFully(it) }
            if (sig[0] != 'P'.code.toByte() || sig[1] != 'E'.code.toByte() || sig[2] != 0.toByte() || sig[3] != 0.toByte()) {
                return@runCatching false
            }
            val machine = (f.read() and 0xFF) or ((f.read() and 0xFF) shl 8)
            machine == 0x8664
        }
    }.getOrDefault(false)

    private fun readU32(f: RandomAccessFile): Long {
        val b = ByteArray(4).also { f.readFully(it) }
        return (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
    }
}
