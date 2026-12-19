package app.gamenative.yompix

/**
 * Ignyx Play: the one place that decides how Steam's per-account preparing is tried. All tries run
 * one after another inside a single launch, so the player presses Play once; the player's own
 * settings are never changed (each try only changes the preparing step itself).
 *
 * Why these tries: Steam's 32-bit helper (steamhost32.exe) crashed about 2 s after start under
 * FEX's 32-bit layer (an execute access violation, as in FEX issue 6197, worked around there with
 * SMC checks off). Box64's 32-bit layer (wowbox64) is the other road on an arm64ec Wine. The x86_64
 * Wine always runs through Box64, so there only the sync setting can differ.
 */
object IgnyxCegPlan {
    data class Attempt(
        /** Short name for the log. */
        val label: String,
        /** 32-bit layer for this try on an arm64ec Wine ("FEXCore" or "Box64"); null keeps the game's own. */
        val emulator: String? = null,
        /** Extra settings for this try only. */
        val env: Map<String, String> = emptyMap(),
        /** Wine's in-process sync off for this try (Wine server restarted first). */
        val noSync: Boolean = false,
    )

    fun attempts(arm64ec: Boolean, emulator: String?): List<Attempt> {
        val own = Attempt(label = "own settings")
        if (!arm64ec) return listOf(own, Attempt(label = "sync off", noSync = true))
        val fexSmcOff = Attempt(label = "FEX, SMC checks off", emulator = "FEXCore", env = mapOf("FEX_SMCCHECKS" to "none"))
        // Suggested by an outside reviewer: FEX with SMC checks and TSO emulation both off (a looser,
        // faster mode); FEX_* variables override the strict per-program files for this try only.
        val fexLoose = Attempt(
            label = "FEX, SMC and TSO off",
            emulator = "FEXCore",
            env = mapOf("FEX_SMCCHECKS" to "none", "FEX_TSOENABLED" to "0", "FEX_VECTORTSOENABLED" to "0"),
        )
        val box64 = Attempt(label = "Box64 for 32-bit", emulator = "Box64")
        val box64NoSync = Attempt(label = "Box64 for 32-bit, sync off", emulator = "Box64", noSync = true)
        return if (emulator.equals("Box64", ignoreCase = true)) {
            listOf(own, fexSmcOff, fexLoose, box64NoSync)
        } else {
            listOf(own, fexSmcOff, fexLoose, box64, box64NoSync)
        }
    }
}
