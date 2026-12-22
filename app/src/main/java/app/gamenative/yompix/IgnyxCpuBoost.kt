package app.gamenative.yompix

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import app.gamenative.powercontrol.metrics.FrameTimeRing
import com.winlator.container.Container
import java.io.File
import timber.log.Timber

/**
 * Ignyx Play: asks Android itself to give the game's busiest threads faster cores and higher clocks, through
 * the system's performance hint API (ADPF), the way native Android games do. No root and no hack: every
 * phone from Android 12 has the API, and the phone's own scheduler decides; on phones where it does nothing,
 * nothing changes.
 *
 * Why: in a heavy 64-bit game the GPU often waits (a few percent busy) while the CPU side is short. The
 * phone's governor sees load spread over many emulator threads and does not raise the clocks of the one
 * thread the frame waits on. Here the game's hottest threads (found once every few seconds from /proc, same
 * app user only) join one hint session, and every frame time is reported against the current frame cap's budget: a frame
 * slower than that makes the system boost those threads; faster frames let it relax (the hint only raises a
 * floor, it never lowers clocks below what the phone would choose on its own).
 *
 * Same games as the local code caches (IgnyxCodeCache: 64-bit Steam games, off after two crashes in a row),
 * so a 32-bit game such as BioShock never gets it. The app's thermal guard still applies.
 */
object IgnyxCpuBoost {
    private const val TARGET_FRAME_NS = 33_333_333L

    /** The time one frame may take at the game's current cap: 60 FPS at most, 30 at least. */
    private fun targetFrameNs(): Long =
        app.gamenative.powercontrol.PowerManager.targetFps.let { if (it <= 0) TARGET_FRAME_NS else 1_000_000_000L / it.coerceIn(30, 60) }

    private const val MAX_THREADS = 6
    private const val MIN_THREAD_PCT = 8
    private const val TICK_MS = 1000L
    private const val RESCAN_EVERY_TICKS = 5
    private const val MAX_FRAME_NS = 1_000_000_000L

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var running = false

    @Synchronized
    fun start(context: Context, container: Container) {
        stop()
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            if (!IgnyxCodeCache.localOn(container)) return
            val manager = context.applicationContext.getSystemService(PerformanceHintManager::class.java) ?: return
            if (manager.preferredUpdateRateNanos < 0) {
                IgnyxTimeline.mark("cpu boost: this phone has no performance hints")
                return
            }
            running = true
            worker = Thread({ loop(manager) }, "ignyx-cpu-boost").apply {
                isDaemon = true
                start()
            }
        }.onFailure { Timber.w(it, "cpu boost not started") }
    }

    @Synchronized
    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun loop(manager: PerformanceHintManager) {
        val scan = HotThreads()
        val frames = LongArray(FrameTimeRing.capacity())
        var session: PerformanceHintManager.Session? = null
        var tids = IntArray(0)
        var lastFrameNs = 0L
        var tick = 0
        var refused = false
        var target = 0L
        try {
            while (running) {
                Thread.sleep(TICK_MS)
                if (!refused && tick++ % RESCAN_EVERY_TICKS == 0) {
                    val hot = scan.pick()
                    if (hot.isNotEmpty() && !hot.contentEquals(tids)) {
                        val next = withThreads(manager, session, hot)
                        if (next == null) {
                            // The phone refused these threads (or hints at all): stop asking, the game plays as before.
                            session?.close()
                            session = null
                            refused = true
                            IgnyxTimeline.mark("cpu boost: the phone did not accept the game's threads")
                        } else {
                            if (session == null) IgnyxTimeline.mark("cpu boost: on for ${hot.size} game threads")
                            if (next !== session) target = 0L
                            session = next
                            tids = hot
                        }
                    }
                }
                val s = session ?: continue
                // The budget follows the cap (steady pace, heat guard, the player's choice).
                val want = targetFrameNs()
                if (want != target) {
                    runCatching { s.updateTargetWorkDuration(want) }
                    target = want
                }
                val now = System.nanoTime()
                val since = maxOf(lastFrameNs + 1, now - 2 * TICK_MS * 1_000_000L)
                val n = FrameTimeRing.copySince(since, frames)
                var prev = lastFrameNs
                for (i in 0 until n) {
                    val t = frames[i]
                    if (prev > 0 && t > prev && t - prev < MAX_FRAME_NS) s.reportActualWorkDuration(t - prev)
                    prev = t
                }
                if (n > 0) lastFrameNs = frames[n - 1]
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Timber.w(e, "cpu boost stopped")
        } finally {
            runCatching { session?.close() }
        }
    }

    /** A session for [tids]: the old one with new threads where the system allows that, else a new one; null if refused. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun withThreads(
        manager: PerformanceHintManager,
        old: PerformanceHintManager.Session?,
        tids: IntArray,
    ): PerformanceHintManager.Session? {
        if (old != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (runCatching { old.setThreads(tids) }.isSuccess) return old
        }
        val created = runCatching { manager.createHintSession(tids, TARGET_FRAME_NS) }.getOrNull() ?: return null
        old?.let { runCatching { it.close() } }
        return created
    }

    /**
     * The busiest process of this app's user (the game; wineserver and the app itself left out) and its
     * busiest threads over the last few seconds, by utime + stime from /proc.
     */
    private class HotThreads {
        private val selfPid = Process.myPid()
        private val uid = Process.myUid()
        private val clkTck = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L).coerceAtLeast(1L)
        private var prevProc = HashMap<Int, Long>()
        private var prevThreads = HashMap<Int, Long>()
        private var prevMs = 0L
        private var pid = -1

        fun pick(): IntArray {
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val dtSec = if (prevMs > 0) (nowMs - prevMs) / 1000.0 else 0.0
            prevMs = nowMs
            val procNow = HashMap<Int, Long>()
            var best = -1
            var bestDelta = 0L
            for (dir in File("/proc").listFiles { f -> f.name.isNotEmpty() && f.name[0].isDigit() }.orEmpty()) {
                val p = dir.name.toIntOrNull() ?: continue
                if (p == selfPid) continue
                try {
                    if (Os.stat(dir.path).st_uid != uid) continue
                    val comm = File(dir, "comm").readText().trim()
                    if (comm == "wineserver") continue
                    val ticks = ticksOf(File(dir, "stat")) ?: continue
                    procNow[p] = ticks
                    val delta = ticks - (prevProc[p] ?: continue)
                    if (delta > bestDelta) {
                        bestDelta = delta
                        best = p
                    }
                } catch (_: Exception) {
                }
            }
            prevProc = procNow
            if (best < 0 || dtSec <= 0.0) return IntArray(0)
            if (best != pid) {
                pid = best
                prevThreads = threadTicks(pid)
                return IntArray(0)
            }
            val now = threadTicks(pid)
            val hot = now.mapNotNull { (tid, ticks) ->
                val prev = prevThreads[tid] ?: return@mapNotNull null
                val pct = ((ticks - prev) * 100.0 / clkTck / dtSec).toInt()
                if (pct >= MIN_THREAD_PCT) tid to pct else null
            }.sortedByDescending { it.second }.take(MAX_THREADS).map { it.first }.sorted()
            prevThreads = now
            return hot.toIntArray()
        }

        private fun threadTicks(pid: Int): HashMap<Int, Long> {
            val out = HashMap<Int, Long>()
            for (t in File("/proc/$pid/task").listFiles().orEmpty()) {
                val tid = t.name.toIntOrNull() ?: continue
                ticksOf(File(t, "stat"))?.let { out[tid] = it }
            }
            return out
        }

        /** utime + stime from a stat file (fields 14 and 15, counted after the name in parentheses). */
        private fun ticksOf(stat: File): Long? = runCatching {
            val s = stat.readText()
            val f = s.substring(s.lastIndexOf(')') + 2).split(' ')
            f[11].toLong() + f[12].toLong()
        }.getOrNull()
    }
}
