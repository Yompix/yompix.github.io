package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.yompix.IgnyxTimeline
import com.winlator.container.Container
import com.winlator.xenvironment.ImageFs
import java.io.File
import timber.log.Timber

/**
 * Ignyx Play: the Metro Redux games start with light picture settings and, when the game language is Russian, in
 * Russian. The game keeps both in `user.cfg`, one `name value` per line, which it writes itself on its first run.
 *
 * The file sits in `4A Games/<game>/<user id>/`, so every folder there is looked through (each game has its own prefix).
 * Every `user.cfg` of the game is changed once and only in lines it already has, so what the player picks in the
 * game's own menu afterwards stays. Before the first run there is no file yet: a short one is left where the game
 * looks for it, and taken away again when the game did not pick it up.
 */
class MetroReduxFix(override val gameId: String, private val folder: String) : KeyedGameFix {
    override val gameSource = GameSource.STEAM

    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean = runCatching {
        val home = File(container.rootDir, ".wine/drive_c/users/${ImageFs.USER}/AppData/Local/4A Games")
        val russian = container.language.equals("russian", ignoreCase = true)
        val light = LIGHT + sizeOf(container.screenSize)
        val seed = File(home, "$folder/$FILE")
        // Fixes run twice in one launch, the second time with the language decided: "1" after the first, "2" after
        // the second, "3" once a later launch has checked whether the game picked the short file up.
        val seeded = container.getExtra(SEEDED)
        val untouched = seed.isFile && seed.readText(Charsets.ISO_8859_1).startsWith(SEED_MARK)
        if (seeded == "2") {
            if (untouched) seed.delete()
            container.putExtra(SEEDED, "3")
            container.saveData()
        }
        if (seeded.isNullOrEmpty() || (seeded == "1" && untouched)) {
            if (seeded == "1" || !hasOwnFile(home, installPath)) {
                seed.parentFile?.mkdirs()
                seed.writeText(seedText(light, russian), Charsets.ISO_8859_1)
                container.putExtra(SEEDED, if (seeded == "1") "2" else "1")
                container.saveData()
                IgnyxTimeline.mark("metro: first settings written, russian $russian")
                return@runCatching true
            }
        }

        val files = ownFiles(home, installPath)
        var changed = false
        if (files.isNotEmpty()) {
            if (container.getExtra(LIGHT_DONE) != "1") {
                files.forEach { changed = rewrite(it, light) || changed }
                container.putExtra(LIGHT_DONE, "1")
                container.saveData()
            }
            if (russian && container.getExtra(RUSSIAN_DONE) != "1") {
                files.forEach { changed = rewrite(it, RUSSIAN) || changed }
                container.putExtra(RUSSIAN_DONE, "1")
                container.saveData()
            }
        }
        if (changed) IgnyxTimeline.mark("metro: light settings, files ${files.size}, russian $russian")
        changed
    }.getOrElse {
        Timber.tag("GameFixes").w(it, "Metro settings failed for %s", gameId)
        false
    }

    private fun ownFiles(home: File, installPath: String): List<File> =
        (home.walkTopDown().maxDepth(4).filter { it.isFile && it.name.equals(FILE, ignoreCase = true) } +
            sequenceOf(File(installPath, FILE)).filter { it.isFile }).toList()

    private fun hasOwnFile(home: File, installPath: String) = ownFiles(home, installPath).isNotEmpty()

    private fun rewrite(file: File, values: Map<String, String>): Boolean {
        val before = file.readText(Charsets.ISO_8859_1)
        val after = withValues(before, values)
        if (after == before) return false
        file.setWritable(true)
        file.writeText(after, Charsets.ISO_8859_1)
        return true
    }

    companion object {
        private const val FILE = "user.cfg"
        private const val SEED_MARK = "r_quality_level 0\r\nr_dx11_tess 0\r\n"
        private const val SEEDED = "ignyxMetroSeeded"
        private const val LIGHT_DONE = "ignyxMetroLight"
        private const val RUSSIAN_DONE = "ignyxMetroRussian"

        /** Low quality; no tessellation, extra PhysX, blur or supersampling: the costly ones on a phone. */
        internal val LIGHT = linkedMapOf(
            "r_quality_level" to "0",
            "r_dx11_tess" to "0",
            "r_af_level" to "0",
            "r_blur_level" to "0",
            "r_supersample" to "1.",
            "ph_advanced_physX" to "0",
        )
        internal val RUSSIAN = linkedMapOf("lang_text" to "ru", "lang_sound" to "ru")

        internal fun sizeOf(screenSize: String?): Map<String, String> {
            val m = Regex("""^(\d{3,5})x(\d{3,5})$""").find(screenSize.orEmpty().trim()) ?: return emptyMap()
            return linkedMapOf("r_res_hor" to m.groupValues[1], "r_res_vert" to m.groupValues[2])
        }

        internal fun seedText(light: Map<String, String>, russian: Boolean): String =
            (light + if (russian) RUSSIAN else emptyMap()).entries.joinToString("") { "${it.key} ${it.value}\r\n" }

        /** [text] with the value of each named line replaced; lines it doesn't have are not added. */
        internal fun withValues(text: String, values: Map<String, String>): String =
            values.entries.fold(text) { t, (key, value) ->
                Regex("""(?im)^([ \t]*${Regex.escape(key)}[ \t]+)[^\r\n]*""").replace(t) { it.groupValues[1] + value }
            }
    }
}

val STEAM_Fix_286690: KeyedGameFix = MetroReduxFix("286690", "Metro 2033")
val STEAM_Fix_287390: KeyedGameFix = MetroReduxFix("287390", "Metro LL")
