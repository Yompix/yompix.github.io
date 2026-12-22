package app.gamenative.yompix

import android.content.Context
import app.gamenative.BuildConfig
import java.io.File
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play: how fast each game really ran on this phone, kept per app version, so a new version's gain is a
 * measured number and not a promise. Stays on the phone: one small file, the last [KEEP] versions of each game.
 */
object IgnyxPerfHistory {
    private const val KEEP = 4
    /** Two-second readings; fewer than two minutes of play say nothing yet. */
    private const val MIN_READINGS = 60

    data class Entry(val version: String, val fps: Int, val smoothPercent: Int, val minutes: Int)

    /** Adds [readings] two-second readings of one session to this version's numbers of [gameId]. */
    @Synchronized
    fun add(context: Context, gameId: String, readings: Int, fpsSum: Double, frames: Long, lateFrames: Long) {
        if (gameId.isEmpty() || readings <= 0 || frames <= 0) return
        runCatching {
            val root = read(context)
            val list = root.optJSONArray(gameId) ?: JSONArray()
            var e = (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.optString("v") == BuildConfig.VERSION_NAME }
            if (e == null) {
                e = JSONObject().put("v", BuildConfig.VERSION_NAME)
                list.put(e)
            }
            e!!.put("n", e.optInt("n") + readings)
                .put("fps", e.optDouble("fps", 0.0) + fpsSum)
                .put("frames", e.optLong("frames") + frames)
                .put("late", e.optLong("late") + lateFrames)
            while (list.length() > KEEP) list.remove(0)
            root.put(gameId, list)
            val tmp = File(context.filesDir, "$FILE.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(File(context.filesDir, FILE))
        }.onFailure { Timber.w(it, "Could not keep the speed of %s", gameId) }
    }

    /** The versions this game was played on long enough to compare, newest first. */
    @Synchronized
    fun of(context: Context, gameId: String): List<Entry> = runCatching {
        val list = read(context).optJSONArray(gameId) ?: return@runCatching emptyList()
        (list.length() - 1 downTo 0).map { list.getJSONObject(it) }
            .filter { it.optInt("n") >= MIN_READINGS && it.optLong("frames") > 0 }
            .map {
                Entry(
                    version = it.optString("v"),
                    fps = (it.optDouble("fps") / it.optInt("n")).roundToInt(),
                    smoothPercent = (100.0 - 100.0 * it.optLong("late") / it.optLong("frames")).roundToInt().coerceIn(0, 100),
                    minutes = it.optInt("n") / 30,
                )
            }
    }.getOrDefault(emptyList())

    private fun read(context: Context): JSONObject = runCatching {
        JSONObject(File(context.filesDir, FILE).readText())
    }.getOrDefault(JSONObject())

    private const val FILE = "ignyx_speed.json"
}
