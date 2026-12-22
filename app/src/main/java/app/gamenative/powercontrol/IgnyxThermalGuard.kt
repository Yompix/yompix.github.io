package app.gamenative.powercontrol

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager as AndroidPowerManager
import app.gamenative.ui.util.SnackbarManager
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.powercontrol.metrics.ThermalHeadroom
import timber.log.Timber

/**
 * Ignyx Play: heat guard. Uses only what Android gives every app (thermal headroom and status),
 * so it works on any phone without root. When the phone is about to throttle, the FPS cap goes
 * down one step (60 → 45 → 30), so the game keeps a steady pace instead of the phone cutting its
 * clocks hard. When the phone has cooled for a while, the player's own cap comes back.
 *
 * It never touches clocks or files, only the frame limiter, and it stands down while the
 * adaptive cap runs, so the two never fight over the limiter.
 */
object IgnyxThermalGuard {
    private const val TAG = "IgnyxThermalGuard"
    private const val PERIOD_MS = 4_000L
    private const val COOL_HOLD_MS = 60_000L
    /** Heat readings lag, so give each step time to work before the next one. */
    private const val STEP_GAP_MS = 20_000L
    private const val HOT_HEADROOM = 0.92f
    private const val COOL_HEADROOM = 0.70f
    private val STEPS = intArrayOf(60, 45, 30)

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var appContext: Context? = null

    /** The cap the player had before the guard stepped in; null while the guard has not acted. */
    @Volatile private var userCap: Int? = null
    /** The cap the guard set last, to tell when the player changed it since. */
    @Volatile private var guardCap: Int = 0
    /** The guard has lowered the cap and still holds it. */
    fun isActing(): Boolean = userCap != null

    private var coolSinceMs = 0L
    private var lastStepMs = 0L

    @Synchronized
    fun start(context: Context) {
        if (!PrefManager.ignyxThermalGuard) return
        if (thread != null) return
        appContext = context.applicationContext
        val t = HandlerThread("ignyx-heat").also { it.start() }
        thread = t
        handler = Handler(t.looper).also { h -> h.postDelayed({ tick(h) }, PERIOD_MS) }
    }

    /** Stops the guard; [restore] puts the player's cap back if the guard lowered it. */
    @Synchronized
    fun stop(restore: Boolean = true) {
        handler?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        handler = null
        if (restore) restoreUserCap() else { userCap = null; guardCap = 0 }
        coolSinceMs = 0L
        lastStepMs = 0L
    }

    /**
     * One cycle on the guard's own thread. Holds the same lock as [start]/[stop], and runs only
     * for the handler it was posted on, so a cycle that was mid-way when the guard stopped can't
     * lower the cap after [stop] restored it, or post itself onto a newer guard's thread.
     */
    @Synchronized
    private fun tick(h: Handler) {
        if (handler !== h) return
        try {
            runCycle()
        } catch (t: Throwable) {
            Timber.tag(TAG).w(t, "heat guard cycle failed")
        } finally {
            if (handler === h) h.postDelayed({ tick(h) }, PERIOD_MS)
        }
    }

    private fun runCycle() {
        val ctx = appContext ?: return
        if (!PrefManager.ignyxThermalGuard) { restoreUserCap(); return }
        if (AdaptiveFpsCapController.isRunning()) return

        // The player moved the cap since the guard acted: their choice wins.
        if (userCap != null && PowerManager.targetFps != guardCap) {
            userCap = null
            guardCap = 0
        }

        val headroom = ThermalHeadroom.read(ctx, publish = false)
        val status = ThermalHeadroom.status(ctx, publish = false)
        val hot = (headroom != null && headroom >= HOT_HEADROOM) ||
            (status != null && status >= AndroidPowerManager.THERMAL_STATUS_MODERATE)
        val cool = if (headroom != null) headroom < COOL_HEADROOM
        else status != null && status <= AndroidPowerManager.THERMAL_STATUS_LIGHT

        val now = System.currentTimeMillis()
        if (hot) {
            coolSinceMs = 0L
            if (now - lastStepMs >= STEP_GAP_MS) {
                lastStepMs = now
                stepDown(ctx)
            }
        } else if (cool && userCap != null) {
            if (coolSinceMs == 0L) coolSinceMs = now
            if (now - coolSinceMs >= COOL_HOLD_MS) {
                restoreUserCap()
                coolSinceMs = 0L
            }
        } else {
            coolSinceMs = 0L
        }
    }

    private fun stepDown(ctx: Context) {
        val current = PowerManager.targetFps
        val effective = if (current <= 0) Int.MAX_VALUE else current
        val next = STEPS.firstOrNull { it < effective } ?: return
        if (userCap == null) userCap = current
        if (!PowerManager.applyFpsCapToEngines(next)) return
        guardCap = next
        Timber.tag(TAG).i("phone hot, cap %d -> %d", current, next)
        toast(ctx.getString(R.string.ignyx_heat_lowered, next))
    }

    private fun restoreUserCap() {
        val cap = userCap ?: return
        userCap = null
        // Only if the cap is still the guard's: a player's own change since then stays.
        if (PowerManager.targetFps == guardCap) {
            PowerManager.applyFpsCapToEngines(cap)
            Timber.tag(TAG).i("cooled, cap back to %d", cap)
        }
        guardCap = 0
    }

    private fun toast(text: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching { SnackbarManager.show(text) }
        }
    }
}
