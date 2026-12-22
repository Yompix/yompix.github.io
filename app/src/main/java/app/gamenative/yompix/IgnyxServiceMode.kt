package app.gamenative.yompix

import com.winlator.container.Container
import java.io.File

/**
 * Ignyx Play: how Box64 runs Steam's own helper service (steamservice.exe).
 *
 * While Steam prepares a per-account executable it has its service run one of Valve's modules (thread
 * "ClientModuleManager"). Seen on the phone: that thread never finishes (90 % of a core, for minutes),
 * Steam loses its server a minute later and can't even close. So this one program gets its own, stricter
 * Box64 settings; the next [MODES] entry is tried when the service hangs again.
 *
 * Box64 reads `.box64rc` in the home folder (here: this game's container) each time a program starts, on
 * top of its built-in list, and what it says for a program goes before the environment. Nothing in
 * Steam's files or in what the service does is changed.
 */
object IgnyxServiceMode {
    const val EXE = "steamservice.exe"
    const val WINDOW_EXE = "steamwebhelper.exe"
    private const val MARK = "# Ignyx Play: Steam's service"
    private const val FILE = "steam-service-mode.txt"

    class Mode(val name: String, val settings: List<String>)

    private val PRECISE = listOf(
        "BOX64_DYNAREC_DIV0=1",
        "BOX64_RDTSC_1GHZ=1",
        "BOX64_DYNAREC_INTERP_SIGNAL=1",
        "BOX64_DYNAREC_FASTNAN=0",
        "BOX64_DYNAREC_FASTROUND=0",
        "BOX64_LOG=1",
    )

    internal val MODES = listOf(
        // Translated code, every shortcut off; also raises the division-by-zero exception protected code uses.
        Mode(
            "strict",
            PRECISE + listOf(
                "BOX64_DYNAREC_SAFEFLAGS=2", "BOX64_DYNAREC_DF=0", "BOX64_DYNAREC_NATIVEFLAGS=0",
                "BOX64_DYNAREC_STRONGMEM=3", "BOX64_DYNAREC_WEAKBARRIER=0", "BOX64_DYNAREC_BIGBLOCK=0",
                "BOX64_DYNAREC_FORWARD=0", "BOX64_DYNAREC_CALLRET=0", "BOX64_DYNAREC_WAIT=1", "BOX64_DYNAREC_DIRTY=0",
            ),
        ),
        // One instruction after another: the slowest and most exact way.
        Mode("interpreter", PRECISE + "BOX64_DYNAREC=0"),
        // For code that keeps rewriting itself: its pages are checked instead of protected each time.
        Mode(
            "self-modifying",
            PRECISE + listOf("BOX64_DYNAREC_SAFEFLAGS=2", "BOX64_DYNAREC_BIGBLOCK=0", "BOX64_DYNAREC_WAIT=1", "BOX64_DYNAREC_DIRTY=2"),
        ),
    )

    fun isSlow(index: Int): Boolean = MODES[index].name == "interpreter"

    /**
     * Steam's window (a browser) hung the same way with 0.9.45: a thread at 100 % in each of its processes, and
     * then Steam handles no start request. Strict as well, without the slowest settings: Steam gives up on a
     * window that takes too long to open.
     */
    private val WINDOW = listOf(
        "BOX64_DYNAREC_SAFEFLAGS=2", "BOX64_DYNAREC_DF=0", "BOX64_DYNAREC_NATIVEFLAGS=0", "BOX64_DYNAREC_DIV0=1",
        "BOX64_DYNAREC_STRONGMEM=2", "BOX64_DYNAREC_WEAKBARRIER=0", "BOX64_DYNAREC_BIGBLOCK=0",
        "BOX64_DYNAREC_CALLRET=0", "BOX64_DYNAREC_WAIT=1",
    )

    internal fun rcText(index: Int): String =
        (listOf(MARK, "[$EXE]") + MODES[index].settings + listOf("", "[$WINDOW_EXE]") + WINDOW + listOf("", "[steam.exe]", "BOX64_DYNAREC_WAIT=1"))
            .joinToString("\n", postfix = "\n")

    private fun modeFile(ignyxDir: File) = File(ignyxDir, FILE)

    fun current(ignyxDir: File): Int = runCatching { modeFile(ignyxDir).readText().trim().toInt() }.getOrDefault(0).mod(MODES.size)

    /** The next start of the service uses the next mode. Returns its index. */
    fun advance(ignyxDir: File): Int {
        val next = (current(ignyxDir) + 1) % MODES.size
        runCatching { ignyxDir.mkdirs(); modeFile(ignyxDir).writeText(next.toString()) }
        return next
    }

    /** Writes the settings for the service into the container's home folder; a file of the player's own is left alone. */
    fun write(home: File, ignyxDir: File): Boolean = runCatching {
        val rc = File(home, ".box64rc")
        if (rc.isFile && !rc.readText().startsWith(MARK)) return false
        rc.writeText(rcText(current(ignyxDir)))
        true
    }.getOrDefault(false)

    /** Before a launch: on while Steam runs on the x86_64 Wine for this game, gone otherwise. */
    fun prepare(container: Container, appDirPath: String) {
        val home = container.rootDir ?: return
        val dir = File(appDirPath, ".ignyx")
        if (container.isLaunchRealSteam && IgnyxSteamX86.allowsClientUpdate(container)) {
            val ok = write(home, dir)
            IgnyxTimeline.mark("box64 mode for steam's service: ${MODES[current(dir)].name}" + if (ok) "" else " (not set: another .box64rc is there)")
        } else {
            val rc = File(home, ".box64rc")
            if (rc.isFile && rc.readText().startsWith(MARK)) rc.delete()
        }
    }
}
