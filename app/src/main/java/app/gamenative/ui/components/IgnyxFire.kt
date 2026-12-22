package app.gamenative.ui.components

import kotlin.math.abs
import kotlin.math.sin

/**
 * Ignyx Play: a small living pixel fire. Heat starts in a glowing bed, rises, drifts and cools, the way the old
 * console fires did it, inside a flame outline; the play sign of the logo stays dark in its middle. Plain numbers,
 * no Android and no assets, so it costs next to nothing beside a starting game (about 700 cells, 24 steps a second).
 */
internal class IgnyxFire(seed: Int = 7) {
    private val heat = FloatArray(W * H)
    private var rnd = seed * 7919 + 1
    private var tick = 0

    init {
        repeat(WARM_UP) { step() }
    }

    private fun random(): Float {
        rnd = rnd xor (rnd shl 13)
        rnd = rnd xor (rnd ushr 17)
        rnd = rnd xor (rnd shl 5)
        return (rnd and 0xFFFF) / 65535f
    }

    /** Half the flame's width at [y] (0 = top): a drop, wide low down and narrow at the tip. */
    private fun halfWidth(y: Int): Float {
        val up = 1f - y / (H - 1f)
        return when {
            up < 0.22f -> 5.4f + 4.4f * sin(up / 0.22f * 1.5708f)
            up < 0.34f -> 9.8f
            else -> 9.8f * (1f - (up - 0.34f) / 0.66f).coerceAtLeast(0f).let { it * (0.7f + 0.3f * it) }
        }
    }

    /** Where the flame's middle is at [y]: the tip leans slowly from side to side. */
    private fun middle(y: Int): Float {
        val up = 1f - y / (H - 1f)
        return (W - 1) / 2f + sin(tick * 0.11f + up * 3.2f) * 2.6f * up * up
    }

    fun step() {
        tick++
        for (x in 0 until W) {
            val d = abs(x - (W - 1) / 2f) / 5.4f
            heat[(H - 1) * W + x] = if (d > 1f) 0f else (1.12f - 0.25f * d * d) * (0.86f + 0.14f * random())
        }
        for (y in 0 until H - 1) {
            val half = halfWidth(y)
            val mid = middle(y)
            for (x in 0 until W) {
                val roll = random()
                val drift = if (roll < 0.2f) -1 else if (roll > 0.8f) 1 else 0
                val from = (x + drift).coerceIn(0, W - 1)
                val below = heat[(y + 1) * W + from] * 0.6f +
                    (heat[(y + 1) * W + (x - 1).coerceAtLeast(0)] + heat[(y + 1) * W + x] +
                        heat[(y + 1) * W + (x + 1).coerceAtMost(W - 1)]) * 0.1334f
                val side = abs(x - mid) / (half + 0.5f)
                // The bed spreads into the drop's round belly; above it the flame only cools.
                val feed = if (y > H - 9 && side < 0.8f) 0.055f else 0f
                val cooling = 0.014f + random() * 0.034f + 0.05f * side * side + if (side > 1f) 0.12f + (side - 1f) * 0.9f else 0f
                heat[y * W + x] = (below - cooling + feed).coerceIn(0f, 1.1f)
            }
        }
    }

    /** The colour step of a cell: 0 is empty, [LEVELS] the hottest, [SIGN] the dark play sign. */
    fun level(x: Int, y: Int): Int {
        if (isSign(x, y)) return SIGN
        // The bottom is a rounded bowl: its rim cools towards the edge.
        val low = H - 1 - y
        val rim = if (low < 5) abs(x - (W - 1) / 2f) - BOWL[low] else -9f
        if (rim > 0f) return 0
        val h = heat[y * W + x] - if (rim > -2.5f) (2.5f + rim) * 0.17f + (4 - low) * 0.03f else 0f
        return when {
            h < 0.10f -> 0
            h < 0.24f -> 1
            h < 0.40f -> 2
            h < 0.56f -> 3
            h < 0.72f -> 4
            h < 0.88f -> 5
            else -> LEVELS
        }
    }

    private fun isSign(x: Int, y: Int): Boolean {
        val col = x - SIGN_X
        return col in 0..5 && abs(y - SIGN_Y) <= 5 - col
    }

    companion object {
        const val W = 25
        const val H = 30
        const val LEVELS = 6
        const val SIGN = -1
        const val STEP_MS = 42L
        private const val WARM_UP = 60
        private const val SIGN_X = 10
        private const val SIGN_Y = 19
        private val BOWL = floatArrayOf(3.5f, 5.5f, 7f, 8f, 9f)

        /** ARGB of the colour steps 1..[LEVELS]. */
        val COLORS = longArrayOf(0x8C7A1230, 0xFFC4204A, 0xFFFF3B5C, 0xFFFF7A2F, 0xFFFFB41F, 0xFFFFE27A)
    }
}
