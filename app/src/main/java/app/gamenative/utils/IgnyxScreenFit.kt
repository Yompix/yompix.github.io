package app.gamenative.utils

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import app.gamenative.PrefManager
import com.winlator.container.Container
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play: the game picture fills the phone screen, and the game draws at that size.
 *
 * Two parts, both on by default and switched off together in Settings → Emulation:
 *  1. The game screen takes the phone's shape. A container left on one of the stock
 *     wide sizes (16:9, 16:10) keeps its height and gets the width from the phone's
 *     shape (16:9 on a 20:9 phone left black bars). 4:3 and 5:4 sizes are left alone,
 *     as old games pick them on purpose. Only this session uses it; the stored size stays.
 *  2. Games that keep their resolution in an ini file get it set to the game screen.
 *     When the game's resolution differs from the window, Unreal games draw their
 *     picture into part of the screen and leave a stale band below and to the right.
 *     Covers Unreal Engine 1-2.5 ([WinDrv.WindowsClient], e.g. BioShock) everywhere and
 *     Unreal Engine 3 ([SystemSettings] ResX/ResY) in the player's own config folders
 *     only (never Default*.ini / Base*.ini, which UE3 tracks). Only the changed keys'
 *     old values are kept, in the container; turning the switch off puts those keys back
 *     at the next launch of the game and leaves the rest of the file as the game wrote it.
 */
object IgnyxScreenFit {
    private val WIDE_PRESETS = setOf(
        "854x480", "960x540", "1280x720", "1280x800", "1366x768", "1440x900", "1600x900", "1920x1080",
    )
    private const val MAX_WIDTH = 2560
    private const val MANIFEST = ".ignyx/resolution-orig.json"
    private const val MAX_INI_BYTES = 1L shl 20
    private const val MAX_MANIFEST_BYTES = 1L shl 20
    private const val MAX_INI_FILES_PER_ROOT = 200
    private const val MAX_WALK_ENTRIES = 8000
    private const val TAG_PREFIX = "prefix:"
    private const val TAG_GAME = "game:"
    private const val SEC_UE2 = "windrv.windowsclient"
    private const val SEC_UE3 = "systemsettings"

    /** Session screen size for this phone, or null to keep the stored one. */
    internal fun fittedSize(stored: String, phoneW: Int, phoneH: Int): String? {
        if (stored !in WIDE_PRESETS) return null
        val parts = stored.split("x")
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        val long = max(phoneW, phoneH)
        val short = min(phoneW, phoneH)
        if (short <= 0) return null
        val aspect = long.toDouble() / short
        if (aspect < 1.2 || aspect > 3.0) return null
        val current = w.toDouble() / h
        // Only ever widen: a phone narrower than the stored shape keeps the stored size.
        if (aspect <= current * 1.02) return null
        val width = even(h * aspect)
        if (width > MAX_WIDTH) return null
        return "${width}x$h"
    }

    /** Safe launch after a long black screen: this game keeps its own screen and resolution files. */
    fun isSafeLaunch(container: Container): Boolean =
        runCatching { container.id in PrefManager.ignyxSafeLaunchIds }.getOrDefault(false)

    private fun even(v: Double): Int = ((v / 2.0).roundToInt()) * 2

    /** Render scales offered in Settings, percent of the game screen. */
    val RENDER_SCALES = listOf(100, 85, 70, 50)
    private const val MIN_SCALED_HEIGHT = 360

    /** Container id whose session was drawn smaller this launch (FSR then scales it up). */
    @Volatile
    private var scaledContainerId: String? = null

    /** Game screen drawn at [percent] of [size], both sides even; null when unchanged or too small. */
    internal fun scaledSize(size: String, percent: Int): String? {
        if (percent !in RENDER_SCALES || percent >= 100) return null
        val parts = size.split("x")
        if (parts.size != 2) return null
        val w = parts[0].trim().toIntOrNull() ?: return null
        val h = parts[1].trim().toIntOrNull() ?: return null
        if (w <= 0 || h <= 0) return null
        var sh = even(h * percent / 100.0)
        if (sh < MIN_SCALED_HEIGHT) sh = min(h, MIN_SCALED_HEIGHT)
        if (sh >= h) return null
        val sw = even(w.toDouble() * sh / h)
        if (sw <= 0) return null
        return "${sw}x$sh"
    }

    /** Sets this session's screen size to the phone's shape. Call before the X server starts. */
    fun applySessionScreen(context: Context, container: Container) {
        scaledContainerId = null
        runCatching {
            if (container.isPortraitMode) return
            if (!Container.isX11Display(container.containerVariant, container.displayServer)) return
            var size = container.storedScreenSize
            if (isSafeLaunch(container)) {
                Timber.i("Ignyx safe launch: %s keeps its own screen %s", container.id, size)
                container.setSessionScreenSize(null)
                return
            }
            if (PrefManager.ignyxFitScreen) {
                phoneSize(context)?.let { (pw, ph) ->
                    fittedSize(container.storedScreenSize, pw, ph)?.let { fitted ->
                        Timber.i("Ignyx screen fit: %s -> %s (phone %dx%d)", container.storedScreenSize, fitted, pw, ph)
                        size = fitted
                    }
                }
            }
            val scaled = scaledSize(size, PrefManager.ignyxRenderScale)
            if (scaled != null) {
                Timber.i("Ignyx render scale %d%%: %s -> %s", PrefManager.ignyxRenderScale, size, scaled)
                size = scaled
                scaledContainerId = container.id
            }
            container.setSessionScreenSize(if (size != container.storedScreenSize) size else null)
        }.onFailure { Timber.w(it, "Ignyx screen fit failed") }
    }

    /**
     * When this session draws smaller, upscale with FSR, unless the player picked a scaling of
     * their own in the game menu. Session only: the stored effects stay as they were.
     */
    fun withSessionUpscale(
        container: Container?,
        config: app.gamenative.ui.util.ScreenEffectsConfig,
    ): app.gamenative.ui.util.ScreenEffectsConfig {
        if (container == null || scaledContainerId != container.id) return config
        if (config.scalingMode != app.gamenative.ui.util.ScreenEffectsConfig.SCALING_MODE_NONE) return config
        return config.copy(scalingMode = app.gamenative.ui.util.ScreenEffectsConfig.SCALING_MODE_FSR_ASPECT)
    }

    private fun phoneSize(context: Context): Pair<Int, Int>? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mode = display.mode
            mode.physicalWidth to mode.physicalHeight
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private class Root(val dir: File, val base: File, val tag: String, val depth: Int, val inGameFolder: Boolean)

    /**
     * Before the game starts: set the game's own resolution files to [screenSize], or put
     * the old values back when the switch is off. Never touches saves or executables, and
     * never stops a launch.
     *
     * Manifest: { "v": 2, "files": { "prefix:<path in container>" | "game:<path in game folder>":
     * { "<section>": { "<key>": { "o": old value, "s": value Ignyx set } } } } }.
     * Paths are relative, so a copied container points at its own files.
     */
    fun syncGameResolution(container: Container, gameDir: File?, screenSize: String) {
        runCatching {
            val rootDir = container.rootDir?.canonicalFile ?: return
            val game = gameDir?.takeIf { it.isDirectory }?.canonicalFile
            val manifestFile = File(rootDir, MANIFEST)
            val files = readManifest(manifestFile)
            // The ini sync also serves the render scale, so games draw at the smaller size too.
            if (isSafeLaunch(container) || (!PrefManager.ignyxFitScreen && PrefManager.ignyxRenderScale >= 100)) {
                if (files.length() > 0) restore(files, manifestFile, rootDir, game)
                return
            }
            val parts = screenSize.lowercase(Locale.ROOT).split("x")
            val w = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return
            val h = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return
            if (w !in 320..7680 || h !in 240..4320) return
            val user = File(rootDir, ".wine/drive_c/users/${ImageFs.USER}")
            // The player's own config folders first: that is where games keep live settings.
            val roots = mutableListOf(
                Root(File(user, "AppData/Roaming"), rootDir, TAG_PREFIX, 3, false),
                Root(File(user, "AppData/Local"), rootDir, TAG_PREFIX, 3, false),
                Root(File(user, "Documents"), rootDir, TAG_PREFIX, 6, false),
                Root(File(user, "My Documents"), rootDir, TAG_PREFIX, 6, false),
            )
            game?.let { roots += Root(it, it, TAG_GAME, 4, true) }
            val seen = HashSet<String>()
            for (root in roots) {
                if (!root.dir.isDirectory) continue
                // Each folder gets its own budget, so a big cache folder can't crowd out the game's own.
                val walked = intArrayOf(0)
                // A folder that leads outside the container or the game folder is not ours to edit.
                val dir = root.dir.canonicalFile
                if (!isInside(dir, root.base)) continue
                for (file in iniFiles(dir, root.depth, walked).take(MAX_INI_FILES_PER_ROOT)) {
                    runCatching {
                        val canon = file.canonicalFile
                        if (!isInside(canon, root.base) || !seen.add(canon.path)) return@runCatching
                        val id = root.tag + canon.relativeTo(root.base).invariantSeparatorsPath
                        fixIni(canon, id, w, h, root.inGameFolder, files, manifestFile)
                    }.onFailure { Timber.w(it, "Ignyx resolution: skipped %s", file.name) }
                }
            }
        }.onFailure { Timber.w(it, "Ignyx resolution sync failed") }
    }

    private fun isInside(file: File, base: File): Boolean =
        file.path == base.path || file.path.startsWith(base.path + File.separator)

    private fun iniFiles(root: File, maxDepth: Int, walked: IntArray): Sequence<File> =
        root.walkTopDown()
            .maxDepth(maxDepth)
            .onEnter { dir -> dir == root || !Files.isSymbolicLink(dir.toPath()) }
            .takeWhile { walked[0]++ < MAX_WALK_ENTRIES }
            .filter { f ->
                f.isFile &&
                    f.name.lowercase(Locale.ROOT).endsWith(".ini") &&
                    !Files.isSymbolicLink(f.toPath()) &&
                    f.length() in 1..MAX_INI_BYTES
            }

    private class IniText(val text: String, val charset: Charset, val bom: ByteArray)

    /** Decodes the file; null when it would not write back byte for byte. */
    private fun readIni(file: File): IniText? {
        val bytes = file.readBytes()
        val ini = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                IniText(String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE), Charsets.UTF_16LE, bytes.copyOfRange(0, 2))
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                IniText(String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE), Charsets.UTF_16BE, bytes.copyOfRange(0, 2))
            else -> IniText(String(bytes, Charsets.ISO_8859_1), Charsets.ISO_8859_1, ByteArray(0))
        }
        return if ((ini.bom + ini.text.toByteArray(ini.charset)).contentEquals(bytes)) ini else null
    }

    /**
     * Templates the engine builds live settings from. UE3 tracks Default*.ini and Base*.ini
     * and rebuilds the player's config when they change, so those are never edited. The
     * Unreal 2 template "Default.ini" is the one exception: it is what the player's own ini
     * is copied from on a first launch, and nothing tracks it.
     */
    internal fun isEngineTemplate(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        if (lower == "default.ini") return false
        return lower.startsWith("default") || lower.startsWith("base") || lower.startsWith("defuser")
    }

    private fun wantedKeys(
        section: String, w: Int, h: Int, inGameFolder: Boolean, template: Boolean, present: Set<String>,
    ): Map<String, String>? {
        if (template) return null
        return when (section) {
            SEC_UE2 -> if ("$section.fullscreenviewportx" !in present) null else mapOf(
                "fullscreenviewportx" to w.toString(),
                "fullscreenviewporty" to h.toString(),
                // A phone has no windowed mode worth keeping; a window would put its title bar over the picture.
                "startupfullscreen" to "True",
            )
            SEC_UE3 -> if (inGameFolder) null
            else mapOf("resx" to w.toString(), "resy" to h.toString(), "fullscreen" to "True")
            else -> null
        }
    }

    private fun sectionName(trimmed: String): String? =
        if (trimmed.startsWith("[") && trimmed.contains("]")) {
            trimmed.substring(1, trimmed.indexOf(']')).trim().lowercase(Locale.ROOT)
        } else {
            null
        }

    private fun cleanLine(line: String): String = line.trim().trimStart('\uFEFF', 'ï', '»', '¿').trim()

    /** "section.key" for every key line in the text. */
    internal fun presentKeys(text: String): Set<String> {
        val out = HashSet<String>()
        var section = ""
        for (raw in text.split("\n")) {
            val trimmed = cleanLine(raw.removeSuffix("\r"))
            val sec = sectionName(trimmed)
            if (sec != null) {
                section = sec
            } else {
                val eq = trimmed.indexOf('=')
                if (eq > 0) out += section + "." + trimmed.substring(0, eq).trim().lowercase(Locale.ROOT)
            }
        }
        return out
    }

    /**
     * Sets keys in place. [replace] gets section, key and the current value and returns the
     * new value or null to leave the line. [changed] receives section -> key -> (old, new).
     * Keeps line endings and the spacing around '='. Returns null when nothing changed.
     */
    internal fun rewrite(
        text: String,
        replace: (section: String, key: String, current: String) -> String?,
        changed: MutableMap<String, MutableMap<String, Pair<String, String>>>,
    ): String? {
        val lines = text.split("\n")
        var section = ""
        var any = false
        val out = ArrayList<String>(lines.size)
        for (raw in lines) {
            val cr = raw.endsWith("\r")
            val line = if (cr) raw.dropLast(1) else raw
            val sec = sectionName(cleanLine(line))
            if (sec != null) {
                section = sec
                out += raw
                continue
            }
            val eq = line.indexOf('=')
            if (eq > 0) {
                val key = line.substring(0, eq).trim().lowercase(Locale.ROOT)
                val after = line.substring(eq + 1)
                val lead = after.takeWhile { it == ' ' || it == '\t' }
                val current = after.trim()
                val want = replace(section, key, current)
                if (want != null && want != current) {
                    changed.getOrPut(section) { LinkedHashMap() }.putIfAbsent(key, current to want)
                    out += line.substring(0, eq + 1) + lead + want + if (cr) "\r" else ""
                    any = true
                    continue
                }
            }
            out += raw
        }
        return if (any) out.joinToString("\n") else null
    }

    private fun fixIni(
        file: File, id: String, w: Int, h: Int, inGameFolder: Boolean, files: JSONObject, manifestFile: File,
    ) {
        if (!file.canWrite()) return
        val ini = readIni(file) ?: return
        val lower = ini.text.lowercase(Locale.ROOT)
        if (!lower.contains(SEC_UE2) && !lower.contains(SEC_UE3)) return
        val present = presentKeys(ini.text)
        val template = inGameFolder && isEngineTemplate(file.name)
        val changes = LinkedHashMap<String, MutableMap<String, Pair<String, String>>>()
        val updated = rewrite(ini.text, { sec, key, current ->
            val want = wantedKeys(sec, w, h, inGameFolder, template, present)?.get(key)
            if (want != null && !current.equals(want, ignoreCase = true)) want else null
        }, changes) ?: return
        // Write ahead: the manifest knows about a change before the file has it, so a crash
        // between the two leaves nothing that can't be put back.
        val entry = files.optJSONObject(id) ?: JSONObject().also { files.put(id, it) }
        changes.forEach { (sec, keys) ->
            val secObj = entry.optJSONObject(sec) ?: JSONObject().also { entry.put(sec, it) }
            keys.forEach { (key, values) ->
                val rec = secObj.optJSONObject(key)
                if (rec == null) {
                    secObj.put(key, JSONObject().put("o", values.first).put("s", values.second))
                } else {
                    // The first value seen is the game's own one; only the value Ignyx sets moves.
                    rec.put("s", values.second)
                }
            }
        }
        writeManifest(manifestFile, files)
        writeAtomic(file, ini.bom + updated.toByteArray(ini.charset))
        Timber.i("Ignyx resolution: %s set to %dx%d", file.name, w, h)
    }

    private fun resolve(id: String, rootDir: File, game: File?): File? {
        val (base, rel) = when {
            id.startsWith(TAG_PREFIX) -> rootDir to id.removePrefix(TAG_PREFIX)
            id.startsWith(TAG_GAME) -> (game ?: return null) to id.removePrefix(TAG_GAME)
            else -> return null
        }
        if (rel.isEmpty() || rel.startsWith("/")) return null
        val file = File(base, rel).canonicalFile
        return if (isInside(file, base) && file != base) file else null
    }

    private fun restore(files: JSONObject, manifestFile: File, rootDir: File, game: File?) {
        val keep = JSONObject()
        files.keys().forEach { id ->
            val entry = files.optJSONObject(id) ?: return@forEach
            val ok = runCatching {
                // Game folder not known this time: keep the entry for a later launch.
                if (id.startsWith(TAG_GAME) && game == null) return@runCatching false
                val file = resolve(id, rootDir, game) ?: return@runCatching true
                if (!file.isFile || !file.name.lowercase(Locale.ROOT).endsWith(".ini")) return@runCatching true
                if (Files.isSymbolicLink(file.toPath()) || file.length() > MAX_INI_BYTES) return@runCatching true
                if (!file.canWrite()) return@runCatching false
                val ini = readIni(file) ?: return@runCatching false
                val updated = rewrite(ini.text, { sec, key, current ->
                    val rec = entry.optJSONObject(sec)?.optJSONObject(key)
                    val set = rec?.optString("s", null)
                    val old = rec?.optString("o", null)
                    // Only while the key still holds Ignyx's value: the player or the game may have changed it since.
                    if (set != null && old != null && current.equals(set, ignoreCase = true)) old else null
                }, LinkedHashMap())
                if (updated != null) writeAtomic(file, ini.bom + updated.toByteArray(ini.charset))
                true
            }.getOrDefault(false)
            if (!ok) keep.put(id, entry)
        }
        if (keep.length() == 0) manifestFile.delete() else writeManifest(manifestFile, keep)
    }

    private fun readManifest(file: File): JSONObject = runCatching {
        if (!file.isFile || file.length() > MAX_MANIFEST_BYTES) return@runCatching JSONObject()
        val root = JSONObject(file.readText())
        if (root.optInt("v") != 2) JSONObject() else root.optJSONObject("files") ?: JSONObject()
    }.getOrDefault(JSONObject())

    private fun writeManifest(file: File, files: JSONObject) {
        writeAtomic(file, JSONObject().put("v", 2).put("files", files).toString().toByteArray(Charsets.UTF_8))
    }

    private fun writeAtomic(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".ignyx-tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            // Never write over the file in place: a crash halfway would leave it cut short.
            if (!tmp.renameTo(file)) throw java.io.IOException("could not replace ${file.name}")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
