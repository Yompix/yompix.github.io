package app.gamenative.yompix

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.gamenative.R
import app.gamenative.ui.util.SnackbarManager
import timber.log.Timber

/**
 * Ignyx Play: launch problems the player must hear about, kept for this launch only, so the
 * black screen card can say what really happened instead of «wait».
 */
object IgnyxLaunchNotice {
    /** Steam did not prepare the game's own executable this launch (the game then closes itself). */
    @Volatile var cegProblem: Int = 0
        private set

    @Volatile var appContext: Context? = null

    /** Set before launch: every automatic try (other Wine, other emulator) was already used for this game. */
    @Volatile var allTriesUsed: Boolean = false

    /** When this launch began (before Steam or the game ran), to tell in the log whether Steam rewrote the game file. */
    @Volatile var launchStartedAt: Long = 0L

    const val CEG_NONE = 0
    const val CEG_FAILED = 1
    const val CEG_OFFLINE = 2
    const val CEG_TIMEOUT = 3

    /** Steam's client could not sign in to the player's account by itself this launch (0 none, 1 never tried, 2 refused). */
    @Volatile var signInProblem: Int = 0
        private set

    fun reset() {
        cegProblem = CEG_NONE
        signInProblem = 0
    }

    /**
     * Valve's client never started signing in, or Steam's server refused the saved sign-in: only the
     * player can sign in, in Steam's own window (the app never asks for or sees a password).
     */
    fun steamSignInNeeded(refused: Boolean) {
        signInProblem = if (refused) 2 else 1
        val ctx = appContext ?: return
        val res = if (refused) R.string.ignyx_steam_sign_in_refused else R.string.ignyx_steam_sign_in
        Handler(Looper.getMainLooper()).post {
            runCatching { SnackbarManager.show(ctx.getString(res)) }
                .onFailure { Timber.w(it, "Ignyx sign-in notice not shown") }
        }
    }

    fun cegFailed(offline: Boolean, timedOut: Boolean = false) {
        cegProblem = when {
            offline -> CEG_OFFLINE
            timedOut -> CEG_TIMEOUT
            else -> CEG_FAILED
        }
        val ctx = appContext ?: return
        val res = blackScreenText() ?: R.string.ignyx_ceg_failed
        // Called from the launch thread; the snackbar (and its sound cue) is shown from the main thread.
        Handler(Looper.getMainLooper()).post {
            runCatching { SnackbarManager.show(ctx.getString(res)) }
                .onFailure { Timber.w(it, "Ignyx launch notice not shown") }
        }
    }

    /** The card text for this launch, or null for the usual one. */
    fun blackScreenText(): Int? = when (cegProblem) {
        CEG_NONE -> when (signInProblem) {
            1 -> R.string.ignyx_steam_sign_in
            2 -> R.string.ignyx_steam_sign_in_refused
            else -> null
        }
        CEG_OFFLINE -> R.string.ignyx_ceg_offline
        else -> if (allTriesUsed) R.string.ignyx_ceg_unsupported else when (cegProblem) {
            CEG_TIMEOUT -> R.string.ignyx_ceg_timeout
            else -> R.string.ignyx_ceg_failed
        }
    }
}
