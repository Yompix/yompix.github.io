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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Ignyx Play intro: the pixel fire ([IgnyxFire]) lights up and burns, sparks fly up,
 * then IGNYX PLAY is typed out in the pixel font. Pure Compose, no assets.
 */
private val RED = Color(0xFFFF3B5C)
private val AMBER = Color(0xFFFFB41F)
private val YELLOW = Color(0xFFFFD23F)
private val FIRE = IgnyxFire.COLORS.map { Color(it) }
private val TEXT = Color(0xFFF1F1EE)

private fun hash(x: Int, y: Int, t: Int): Float {
    var h = x * 374761393 + y * 668265263 + t * 2147483647
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

@Composable
fun IgnyxIntro(
    modifier: Modifier = Modifier,
    flameSize: Dp = 112.dp,
    showWordmark: Boolean = true,
) {
    val fire = remember { IgnyxFire() }
    // Moves with the fire's own steps, read only while drawing: the screen is not rebuilt for it.
    var nowMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) {
            kotlinx.coroutines.delay(IgnyxFire.STEP_MS - 8)
            withFrameMillis {
                fire.step()
                nowMs = it - start
            }
        }
    }
    val cursorOn by remember { derivedStateOf { (nowMs / 400) % 2 == 0L } }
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
            val cell = size.minDimension / 1.12f / IgnyxFire.H
            val ox = (size.width - cell * IgnyxFire.W) / 2f
            val oy = size.height - cell * (IgnyxFire.H + 1.5f)

            // Warm light around the fire, breathing with it
            val glow = 0.30f + 0.05f * sin(t * 3.1f) + 0.03f * sin(t * 7.3f)
            val heart = Offset(size.width / 2f, oy + cell * 19f)
            val reach = cell * 25f
            drawCircle(
                Brush.radialGradient(
                    0f to AMBER.copy(alpha = glow),
                    0.45f to RED.copy(alpha = glow * 0.45f),
                    1f to Color.Transparent,
                    center = heart,
                    radius = reach,
                ),
                radius = reach,
                center = heart,
            )

            // A hair over one cell, so no dark seams show between them
            val block = Size(cell + 0.6f, cell + 0.6f)
            for (y in 0 until IgnyxFire.H) {
                for (x in 0 until IgnyxFire.W) {
                    val level = fire.level(x, y)
                    if (level > 0) drawRect(FIRE[level - 1], Offset(ox + x * cell, oy + y * cell), block)
                }
            }

            // Sparks: pixels that rise from the flame and fade out
            for (i in 0 until 12) {
                val period = 1.4f + (i % 4) * 0.35f
                val phase = ((t + i * 0.37f) % period) / period
                val baseX = 6f + hash(i, 7, floor((t + i * 0.37f) / period).toInt()) * 13f
                val px = ox + (baseX + sin((t + i) * 4f) * 1.2f) * cell
                val py = oy + (12f - phase * 16f) * cell
                val a = (1f - phase) * 0.9f
                if (a > 0f) drawRect(if (i % 3 == 0) YELLOW else AMBER, Offset(px, py), Size(cell, cell), alpha = a)
            }
        }

        if (showWordmark) {
            Spacer(Modifier.height(18.dp))
            val full = "IGNYX PLAY"
            val shown = (full.length * word.value).toInt().coerceIn(0, full.length)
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
