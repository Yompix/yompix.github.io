package app.gamenative.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Ignyx Play intro: the pixel flame lights up and flickers, sparks fly up,
 * then IGNYX PLAY is typed out in the pixel font. Pure Compose, no assets.
 */
private val FLAME = listOf(
    ".......R........",
    "......RR........",
    "......RRR...R...",
    ".....RROR..RR...",
    "....RROORRRRR...",
    "...RROOOORROR...",
    "..RROOYYOOOOR...",
    "..ROOYKYYYOORR..",
    ".RROYYKKYYYOOR..",
    ".ROOYYKKKYYYOR..",
    ".ROYYYKKKKYYOR..",
    ".ROOYYKKKYYYOR..",
    ".RROYYKKYYYOOR..",
    "..ROYYKYYYOORR..",
    "..RROOYYYOORR...",
    "...RRRRRRRRR....",
)

private val RED = Color(0xFFFF3B5C)
private val AMBER = Color(0xFFFFB41F)
private val YELLOW = Color(0xFFFFD23F)
private val TEXT = Color(0xFFF1F1EE)

private fun hash(x: Int, y: Int, t: Int): Float {
    var h = x * 374761393 + y * 668265263 + t * 2147483647
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

@Composable
fun IgnyxIntro(
    modifier: Modifier = Modifier,
    flameSize: Dp = 96.dp,
    showWordmark: Boolean = true,
) {
    var nowMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) {
            withFrameMillis { nowMs = it - start }
        }
    }
    val pop = remember { Animatable(0f) }
    val word = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        pop.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
        word.animateTo(1f, tween(900, easing = LinearEasing))
    }

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            modifier = Modifier
                .size(flameSize * 1.5f)
                .graphicsLayer {
                    val p = pop.value
                    // small overshoot when the flame lights up
                    val s = if (p < 0.8f) p / 0.8f * 1.08f else 1.08f - (p - 0.8f) / 0.2f * 0.08f
                    scaleX = s
                    scaleY = s
                    alpha = p.coerceIn(0f, 1f)
                },
        ) {
            val t = nowMs / 1000f
            val cell = size.minDimension / 1.5f / 16f
            val ox = (size.width - cell * 16) / 2f
            val oy = size.height - cell * 16 - cell
            val frame = floor(t * 10f).toInt() // flicker steps at 10 fps, pixel-art style

            // Glow under the flame
            val glow = 0.18f + 0.06f * sin(t * 3.1f)
            drawCircle(RED.copy(alpha = glow), radius = cell * 9f, center = Offset(size.width / 2f, oy + cell * 10f))

            for (y in FLAME.indices) {
                val row = FLAME[y]
                // the top of the flame sways one pixel left or right
                val sway = if (y < 7) {
                    val v = sin(t * 5f + y * 0.7f)
                    if (v > 0.6f) 1 else if (v < -0.6f) -1 else 0
                } else 0
                for (x in row.indices) {
                    val c = row[x]
                    if (c == '.' || c == 'K') continue
                    val n = hash(x, y, frame)
                    // tips of the flame blink out now and then
                    if (y < 5 && n < 0.18f) continue
                    val color = when (c) {
                        'R' -> if (n > 0.93f) AMBER else RED
                        'O' -> if (n > 0.9f) YELLOW else if (n < 0.05f) RED else AMBER
                        else -> if (n < 0.08f) AMBER else YELLOW
                    }
                    drawRect(color, topLeft = Offset(ox + (x + sway) * cell, oy + y * cell), size = Size(cell, cell))
                }
            }

            // Sparks: pixels that rise from the flame and fade out
            for (i in 0 until 9) {
                val period = 1.4f + (i % 4) * 0.35f
                val phase = ((t + i * 0.37f) % period) / period
                val baseX = 3 + ((hash(i, 7, floor((t + i * 0.37f) / period).toInt()) * 10f).toInt())
                val px = ox + (baseX + sin((t + i) * 4f) * 0.8f) * cell
                val py = oy + (4f - phase * 6f) * cell
                val a = (1f - phase) * 0.9f
                if (a > 0f) drawRect(if (i % 3 == 0) YELLOW else AMBER, Offset(px, py), Size(cell * 0.8f, cell * 0.8f), alpha = a)
            }
        }

        if (showWordmark) {
            Spacer(Modifier.height(18.dp))
            val full = "IGNYX PLAY"
            val shown = (full.length * word.value).toInt().coerceIn(0, full.length)
            val cursorOn = (nowMs / 400) % 2 == 0L
            val text = full.substring(0, shown) + if (shown < full.length || cursorOn) "_" else " "
            Text(
                text = text,
                style = androidx.compose.ui.text.TextStyle(fontFamily = app.gamenative.ui.theme.IgnyxPixel, fontSize = 22.sp, lineHeight = 30.sp, letterSpacing = 1.sp),
                color = TEXT,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "by yompix",
                style = androidx.compose.ui.text.TextStyle(fontFamily = app.gamenative.ui.theme.IgnyxPixel, fontSize = 10.sp, lineHeight = 14.sp),
                color = RED,
                modifier = Modifier.alpha(((word.value - 0.6f) / 0.4f).coerceIn(0f, 1f)),
            )
        }
    }
}

/** Shown once when the app opens: the intro on black, fades out by itself or on a tap. */
@Composable
fun IgnyxStartIntro(onDone: () -> Unit) {
    val fade = remember { Animatable(1f) }
    var leaving by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(leaving) {
        if (!leaving) {
            kotlinx.coroutines.delay(2100)
            leaving = true
        } else {
            fade.animateTo(0f, tween(350))
            onDone()
        }
    }
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .background(Color(0xFF050505))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { leaving = true },
        contentAlignment = Alignment.Center,
    ) {
        IgnyxIntro()
    }
}
