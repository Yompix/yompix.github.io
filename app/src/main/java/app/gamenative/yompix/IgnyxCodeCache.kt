package app.gamenative.yompix

import app.gamenative.data.GameSource
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import timber.log.Timber

/**
 * Ignyx Play: FEX code caches kept on the phone only, for 64-bit Steam games.
 *
 * FEX translates a game's x86-64 code to ARM while the game runs. Each piece of code that runs for the
 * first time is translated on the spot, and that pause is the stutter of a new area, a new effect or a new
 * menu (the GPU waits idle meanwhile). FEX can write down which code it translated (a code map), and its
 * offline compiler turns those maps into code caches that the next run loads ready-made. The app already
 * had the whole pipeline (FexCodeMaps, FexCodeCaches), but tied to uploading the maps to a server, which
 * Ignyx Play never does, so it never ran. Here it runs locally: nothing is uploaded, nothing leaves the
 * phone, and every cache can be rebuilt from the maps.
 *
 * Safety: only a Steam game whose own exe is 64-bit (a 32-bit game, BioShock for example, never gets it),
 * with an arm64ec Wine and a FEX pack that ships the offline compiler (checked by FexCodeMaps). Two runs in a
 * row that end early by something other than the in-game menu, or a run that never ended normally, turn it
 * off for that game for good (its caches are then deleted at the next start). A long run ended from the menu
 * resets the count.
 */
object IgnyxCodeCache {
    private const val K_STATE = "ignyxCodeCache" // "" (on when eligible), "off"
    private const val K_STRIKES = "ignyxCodeCacheStrikes"
    /** Set at a launch that records maps / loads caches, cleared when the run is judged. */
    private const val K_PENDING = "ignyxCodeCachePending"
    private const val CRASH_WINDOW_MS = 4 * 60_000L
    private const val STRIKES_TO_OFF = 2
    private val PLAYER_EXITS = setOf("quick_menu")

    /** Local code maps and caches for this container: eligible and not turned off. Never throws. */
    @JvmStatic
    fun localOn(container: Container?): Boolean = runCatching {
        if (container == null) return@runCatching false
        if (container.getExtra(K_STATE) == "off") return@runCatching false
        if (container.isLaunchRealSteam || container.isLaunchBionicSteam) return@runCatching false
        if (ContainerUtils.extractGameSourceFromContainerId(container.id) != GameSource.STEAM) return@runCatching false
        is64Bit(container)
    }.getOrDefault(false)

    /** Exe checks by container id and exe path, kept in memory so the launcher thread never writes the container. */
    private val exeChecks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun is64Bit(container: Container): Boolean {
        val key = container.id + "|" + container.executablePath.orEmpty()
        return exeChecks.getOrPut(key) { IgnyxSpeedTry.is64BitGame(container, container.id) }
    }

    /**
     * Before a launch (background thread). A launch with local caches on whose last such run never ended
     * normally (the app was closed or killed during it) counts one strike.
     */
    fun beforeLaunch(container: Container) {
        runCatching {
            if (!localOn(container)) return
            if (container.getExtra(K_PENDING) == "1") strike(container, "the last run did not end normally")
            if (container.getExtra(K_STATE) == "off") return
            container.putExtra(K_PENDING, "1")
            container.saveData()
        }.onFailure { Timber.w(it, "code cache check before launch failed") }
    }

    /** After a run (exit thread). */
    fun afterRun(container: Container, reason: String, ranMs: Long) {
        runCatching {
            if (container.getExtra(K_PENDING) != "1") return
            container.putExtra(K_PENDING, null)
            val playerExit = reason in PLAYER_EXITS
            when {
                ranMs >= CRASH_WINDOW_MS && playerExit -> container.putExtra(K_STRIKES, null)
                // A short visit the player ended from the menu says nothing either way.
                playerExit -> Unit
                else -> strike(container, "run ended by $reason after ${ranMs / 1000} s")
            }
            container.saveData()
        }.onFailure { Timber.w(it, "code cache check after the run failed") }
    }

    private fun strike(container: Container, why: String) {
        container.putExtra(K_PENDING, null)
        val n = (container.getExtra(K_STRIKES).toIntOrNull() ?: 0) + 1
        if (n >= STRIKES_TO_OFF) {
            container.putExtra(K_STATE, "off")
            container.putExtra(K_STRIKES, null)
            IgnyxTimeline.mark("code cache: off for this game ($why, $n times in a row)")
        } else {
            container.putExtra(K_STRIKES, n.toString())
            IgnyxTimeline.mark("code cache: strike $n of $STRIKES_TO_OFF ($why)")
        }
        container.saveData()
    }
}
