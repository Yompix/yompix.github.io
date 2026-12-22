package app.gamenative.powercontrol

import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import app.gamenative.powercontrol.autotuning.AdaptiveFpsCap
import app.gamenative.powercontrol.metrics.PerformanceMetricsCollector
import app.gamenative.powercontrol.metrics.ThermalHeadroom
import app.gamenative.yompix.IgnyxPerfHistory
import app.gamenative.yompix.IgnyxTimeline
import java.util.Locale
import kotlin.math.roundToInt
import timber.log.Timber

/**
 * Ignyx Play: steady picture. A game that jumps between 35 and 55 frames a second looks jerky; the same
 * game held at 40 looks smooth. When a game can't keep the player's frame cap for half a minute, the cap goes
 * down to the next rate the screen shows evenly (120 Hz: 60, 40, 30); after a steady minute the higher rate is
 * tried again, less and less often when it fails. The player's own cap is the ceiling and is never exceeded.
 *
 * The rules are the app's own [AdaptiveFpsCap], which so far ran only on devices with a vendor performance
 * driver. This needs none: it only moves the frame limiter. It holds still while the heat guard has lowered
 * the cap, while frame generation paces the game, and stands down where the original controller runs.
 *
 * Once a minute it also writes how smooth the game was into the launch timeline (numbers only).
 */
object IgnyxSteadyPace {
    private const val TAG = "IgnyxSteadyPace"
    private const val CYCLE_MS = 1_000L
    private const val STALE_MS = 2_000L
    /** Slower than this is a loading screen, not play. */
    private const val LOADING_FPS = 15f
    /** Only a clear miss lowers the cap: 55 of 60 stays at 60, 50 of 60 doesn't. */
    private const val MISS_SHARE = 0.88f
    private const val LOWEST = 30
    /** The metrics cover the last 2 s, so one reading every 2 s counts every frame once. */
    private const val SAMPLE_EVERY = 2
    private const val SAMPLES_PER_LINE = 30

    @Volatile private var worker: Thread? = null

    @Synchronized
    fun start() {
        if (worker != null) return
        worker = Thread({ loop() }, "ignyx-steady-pace").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        val t = worker ?: return
        worker = null
        t.interrupt()
        // Not when called from the worker's own thread or a slow moment: the loop restores the cap by itself.
        if (t !== Thread.currentThread()) runCatching { t.join(500) }
    }

    /** The player's cap first, then the lower rates [panelHz] shows evenly, down to 30. */
    internal fun ladder(userCap: Int, panelHz: Int): List<Int> {
        if (userCap <= LOWEST) return emptyList()
        val even = if (panelHz >= 50) (1..panelHz / LOWEST).filter { panelHz % it == 0 }.map { panelHz / it } else emptyList()
        val steps = even.toMutableList()
        // 60 Hz screens have nothing even between 60 and 30: 45 is a smaller loss than a jump to 30.
        if (steps.none { it in 36..50 }) steps.add(45)
        if (LOWEST !in steps) steps.add(LOWEST)
        return (listOf(userCap) + steps.filter { it in LOWEST until userCap }.sortedDescending()).distinct()
    }

    private fun panelHz(): Int =
        PowerManager.panelRefreshHz.takeIf { it > 0 } ?: PerformanceMetricsCollector.refreshRateHz.roundToInt()

    /**
     * The average rate of the last ten seconds at the current cap. One 2 s reading of a jumpy game says little:
     * a single fast moment would start the count over each time. The first readings after a change still hold
     * frames from before it and are left out.
     */
    internal class Smooth {
        private val last = ArrayDeque<Float>()
        private var skip = 0

        fun add(fps: Float): Float {
            if (skip > 0) {
                skip--
                return fps
            }
            last.addLast(fps)
            if (last.size > 10) last.removeFirst()
            return last.average().toFloat()
        }

        fun restart(skipFirst: Int) {
            last.clear()
            skip = skipFirst
        }
    }

    private fun loop() {
        val smooth = Smooth()
        val cap = AdaptiveFpsCap { ladder(it, panelHz()) }
        val report = Report()
        var tick = 0
        try {
            while (worker === Thread.currentThread()) {
                Thread.sleep(CYCLE_MS)
                runCatching { cycle(cap, smooth) }.onFailure { Timber.tag(TAG).w(it, "steady pace cycle failed") }
                if (++tick % SAMPLE_EVERY == 0) runCatching { report.sample() }
            }
        } catch (_: InterruptedException) {
        } finally {
            runCatching { restore(cap) }
            runCatching { report.keep() }
        }
    }

    private fun cycle(cap: AdaptiveFpsCap, smooth: Smooth) {
        // While the heat guard holds the cap, its value is not the player's: look away until it gives it back.
        if (IgnyxThermalGuard.isActing()) return cap.interrupt()
        if (AdaptiveFpsCapController.isRunning() || PowerManager.frameSampleStride > 1) return cap.interrupt()
        if (!PrefManager.ignyxSteadyPace) return restore(cap)
        val target = PowerManager.targetFps
        cap.observeCap(target)
        val m = PowerManager.latestMetrics
        if (target <= 0 || m == null || PluviaApp.isOverlayPaused ||
            System.currentTimeMillis() - m.timestampMs > STALE_MS || m.fps < LOADING_FPS
        ) {
            smooth.restart(0)
            return cap.interrupt()
        }
        val fps = smooth.add(m.fps)
        val change = cap.onCycle(fps, fps < cap.effectiveCapFps * MISS_SHARE, true) ?: return
        if (change.requiresApply) {
            if (IgnyxThermalGuard.isActing() || !PowerManager.applyFpsCapToEngines(change.toFps)) return
            IgnyxTimeline.mark(
                "steady pace: %d -> %d FPS (%s, game at %.0f, screen %d Hz)"
                    .format(Locale.US, change.fromFps, change.toFps, change.reason, fps, panelHz()),
            )
            smooth.restart(2)
        }
        cap.commit(change)
    }

    /** Puts the player's cap back when it was lowered here and nobody changed it since. */
    private fun restore(cap: AdaptiveFpsCap) {
        val lowered = cap.effectiveCapFps
        if (cap.userCapFps <= lowered) return
        if (PowerManager.targetFps == lowered) PowerManager.applyFpsCapToEngines(cap.userCapFps)
        cap.observeCap(cap.userCapFps)
    }

    /** One line a minute: how smooth the game was and what was busy. */
    private class Report {
        private val rows = ArrayList<app.gamenative.powercontrol.metrics.MetricsSnapshot>()
        private var core = 0
        // The whole session, for the game page's comparison between app versions
        private val gameId = PowerManager.runningGameId()
        private var readings = 0
        private var fpsSum = 0.0
        private var frames = 0L
        private var late = 0L

        fun keep() {
            val context = PowerManager.contextOrNull() ?: return
            IgnyxPerfHistory.add(context, gameId, readings, fpsSum, frames, late)
        }

        fun sample() {
            val m = PowerManager.latestMetrics ?: return
            if (PluviaApp.isOverlayPaused || m.fps <= 0f) return
            rows.add(m)
            if (m.fps >= LOADING_FPS) {
                readings++
                fpsSum += m.fps
                frames += m.totalFrameCount
                late += m.slowFrameCount
            }
            core = maxOf(core, PerformanceMetricsCollector.latestCoreMaxPercent ?: 0)
            if (rows.size < SAMPLES_PER_LINE) return
            val gpu = rows.mapNotNull { it.gpuUsagePercent }
            val cpu = rows.mapNotNull { it.cpuUsagePercent }
            IgnyxTimeline.mark(
                "play: %.0f FPS (2 s parts %.0f to %.0f), 95%% of frames within %.0f ms, longest %.0f ms, late %d of %d, cap %d, cpu %s, busiest core %d%%, gpu %s, heat %s".format(
                    Locale.US,
                    rows.map { it.fps }.average(), rows.minOf { it.fps }, rows.maxOf { it.fps },
                    rows.map { it.frameTimeP95Ms }.average(), rows.maxOf { it.frameTimeMaxMs },
                    rows.sumOf { it.slowFrameCount }, rows.sumOf { it.totalFrameCount }, PowerManager.targetFps,
                    if (cpu.isEmpty()) "?" else "%.0f%%".format(Locale.US, cpu.average()), core,
                    if (gpu.isEmpty()) "?" else "%.0f%%".format(Locale.US, gpu.average()),
                    ThermalHeadroom.latest?.let { "%.2f".format(Locale.US, it) } ?: "?",
                ),
            )
            rows.clear()
            core = 0
        }
    }
}
