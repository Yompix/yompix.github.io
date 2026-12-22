package app.gamenative.yompix

import android.content.Context
import com.winlator.box86_64.Box86_64Preset
import com.winlator.container.Container
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import java.io.File

/**
 * Ignyx Play: a game whose Steam depot ships a per-account executable (Steam prepares that file for
 * the player's own account the first time it starts the game) runs through Valve's own Steam client.
 * On the phone's usual Windows layer (arm64ec Wine) only the old packaged client runs, and Steam's
 * server can refuse to prepare the file for it (seen: "servers are too busy ... Error Code (55)" for
 * Mafia II (Classic); Valve fixed per-account preparing in a Dec 2025 client, which needs a Windows
 * layer its web view runs on). So, honestly and only with Valve's own client:
 *
 * Since 0.9.38 step 1 is skipped: the first online start already goes to step 2 (see [plan]).
 *
 * 1. Valve's client says in its console log that it could not start the game ("LaunchApp failed")
 *    while signed in, or it never started it after several requests while signed in
 *    ([IgnyxSteamNudge] writes that to the game's outcome file).
 * 2. The next start of that game uses an x86_64 Wine (run through Box64) for Steam and the game, with
 *    Box64's careful preset, and Valve's client may update itself there (only there).
 * 3. When the game starts that way, the game keeps it. When Steam refuses again twice, or the game
 *    doesn't start in [MAX_X86_LAUNCHES] starts, the player's own Wine and preset come back, the game
 *    is marked "not supported here yet" and nothing is switched on its own again until a newer app
 *    version brings new fixes (fix level).
 *
 * Only this game's container is changed (every game has its own); other games are not touched.
 * The player's own Wine and preset are kept in the container and put back. Saves, the Steam account
 * and Steam's files are never touched by this; the Wine switch is the same one the game's settings
 * make (the prefix keeps drive_c, Steam's folder and user.reg).
 */
object IgnyxSteamX86 {
    /** The x86_64 Wine the app can always download itself (launch dependency), used when no newer one is installed. */
    const val FALLBACK_WINE = "proton-9.0-x86_64"
    const val MAX_X86_LAUNCHES = 3
    const val MAX_X86_REFUSALS = 2

    const val K_STATE = "ignyxX86State"
    private const val K_WINE = "ignyxX86Wine"
    private const val K_PRESET = "ignyxX86Preset"
    private const val K_LAUNCHES = "ignyxX86Launches"
    private const val K_REFUSALS = "ignyxX86Refusals"
    private const val K_LEVEL = "ignyxX86Level"
    /** The fix level this game was last started with. */
    private const val K_SEEN_LEVEL = "ignyxX86SeenLevel"

    const val S_NONE = ""
    /** Refused on the usual layer while offline: switch at the next online start. */
    const val S_PENDING = "pending"
    /** Steam and the game run on the x86_64 Wine; not started yet that way. */
    const val S_ACTIVE = "active"
    /** The game started on the x86_64 Wine: kept. */
    const val S_OK = "ok"
    /** Both layers failed: "not supported here yet", no more automatic switching (until new fixes). */
    const val S_FAILED = "failed"
    /** The player picked another Wine by hand while this was on: their choice, nothing automatic. */
    const val S_PLAYER = "player"

    const val R_REFUSED = "refused"
    const val R_STARTED = "started"

    data class Outcome(val result: String, val x86: Boolean, val detail: String)

    data class State(
        val state: String = S_NONE,
        val launches: Int = 0,
        val refusals: Int = 0,
        val level: Int = 0,
    )

    enum class Action { NONE, SWITCH, STAY, RESTORE, UNSUPPORTED }

    data class Plan(val state: State, val action: Action)

    /**
     * What this start does, from what the last start of this game saw ([outcome], may be null) and the
     * state kept in the container. Pure (no files, no Android), so it is tested on its own.
     *
     * @param needsPrepare the game has a per-account executable Steam hasn't prepared yet (as far as the app knows)
     * @param arm64ec the container's Wine right now is an arm64ec one (the usual layer)
     */
    fun plan(st0: State, outcome: Outcome?, needsPrepare: Boolean, online: Boolean, arm64ec: Boolean, fixLevel: Int): Plan {
        var st = st0
        // A newer app with new fixes: a game marked unsupported (or left by the player) may be tried again.
        if ((st.state == S_FAILED || st.state == S_PLAYER) && st.level < fixLevel) st = State()
        val refusedHere = outcome?.result == R_REFUSED
        val startedX86 = outcome?.result == R_STARTED && outcome.x86
        return when (st.state) {
            S_NONE, S_PENDING -> when {
                !needsPrepare || !arm64ec -> Plan(State(), Action.NONE)
                // Straight to the x86_64 Wine: the packaged 2022 client, the only one the usual layer runs,
                // got code 55 for such a game again and again (0.9.22 up to 0.9.37), also signed in with a
                // steady connection, so a try there first only costs the player ten minutes.
                online -> Plan(State(S_ACTIVE, launches = 1, refusals = 0, level = fixLevel), Action.SWITCH)
                else -> Plan(State(S_PENDING, level = fixLevel), Action.NONE)
            }
            S_ACTIVE -> when {
                // The player chose a Wine by hand (the usual layer again): theirs, nothing restored or switched.
                arm64ec -> Plan(State(S_PLAYER, level = fixLevel), Action.NONE)
                startedX86 -> Plan(st.copy(state = S_OK), Action.STAY)
                // Offline, Steam can't prepare anything: such a start is not counted.
                !online -> Plan(st, Action.STAY)
                else -> {
                    val refusals = st.refusals + if (refusedHere && outcome?.x86 == true) 1 else 0
                    if (refusals >= MAX_X86_REFUSALS || st.launches >= MAX_X86_LAUNCHES) {
                        Plan(State(S_FAILED, launches = st.launches, refusals = refusals, level = fixLevel), Action.RESTORE)
                    } else {
                        Plan(st.copy(launches = st.launches + 1, refusals = refusals), Action.STAY)
                    }
                }
            }
            S_OK -> if (arm64ec) Plan(State(S_PLAYER, level = fixLevel), Action.NONE) else Plan(st, Action.STAY)
            S_FAILED -> if (needsPrepare) Plan(st, Action.UNSUPPORTED) else Plan(st, Action.NONE)
            else -> Plan(st, Action.NONE) // S_PLAYER, or an unknown value from a newer build
        }
    }

    // ---- outcome of a start, written by IgnyxSteamNudge while the game session runs ----

    fun outcomeFile(appDirPath: String): File = File(appDirPath, ".ignyx/steam-outcome.txt")

    /** Written once Valve's client started the game: Steam prepared its per-account file then. */
    fun startedFile(appDirPath: String): File = File(appDirPath, ".ignyx/steam-started.txt")

    fun markStarted(outcomeFile: File?) {
        runCatching { outcomeFile?.parentFile?.let { File(it, "steam-started.txt").writeText(System.currentTimeMillis().toString()) } }
    }

    /** Steam lost its connection while it prepared the game: the next start tries without Wine's in-process sync. */
    fun markLinkLost(outcomeFile: File?) {
        runCatching {
            outcomeFile?.parentFile?.let { it.mkdirs(); File(it, LINK_LOST).writeText(System.currentTimeMillis().toString()) }
        }
    }

    /** True when Steam runs on the x86_64 Wine, lost its connection last time and has never started the game yet. */
    fun wantsPlainSync(container: Container, appDirPath: String): Boolean =
        allowsClientUpdate(container) && File(appDirPath, ".ignyx/$LINK_LOST").isFile && !startedFile(appDirPath).isFile

    private const val LINK_LOST = "steam-link-lost.txt"

    /** Written as a whole (temp file + rename), so a start that is cut off never leaves half a file. */
    fun writeOutcome(file: File?, result: String, x86: Boolean, detail: String) {
        if (file == null) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            val clean = detail.replace(Regex("[^A-Za-z0-9 _.,:()'\"-]"), " ").trim().take(120)
            tmp.writeText("result=$result\nx86=$x86\ndetail=$clean\n")
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    /** Reads and removes the last start's outcome (each outcome counts once). */
    fun takeOutcome(file: File): Outcome? = runCatching {
        if (!file.isFile || file.length() > 4096) { file.delete(); return null }
        val map = file.readLines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
        file.delete()
        val result = map["result"] ?: return null
        if (result != R_REFUSED && result != R_STARTED) return null
        Outcome(result, map["x86"] == "true", map["detail"].orEmpty())
    }.getOrNull()

    // ---- Valve's console log ----

    private val LAUNCH_FAILED = Regex("""GameAction \[AppID (\d+), ActionID (\d+)\]\s*:\s*LaunchApp failed(?: with)?\s*(.*)""")

    /**
     * Reasons that are not Steam's server refusing to prepare the file (missing or updating files, a
     * family-shared or unowned game, a full disk, the game already running): those are not helped by
     * another Windows layer, so they never switch it.
     */
    private val NOT_A_PREPARE_REFUSAL = listOf(
        "missing", "update required", "is updating", "needs to be updated", "familyshar", "notowned", "not owned", "license", "disk", "running", "offline", "cancel",
    )

    /**
     * Steam's own "could not start this game" lines for [gameId] in the console log text written
     * during this launch, one per start attempt (ActionID), each with Steam's short reason.
     */
    fun launchRefusals(consoleText: String, gameId: Int): List<String> {
        // A Steam that was opened again counts its attempts from 1 again.
        var steamStart = 0
        return consoleText.lineSequence().mapNotNull { line ->
            if (line.contains("System startup time:")) steamStart++
            LAUNCH_FAILED.find(line)?.let { steamStart to it }
        }
            .filter { (_, m) -> m.groupValues[1] == gameId.toString() }
            .distinctBy { (start, m) -> start to m.groupValues[2] }
            .map { (_, m) -> m.groupValues[3].trim().take(120) }
            .filter { reason -> NOT_A_PREPARE_REFUSAL.none { reason.lowercase().contains(it) } }
            .toList()
    }

    /**
     * Code 16 (timeout) in the preparing step: Steam's server took the request and answered "pending",
     * and the finished file wasn't announced within Steam's three minutes. Not a refusal.
     */
    fun isStillPreparing(reason: String): Boolean = reason.contains("UpdatingDRM") && Regex("\\b16\\b").containsMatchIn(reason)

    // ---- the container ----

    fun read(container: Container): State = State(
        state = container.getExtra(K_STATE),
        launches = container.getExtra(K_LAUNCHES).toIntOrNull() ?: 0,
        refusals = container.getExtra(K_REFUSALS).toIntOrNull() ?: 0,
        level = container.getExtra(K_LEVEL).toIntOrNull() ?: 0,
    )

    private fun write(container: Container, st: State) {
        container.putExtra(K_STATE, st.state.ifEmpty { null })
        container.putExtra(K_LAUNCHES, if (st.launches > 0) st.launches.toString() else null)
        container.putExtra(K_REFUSALS, if (st.refusals > 0) st.refusals.toString() else null)
        container.putExtra(K_LEVEL, if (st.level > 0) st.level.toString() else null)
    }

    /** True while Steam and the game run on the x86_64 Wine for this game: Valve's client may update itself then. */
    fun allowsClientUpdate(container: Container): Boolean {
        val s = container.getExtra(K_STATE)
        return (s == S_ACTIVE || s == S_OK) && !container.wineVersion.contains("arm64ec")
    }

    /**
     * The first start of a game with a build that brings new fixes: refusals seen with older builds no
     * longer count, and a game moved to the x86_64 Wine because of them (without having started there)
     * goes back to the player's own Wine and preset, so the fixes are tried on the usual layer first.
     * A game that starts on the x86_64 Wine, or whose Wine the player picked by hand, stays as it is.
     * True when older refusals must be dropped (caller saves the container).
     */
    fun onNewFixLevel(context: Context, container: Container, fixLevel: Int): Boolean {
        if ((container.getExtra(K_SEEN_LEVEL).toIntOrNull() ?: 0) >= fixLevel) return false
        container.putExtra(K_SEEN_LEVEL, fixLevel.toString())
        val st = read(container)
        if (st.state == S_PENDING) {
            write(container, State())
        } else if (st.state == S_ACTIVE && !container.wineVersion.contains("arm64ec") && container.getExtra(K_WINE).isNotEmpty()) {
            val wine = apply(context, container, Plan(State(), Action.RESTORE))
            IgnyxTimeline.mark("new fixes (level $fixLevel): back to the player's own Wine first ($wine)")
        }
        return true
    }

    /**
     * Applies [plan] to the container (caller saves it). Returns the Wine now used, for the log.
     * SWITCH keeps the player's Wine and Box64 preset and moves to [chooseWine]'s x86_64 Wine with
     * Box64's careful preset (Steam's web view is a browser with its own JIT, which needs Box64's
     * strict memory order and no big blocks); RESTORE puts the player's own back.
     */
    fun apply(context: Context, container: Container, plan: Plan): String {
        when (plan.action) {
            Action.SWITCH -> {
                container.putExtra(K_WINE, container.wineVersion)
                container.putExtra(K_PRESET, container.box64Preset)
                container.wineVersion = chooseWine(context)
                container.box64Preset = Box86_64Preset.STABILITY
            }
            Action.RESTORE -> {
                container.getExtra(K_WINE).takeIf { it.isNotEmpty() }?.let { container.wineVersion = it }
                container.getExtra(K_PRESET).takeIf { it.isNotEmpty() }?.let { container.box64Preset = it }
                container.putExtra(K_WINE, null)
                container.putExtra(K_PRESET, null)
            }
            else -> Unit
        }
        if (plan.state.state == S_PLAYER || plan.state.state == S_NONE) {
            // The player's own choice stands; nothing of ours is kept to put back later, except the
            // Box64 preset this mode set, which goes back to theirs.
            if (container.box64Preset == Box86_64Preset.STABILITY) {
                container.getExtra(K_PRESET).takeIf { it.isNotEmpty() }?.let { container.box64Preset = it }
            }
            container.putExtra(K_WINE, null)
            container.putExtra(K_PRESET, null)
        }
        write(container, plan.state)
        return container.wineVersion
    }

    /**
     * The x86_64 Wine to use: the newest installed x86_64 Proton of version 10 or later (a newer Wine
     * is closer to what Valve's current client expects), otherwise [FALLBACK_WINE], which the app
     * downloads itself before the launch when it is missing.
     */
    fun chooseWine(context: Context): String = runCatching {
        val cm = ContentsManager(context).also { it.syncContents() }
        cm.getProfiles(ContentProfile.ContentType.CONTENT_TYPE_PROTON).orEmpty()
            .filter { it.remoteUrl == null && it.verName.contains("x86_64") && !it.verName.contains("arm64ec") }
            .filter { ContentsManager.getInstallDir(context, it).let { dir -> File(dir, "bin").isDirectory } }
            .mapNotNull { p ->
                val id = ("proton-" + p.verName + "-" + p.verCode).lowercase()
                val major = Regex("^proton-(\\d+)").find(id)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
                // Same shape the Wine lookup accepts (WineInfo pattern), so the launch can resolve it.
                if (!Regex("^proton-[0-9.]+(-[0-9.]+)?-x86_64(-[0-9]+)?$").matches(id)) return@mapNotNull null
                Triple(id, major, p.verCode)
            }
            .filter { it.second >= 10 }
            .maxWithOrNull(compareBy<Triple<String, Int, Int>> { it.second }.thenBy { it.first }.thenBy { it.third })
            ?.first
    }.getOrNull() ?: FALLBACK_WINE
}
