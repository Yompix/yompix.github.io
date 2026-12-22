package app.gamenative.yompix

import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Ignyx Play: when a game sits on a black screen, records what its processes are doing, so the
 * log tells a busy loop (a thread eating CPU) from a wait (every thread asleep). Reads only this
 * app's own processes from /proc; prints only the program's file name, never full paths.
 */
object IgnyxStuckSnapshot {
    private const val SAMPLE_MS = 1500L
    private const val TICKS_PER_SEC = 100.0
    private const val MAX_PROCESSES = 40
    private const val MAX_THREADS = 256
    private const val TOP_THREADS = 6

    /** Wine's own helpers and Steam's parts: none of them is the game itself. */
    private val NOT_THE_GAME = setOf(
        "start.exe", "services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "explorer.exe",
        "winhandler.exe", "rpcss.exe", "tabtip.exe", "wineboot.exe", "conhost.exe", "cmd.exe",
        "rundll32.exe", "winemenubuilder.exe", "steam.exe", "steamclient_loader_x64.exe",
        "steamclient_loader.exe", "steamwebhelper.exe", "steamerrorreporter.exe", "wineserver.exe",
        "steamservice.exe", "steam-token.exe", "gn-activate.exe", "galaxycommunication.exe", "winedbg.exe",
    )

    /** After the latest capture: true when a game program was still running, false when only helpers were, null when unknown. */
    @Volatile var lastGameRunning: Boolean? = null
        private set

    private class ThreadInfo(val tid: String, val name: String, val state: String, val ticks: Long, val kernel: Long)

    suspend fun capture(): String = withContext(Dispatchers.IO) {
        lastGameRunning = null
        runCatching {
            val myUid = android.os.Process.myUid()
            val myPid = android.os.Process.myPid().toString()
            val procs = File("/proc").listFiles { f -> f.name.all(Char::isDigit) && f.name != myPid }.orEmpty()
                .mapNotNull { dir ->
                    runCatching {
                        val uid = File(dir, "status").useLines { lines ->
                            lines.firstOrNull { it.startsWith("Uid:") }?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
                        }
                        if (uid != myUid) return@runCatching null
                        val cmd = File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ').trim()
                        val exe = exeName(cmd) ?: return@runCatching null
                        dir to exe
                    }.getOrNull()
                }
                .take(MAX_PROCESSES)
            if (procs.isEmpty()) return@runCatching "(no game processes found)"
            lastGameRunning = procs.any { (_, exe) -> exe.lowercase(Locale.ROOT) !in NOT_THE_GAME }
            val first = procs.associate { (dir, _) -> dir.name to threads(dir) }
            delay(SAMPLE_MS)
            val sb = StringBuilder()
            for ((dir, exe) in procs) {
                val before = first[dir.name].orEmpty().associateBy { it.tid }
                val after = threads(dir)
                if (after.isEmpty()) continue
                val rows = after.map { t -> t to (t.ticks - (before[t.tid]?.ticks ?: t.ticks)).coerceAtLeast(0) }
                val total = rows.sumOf { it.second }
                val states = after.groupingBy { it.state }.eachCount().entries.joinToString(" ") { "${it.key}=${it.value}" }
                sb.append(exe).append(" pid ").append(dir.name).append(": threads ").append(after.size)
                    .append(", open files ").append(openFiles(dir)).append(", cpu ").append(pct(total)).append("%, states ").append(states).append('\n')
                rows.sortedByDescending { it.second }.take(TOP_THREADS).forEach { (t, d) ->
                    val kernel = (t.kernel - (before[t.tid]?.kernel ?: t.kernel)).coerceAtLeast(0)
                    val wchan = runCatching { File(dir, "task/${t.tid}/wchan").readText().trim() }.getOrDefault("?")
                        .take(40).ifEmpty { "-" }
                    sb.append("   ").append(t.name).append(" [").append(t.state).append("] cpu ").append(pct(d))
                        .append(if (kernel > 0) "% (kernel ${pct(kernel)}%) wait " else "% wait ").append(wchan).append('\n')
                }
            }
            sb.toString().ifEmpty { "(game processes ended)" }
        }.getOrElse {
            // A screen that closes mid-sample cancels quietly; nothing is reported for it.
            if (it is CancellationException) throw it
            "(snapshot failed: ${it.javaClass.simpleName})"
        }
    }

    /** Ends this app's own processes running [exe]; for one that hangs so that Windows' own way can't end it. */
    fun end(exe: String): Int = runCatching {
        val myUid = android.os.Process.myUid()
        File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().count { dir ->
            runCatching {
                val uid = File(dir, "status").useLines { l -> l.firstOrNull { it.startsWith("Uid:") }?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull() }
                val pid = dir.name.toInt()
                if (uid != myUid || pid == android.os.Process.myPid()) return@runCatching false
                val cmd = File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ').trim()
                if (!exeName(cmd).equals(exe, ignoreCase = true)) return@runCatching false
                android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL)
                true
            }.getOrDefault(false)
        }
    }.getOrDefault(0)

    /** How many files and connections the program holds, and how many it may (Wine's sync needs one for each object). */
    private fun openFiles(dir: File): String {
        val used = runCatching { File(dir, "fd").list()?.size }.getOrNull() ?: return "?"
        val limit = runCatching {
            File(dir, "limits").useLines { l -> l.firstOrNull { it.startsWith("Max open files") }?.split(Regex("\\s{2,}"))?.getOrNull(1) }
        }.getOrNull() ?: "?"
        return "$used of $limit"
    }

    private fun pct(ticks: Long): String =
        String.format(Locale.US, "%.0f", ticks / TICKS_PER_SEC / (SAMPLE_MS / 1000.0) * 100.0)

    /** The Windows program's file name, or null when this is not a game-side process. */
    internal fun exeName(cmd: String): String? {
        val m = Regex("(?i)([^\\\\/\\s\"]+\\.exe)\\b").find(cmd) ?: return null
        return m.groupValues[1].take(60)
    }

    private fun threads(dir: File): List<ThreadInfo> =
        File(dir, "task").listFiles().orEmpty().take(MAX_THREADS).mapNotNull { t ->
            runCatching {
                val stat = File(t, "stat").readText()
                val close = stat.lastIndexOf(')')
                if (close < 0) return@runCatching null
                val rest = stat.substring(close + 2).split(' ')
                // After the name: state is field 3, utime 14, stime 15 (1-based in proc(5)).
                val state = rest.getOrNull(0) ?: "?"
                val ticks = (rest.getOrNull(11)?.toLongOrNull() ?: 0L) + (rest.getOrNull(12)?.toLongOrNull() ?: 0L)
                val name = stat.substring(stat.indexOf('(') + 1, close).take(24)
                ThreadInfo(t.name, name, state, ticks, rest.getOrNull(12)?.toLongOrNull() ?: 0L)
            }.getOrNull()
        }
}
