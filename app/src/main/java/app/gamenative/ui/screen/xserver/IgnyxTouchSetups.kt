package app.gamenative.ui.screen.xserver

import app.gamenative.data.ShooterModeConfig
import com.winlator.container.Container
import com.winlator.inputcontrols.InputControlsManager

/**
 * Ignyx Play: games that get their own touch layout on first launch, as data instead of one `if` per game.
 *
 * Each entry names a built-in profile (found by name, because profile ids can move on existing installs)
 * and the shooter-mode touch (floating stick on the left, look on the right) given to that game once.
 * The player can still pick another profile or change the shooter settings later; the once-only markers
 * keep their choice from being overwritten on the next launch.
 */
object IgnyxTouchSetups {
    /**
     * @param profileName built-in profile to select, only while the game still uses the default profile.
     * @param shooter shooter-mode touch applied once.
     * @param shooterOnlyWithProfile apply [shooter] only when the game really plays with [profileName],
     *   and set no marker while that profile is missing (so it still applies once the profile is there).
     *   False keeps the BioShock behaviour exactly as it was before this table.
     */
    data class Setup(
        val profileName: String,
        val shooter: ShooterModeConfig,
        val shooterOnlyWithProfile: Boolean,
    )

    const val PROFILE_MAFIA2_DE_NAME = "Mafia II: Definitive Edition (Ignyx Play)"

    /** Markers in the container's extras; unchanged names so existing BioShock players see no change. */
    private const val MARK_PROFILE = "ignyxAutoProfile"
    private const val MARK_SHOOTER = "ignyxShooterCfg"

    /** Steam app id -> touch setup. */
    private val steamSetups: Map<Int, Setup> = mapOf(
        // BioShock has no gamepad support: floating joystick on W/A/S/D, drag to look (mouse), both at once.
        7670 to Setup(
            profileName = IgnyxGamepad.PROFILE_BIOSHOCK_NAME,
            shooter = ShooterModeConfig(
                movementType = ShooterModeConfig.MOVEMENT_WASD,
                lookType = ShooterModeConfig.LOOK_MOUSE,
                lookSensitivityX = 1.2f,
                lookSensitivityY = 1.2f,
                movementJoystickBehavior = ShooterModeConfig.JOYSTICK_FLOATING,
                movementJoystickSize = 1.1f,
                showRuntimeToggle = true,
                movementZoneSplit = 0.5f,
                buttonLookThroughEnabled = true,
            ),
            shooterOnlyWithProfile = false,
        ),
        // Mafia II: Definitive Edition plays natively with an Xbox pad, so the touch layout is a virtual pad:
        // left half = floating left stick (walk / steer, analog), right half = floating right stick (camera).
        // Stick outputs are softened so walking and steering stay analog instead of jumping to full at once.
        // Holding a button and dragging also moves the camera (RT fire + aim, LB sprint + look, LT brake + look);
        // a wider drag threshold keeps a wobbling thumb on gas or fire from turning the camera.
        1030830 to Setup(
            profileName = PROFILE_MAFIA2_DE_NAME,
            shooter = ShooterModeConfig(
                movementType = ShooterModeConfig.MOVEMENT_GAMEPAD_LEFT_STICK,
                lookType = ShooterModeConfig.LOOK_GAMEPAD_RIGHT_STICK,
                movementJoystickBehavior = ShooterModeConfig.JOYSTICK_FLOATING,
                lookJoystickBehavior = ShooterModeConfig.JOYSTICK_FLOATING,
                movementJoystickSize = 1.0f,
                lookJoystickSize = 0.85f,
                movementJoystickDeadzone = 0.06f,
                lookJoystickDeadzone = 0.05f,
                movementStickSensitivity = 0.45f,
                lookStickSensitivity = 0.6f,
                showRuntimeToggle = true,
                movementZoneSplit = 0.5f,
                buttonLookThroughEnabled = true,
                buttonLookThroughDragThreshold = 24,
                outerRingSprintEnabled = false,
            ),
            shooterOnlyWithProfile = true,
        ),
    )

    fun forSteamGame(gameId: Int): Setup? = steamSetups[gameId]

    /**
     * Applies the game's setup once. Returns the shooter config when it was applied now (the caller
     * then updates its screen state), or null when nothing changed.
     */
    fun applyOnce(setup: Setup, container: Container, manager: InputControlsManager?): ShooterModeConfig? {
        val ourProfileId = manager?.getProfiles(false)
            ?.firstOrNull { it.name == setup.profileName }
            ?.id
        if (container.getExtra(MARK_PROFILE, "").isEmpty()) {
            if (ourProfileId != null || !setup.shooterOnlyWithProfile) {
                val chosen = container.getExtra("profileId", "")
                if (chosen.isEmpty() || chosen == "0") {
                    ourProfileId?.let { container.putExtra("profileId", it.toString()) }
                }
                container.putExtra(MARK_PROFILE, "1")
                container.saveData()
            }
        }
        if (container.getExtra(MARK_SHOOTER, "").isNotEmpty()) return null
        if (setup.shooterOnlyWithProfile) {
            // Profile not installed (yet): try again next launch.
            if (ourProfileId == null) return null
            // The player plays this game with another layout: leave their shooter settings alone for good.
            if (container.getExtra("profileId", "0") != ourProfileId.toString()) {
                container.putExtra(MARK_SHOOTER, "1")
                container.saveData()
                return null
            }
        }
        container.setShooterMode(true)
        container.setShooterConfig(setup.shooter.toJson())
        container.putExtra(MARK_SHOOTER, "1")
        container.saveData()
        return setup.shooter
    }
}
