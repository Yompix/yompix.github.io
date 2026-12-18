package app.gamenative.ui.screen.xserver

import android.view.InputDevice
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamenative.R
import kotlinx.coroutines.delay

/**
 * Ignyx Play: which controller is connected, and a short hint card with its own button names.
 *
 * Android reports DualShock 4, DualSense, Xbox and most other pads with the same button codes by
 * position (the bottom face button is always KEYCODE_BUTTON_A), so one per-game layout fits every
 * pad. Only the names shown to the player differ: Cross / Circle on PlayStation, A / B on Xbox.
 */
object IgnyxGamepad {
    enum class Family { PLAYSTATION, XBOX, GENERIC }

    enum class Event { CONNECTED, SECOND, DISCONNECTED, DISCONNECTED_BUTTONS_BACK }

    /** [brandName] is a product name that is never translated, or null to use [nameRes]. */
    data class Pad(val family: Family, val brandName: String?, val nameRes: Int)

    /** [hasLayout]: the game's profile has its own gamepad layout; [buttonsHidden]: the touch overlay is hidden. */
    data class Hint(
        val event: Event, val pad: Pad?, val hasLayout: Boolean, val buttonsHidden: Boolean, val serial: Long,
        /** The game has no gamepad support; the pad plays it as keyboard and mouse. */
        val keyboardLayout: Boolean = false,
    )

    /** Built-in profiles with their own gamepad layout and hint card, by name (ids can move). */
    const val PROFILE_BIOSHOCK_NAME = "BioShock (Ignyx Play)"
    const val PROFILE_KEYBOARD_NAME = "Геймпад как клавиатура и мышь (Ignyx Play)"

    /** DualShock 4 / DualSense touchpads are separate mouse-like devices; they are part of the pad. */
    fun isPadTouchpad(device: InputDevice?): Boolean =
        device != null && device.vendorId == VENDOR_SONY && (device.name ?: "").lowercase().contains("touchpad")

    private const val VENDOR_SONY = 0x054C
    private const val VENDOR_MICROSOFT = 0x045E
    private val DUALSENSE = setOf(0x0CE6)
    private val DUALSENSE_EDGE = setOf(0x0DF2)
    private val DUALSHOCK4 = setOf(0x05C4, 0x09CC, 0x0BA0)

    fun detect(device: InputDevice?): Pad {
        if (device == null) return Pad(Family.GENERIC, null, R.string.ignyx_pad_generic)
        val vendor = device.vendorId
        val product = device.productId
        val name = (device.name ?: "").lowercase()
        return when {
            vendor == VENDOR_SONY && product in DUALSENSE_EDGE -> Pad(Family.PLAYSTATION, "DualSense Edge", 0)
            vendor == VENDOR_SONY && product in DUALSENSE -> Pad(Family.PLAYSTATION, "DualSense", 0)
            vendor == VENDOR_SONY && product in DUALSHOCK4 -> Pad(Family.PLAYSTATION, "DualShock 4", 0)
            vendor == VENDOR_SONY -> Pad(Family.PLAYSTATION, null, R.string.ignyx_pad_playstation)
            name.contains("dualsense") -> Pad(Family.PLAYSTATION, "DualSense", 0)
            name.contains("dualshock") -> Pad(Family.PLAYSTATION, "DualShock 4", 0)
            vendor == VENDOR_MICROSOFT || name.contains("xbox") ->
                Pad(Family.XBOX, null, R.string.ignyx_pad_xbox)
            else -> Pad(Family.GENERIC, null, R.string.ignyx_pad_generic)
        }
    }

    /** Short names of the buttons as printed on the pad. Brand button names stay untranslated. */
    private class Names(
        val bottom: String, val right: String, val left: String, val top: String,
        val l1: String, val r1: String, val l2: String, val r2: String,
        val start: String, val select: String,
        val l3: String = "L3", val r3: String = "R3",
    )

    @Composable
    private fun names(pad: Pad?): Names = when (pad?.family) {
        Family.PLAYSTATION -> Names(
            stringResource(R.string.ignyx_pad_cross), stringResource(R.string.ignyx_pad_circle),
            stringResource(R.string.ignyx_pad_square), stringResource(R.string.ignyx_pad_triangle),
            "L1", "R1", "L2", "R2", "Options",
            if (pad?.brandName == "DualSense" || pad?.brandName == "DualSense Edge") "Create" else "Share",
        )
        Family.XBOX -> Names("A", "B", "X", "Y", "LB", "RB", "LT", "RT", "Menu", "View", "LS", "RS")
        else -> Names("A", "B", "X", "Y", "L1", "R1", "L2", "R2", "Start", "Select")
    }

    @Composable
    private fun padName(pad: Pad?): String =
        pad?.brandName ?: stringResource(pad?.nameRes ?: R.string.ignyx_pad_generic)

    private val Accent = Color(0xFFFF3B5C)

    /** Hint card at the top of the game screen; closes itself, or on a tap. */
    @Composable
    fun HintCard(hint: Hint, onDone: () -> Unit, modifier: Modifier = Modifier) {
        val showsLayout = hint.event == Event.CONNECTED && hint.hasLayout
        val showsKeyboard = hint.event == Event.CONNECTED && !hint.hasLayout && hint.keyboardLayout
        LaunchedEffect(hint.serial) {
            delay(if (showsKeyboard) 14000L else if (showsLayout) 9000L else 4000L)
            onDone()
        }
        val n = names(hint.pad)
        Column(
            modifier = modifier
                .widthIn(max = 520.dp)
                .background(Color(0xE6101018), RoundedCornerShape(10.dp))
                .border(1.dp, Accent.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDone() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            val title = when (hint.event) {
                Event.CONNECTED -> stringResource(R.string.ignyx_pad_connected, padName(hint.pad))
                Event.SECOND -> stringResource(R.string.ignyx_pad_second)
                Event.DISCONNECTED, Event.DISCONNECTED_BUTTONS_BACK -> stringResource(R.string.ignyx_pad_disconnected)
            }
            Text(title, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            when (hint.event) {
                Event.CONNECTED -> if (hint.buttonsHidden) Line(stringResource(R.string.ignyx_pad_hidden))
                Event.DISCONNECTED_BUTTONS_BACK -> Line(stringResource(R.string.ignyx_pad_buttons_back))
                else -> Unit
            }
            if (hint.event == Event.CONNECTED && !showsLayout && !showsKeyboard) {
                Line(stringResource(R.string.ignyx_pad_passthrough))
            }
            if (showsKeyboard) {
                // A game made for keyboard and mouse only: the usual PC shooter keys.
                Line(stringResource(R.string.ignyx_kb_intro))
                Spacer(Modifier.height(4.dp))
                KeyRow(stringResource(R.string.ignyx_pad_left_stick), "W A S D")
                KeyRow(stringResource(R.string.ignyx_pad_right_stick), stringResource(R.string.ignyx_kb_mouse))
                KeyRow("${n.r2} / ${n.l2}", stringResource(R.string.ignyx_kb_clicks))
                KeyRow("${n.bottom} / ${n.right}", stringResource(R.string.ignyx_kb_space_ctrl))
                KeyRow("${n.left} / ${n.top}", "E / R")
                KeyRow("${n.r1} / ${n.l1}", stringResource(R.string.ignyx_kb_wheel))
                KeyRow("${n.l3} / ${n.r3}", "Shift / Enter")
                KeyRow(stringResource(R.string.ignyx_pad_dpad), stringResource(R.string.ignyx_kb_arrows))
                KeyRow(n.start, "Esc")
                KeyRow(n.select, stringResource(R.string.ignyx_bs_app_menu))
                Spacer(Modifier.height(2.dp))
                Line(stringResource(R.string.ignyx_kb_off_tip))
            }
            if (showsLayout) {
                Spacer(Modifier.height(4.dp))
                KeyRow(stringResource(R.string.ignyx_pad_left_stick), stringResource(R.string.ignyx_bs_walk))
                KeyRow(stringResource(R.string.ignyx_pad_right_stick), stringResource(R.string.ignyx_bs_look))
                KeyRow(n.r2, stringResource(R.string.ignyx_bs_fire))
                KeyRow(n.l2, stringResource(R.string.ignyx_bs_switch))
                // Same buttons as BioShock on PS4 / Xbox One.
                KeyRow(n.top, stringResource(R.string.ignyx_bs_jump))
                KeyRow(n.bottom, stringResource(R.string.ignyx_bs_use))
                KeyRow(n.left, stringResource(R.string.ignyx_bs_reload))
                KeyRow(n.right, stringResource(R.string.ignyx_bs_heal))
                KeyRow(n.l3, stringResource(R.string.ignyx_bs_crouch))
                KeyRow(n.r3, stringResource(R.string.ignyx_bs_diary))
                KeyRow("${n.r1} / ${n.l1}", stringResource(R.string.ignyx_bs_weapons))
                KeyRow(stringResource(R.string.ignyx_pad_dpad), stringResource(R.string.ignyx_bs_dpad))
                KeyRow(n.start, stringResource(R.string.ignyx_bs_game_menu))
                KeyRow(n.select, stringResource(R.string.ignyx_bs_app_menu))
                Spacer(Modifier.height(2.dp))
                Line(stringResource(R.string.ignyx_bs_menu_tip, n.r2))
                Line(stringResource(R.string.ignyx_bs_invert_tip))
            }
        }
    }

    @Composable
    private fun Line(text: String) {
        Text(text, color = Color(0xFFE8E8F0), fontSize = 11.sp, lineHeight = 15.sp)
    }

    @Composable
    private fun KeyRow(button: String, action: String) {
        Row {
            Text(
                button,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Default,
                modifier = Modifier.width(118.dp),
            )
            Text(action, color = Color(0xFFE8E8F0), fontSize = 11.sp, fontFamily = FontFamily.Default)
        }
    }
}
