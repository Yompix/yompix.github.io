package app.gamenative.ui.screen.xserver

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gamenative.PrefManager
import app.gamenative.R
import com.winlator.renderer.Texture
import com.winlator.xserver.Drawable
import com.winlator.xserver.Window
import java.nio.ByteBuffer
import kotlinx.coroutines.delay
import timber.log.Timber

/**
 * Ignyx Play: notices a game that sits on a black screen for a long time and offers a way out.
 *
 * The card shows only when all of these hold, so a game that simply loads slowly is left alone:
 *  - the same game window is up for at least [MIN_WINDOW_MS];
 *  - frames have been counted this session (a mode with no frame source never shows it);
 *  - the game has drawn no new frame for [STALL_MS] while the app was in front and not paused;
 *  - the game window's picture is dark, or can't be read (a static launcher or loading
 *    picture that is not dark never shows the card).
 * The player chooses: wait (asked again only once, later), or leave the game with safe launch
 * turned on for it. Safe launch keeps the game's own screen size (no phone shape, no render
 * scale) and is switched off for every game in Settings → Emulation. Leaving sends the log.
 */
internal object IgnyxBlackScreen {
    const val MIN_WINDOW_MS = 75_000L
    const val STALL_MS = 60_000L
    const val SECOND_ASK_MS = 120_000L
    private const val TICK_MS = 3_000L
    private const val SAMPLES_PER_SIDE = 24
    private const val DARK_CHANNEL = 28
    private const val DARK_SHARE = 0.97
    private const val MAX_TREE_DEPTH = 32

    val tickMs get() = TICK_MS

    /**
     * The topmost mapped game window, like the frame counter picks it. The X server changes its
     * window tree on its own thread, so every read is guarded: a race gives null, never a crash.
     */
    fun topmostAppWindow(root: Window?): Window? = runCatching { findTopmost(root, 0) }
        .onFailure { Timber.w(it, "Ignyx black screen: windows not read") }
        .getOrNull()

    private fun findTopmost(window: Window?, depth: Int): Window? {
        if (window == null || depth > MAX_TREE_DEPTH) return null
        // A copy, so the X server thread adding or removing windows can't break the walk.
        val children: List<Window?> = ArrayList<Window?>(window.children)
        for (i in children.indices.reversed()) {
            val child = children[i] ?: continue
            if (!child.attributes.isMapped()) continue
            val inner = findTopmost(child, depth + 1)
            if (inner != null) return inner
            if (child.isApplicationWindow() && child.isRenderable()) return child
        }
        return null
    }

    /**
     * True when the window's picture is dark, false when it is not, null when it can't be read.
     * Only a plain picture kept in app memory is read. A picture kept in graphics memory can be
     * freed by the X server at any moment, and reading freed memory would crash the app, so
     * such a picture counts as unreadable.
     */
    fun isDark(window: Window): Boolean? = runCatching { readDark(window) }
        .onFailure { Timber.w(it, "Ignyx black screen: picture not read") }
        .getOrNull()

    private fun readDark(window: Window): Boolean? {
        if (Drawable.IS_ASR()) return null
        val drawable: Drawable = window.content ?: return null
        val texture: Texture = drawable.texture ?: return null
        if (texture.javaClass != Texture::class.java) return null
        val data: ByteBuffer = drawable.data ?: return null
        if (drawable.texture !== texture) return null
        val w = drawable.width.toInt()
        val h = drawable.height.toInt()
        if (w < 2 || h < 2) return null
        val cap = data.capacity()
        val rowBytes = cap / h
        if (rowBytes < w * 4) return null
        var dark = 0
        var total = 0
        for (sy in 0 until SAMPLES_PER_SIDE) {
            val y = (h - 1) * sy / (SAMPLES_PER_SIDE - 1)
            for (sx in 0 until SAMPLES_PER_SIDE) {
                val x = (w - 1) * sx / (SAMPLES_PER_SIDE - 1)
                val off = y * rowBytes + x * 4
                if (off < 0 || off + 4 > cap) continue
                val b0 = data.get(off).toInt() and 0xFF
                val b1 = data.get(off + 1).toInt() and 0xFF
                val b2 = data.get(off + 2).toInt() and 0xFF
                total++
                if (maxOf(b0, b1, b2) < DARK_CHANNEL) dark++
            }
        }
        return if (total == 0) null else dark >= total * DARK_SHARE
    }

    fun turnOnSafeLaunch(containerId: String) {
        runCatching { PrefManager.ignyxSafeLaunchIds = PrefManager.ignyxSafeLaunchIds + containerId }
            .onFailure { Timber.w(it, "Ignyx safe launch not saved") }
    }
}

private val CardAccent = Color(0xFFFF3B5C)

/**
 * Watches the running game and shows the black screen card. Kept out of XServerScreen so it
 * adds no state to that composable.
 */
@Composable
internal fun IgnyxBlackScreenWatch(
    containerId: String,
    rootWindow: () -> Window?,
    totalFrames: () -> Long,
    isPaused: () -> Boolean,
    onLeaveSafely: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentRoot by rememberUpdatedState(rootWindow)
    val currentFrames by rememberUpdatedState(totalFrames)
    val currentPaused by rememberUpdatedState(isPaused)
    var visible by remember { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    // The game program itself is gone (it closed on its own) while its window stays black.
    var gameGone by remember { mutableStateOf(false) }

    LaunchedEffect(containerId) {
        var windowId = -1
        var windowSince = 0L
        var lastFrames = -1L
        var lastProgress = SystemClock.elapsedRealtime()
        var snoozeUntil = 0L
        while (true) {
            delay(IgnyxBlackScreen.tickMs)
            val now = SystemClock.elapsedRealtime()
            // Track how long the same game window has been up, whatever else happens this tick:
            // a launcher that gives way to the game window starts the count again.
            val window = IgnyxBlackScreen.topmostAppWindow(runCatching { currentRoot() }.getOrNull())
            val id = window?.id ?: -1
            if (id != windowId) {
                windowId = id
                windowSince = if (window != null) now else 0L
            }
            val frames = runCatching { currentFrames() }.getOrDefault(0L)
            val inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            // Valve's Steam client is still updating or preparing the game: not a stuck game.
            if (app.gamenative.yompix.IgnyxSteamNudge.waitingForSteam) {
                lastProgress = now
                lastFrames = frames
                if (visible) visible = false
                continue
            }
            if (!inFront || runCatching { currentPaused() }.getOrDefault(true)) {
                // Time in the menu or behind other apps doesn't count as the game being stuck.
                lastProgress = now
                lastFrames = frames
                continue
            }
            if (frames != lastFrames) {
                lastFrames = frames
                lastProgress = now
                if (visible) visible = false
                continue
            }
            // While the card is up, and for a while after «Wait», nothing new is asked.
            if (visible) {
                snoozeUntil = now + IgnyxBlackScreen.SECOND_ASK_MS
                continue
            }
            if (window == null || asked >= 2 || now < snoozeUntil) continue
            // Only once frames have been counted this session: in a mode where the counter
            // never moves (no frame source), silence must not read as a stuck game. A game
            // that hangs after drawing only a few frames is still caught.
            if (frames <= 0L) continue
            if (now - windowSince < IgnyxBlackScreen.MIN_WINDOW_MS) continue
            if (now - lastProgress < IgnyxBlackScreen.STALL_MS) continue
            if (IgnyxBlackScreen.isDark(window) == false) continue
            Timber.i("Ignyx black screen: no new picture for %d s, frames %d", (now - lastProgress) / 1000, frames)
            // What the game is doing right now goes into the log, if the player leaves.
            // Taken before the card shows, so «Leave» always finds it; the sample takes ~1.5 s.
            val snapshot = app.gamenative.yompix.IgnyxStuckSnapshot.capture()
            // A picture that came back while sampling means the game was only loading.
            if (runCatching { currentFrames() }.getOrDefault(frames) != frames) continue
            app.gamenative.yompix.LogSender.stuckSnapshot = snapshot
            gameGone = app.gamenative.yompix.IgnyxStuckSnapshot.lastGameRunning == false
            asked++
            visible = true
            snoozeUntil = now + IgnyxBlackScreen.SECOND_ASK_MS
        }
    }

    if (!visible || leaving) return
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .background(Color(0xE6101018), RoundedCornerShape(10.dp))
                .border(1.dp, CardAccent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val title = if (gameGone) R.string.ignyx_black_gone_title else R.string.ignyx_black_title
            // What really happened comes first: Steam not preparing the game, then the game gone.
            val body = app.gamenative.yompix.IgnyxLaunchNotice.blackScreenText()
                ?: if (gameGone) R.string.ignyx_black_gone_body else R.string.ignyx_black_body
            Text(stringResource(title), color = CardAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(body), color = Color(0xFFE6E6EE), fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardButton(stringResource(R.string.ignyx_black_wait), primary = false) { visible = false }
                CardButton(stringResource(R.string.ignyx_black_safe), primary = true) {
                    leaving = true
                    IgnyxBlackScreen.turnOnSafeLaunch(containerId)
                    onLeaveSafely()
                }
            }
        }
    }
}

@Composable
private fun CardButton(text: String, primary: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        color = if (primary) Color.White else Color(0xFFE6E6EE),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(if (primary) CardAccent else Color(0x33FFFFFF), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
