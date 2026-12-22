package app.gamenative.yompix

import android.content.Context
import app.gamenative.PrefManager
import app.gamenative.enums.Marker
import app.gamenative.html5.host.WebViewLocaleResolver
import app.gamenative.service.SteamService
import app.gamenative.utils.DepotManifestFiles
import app.gamenative.utils.MarkerUtils
import app.gamenative.utils.Net
import com.winlator.container.Container
import com.winlator.core.WineRegistryEditor
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play: the game language of a Steam game for a player who never chose one.
 *
 * Every container used to start in English ("english" is the container default), whatever the
 * phone's language. The Steam emulator answers the game's "which language?" (GetCurrentGameLanguage)
 * with the container language, so every game started in English even when it ships the player's
 * language (Mafia II: Definitive Edition with Russian, for example).
 *
 * Rules, for every Steam game and every phone, not one title:
 * - A language the player picked (in the game's settings, or a non-English global default) is never
 *   changed. A pick made in the game's settings is marked with [EXTRA_CHOSEN].
 * - Otherwise the game gets the phone's (or the app's own) language when the game has it: from the
 *   store's language list (fetched once per game, kept in the container) and the game's language
 *   depots. A language the game doesn't have keeps (or goes back to) English.
 * - A language whose files sit in a depot of its own is used only when that depot is installed (or the
 *   game isn't installed yet, so the app's download fetches that language). Never half switched: an
 *   installed game whose language depot isn't on disk keeps its language, nothing is downloaded or
 *   deleted here. The player can still pick the language in the game's settings (that downloads it).
 * - Saves, the Steam account and game files are never touched. Only the container language (the same
 *   value the game's settings change) and, for the emulator, Steam's own "Language" registry value.
 * - Only the Steam emulator path: with Valve's own Steam client (real or Android), Steam decides the
 *   game language itself and switching it here could start a language download in Steam.
 */
object IgnyxGameLanguage {
    /** "1" when the player picked the game language themselves (kept as it is). */
    const val EXTRA_CHOSEN = "ignyxLanguageChosen"

    /** The language the app set by itself, so a later phone language change can follow. */
    const val EXTRA_AUTO = "ignyxLanguageAuto"

    /** The store's language list of the game (Steam names, comma separated), or "-" when it has none. */
    const val EXTRA_STORE = "ignyxStoreLanguages"

    /** When the last store read failed (ms), so it is tried again only after [STORE_RETRY_MS]. */
    private const val EXTRA_STORE_FAILED = "ignyxStoreLanguagesFailedAt"
    private const val STORE_RETRY_MS = 24L * 60 * 60 * 1000

    private const val ENGLISH = "english"
    private const val STORE_NONE = "-"
    private const val STEAM_KEY = "Software\\Valve\\Steam"

    /** Steam language name of the app's language (the phone's when the app follows the phone). */
    fun phoneLanguage(): String? = runCatching {
        WebViewLocaleResolver.bcp47ToGoldberg(WebViewLocaleResolver.resolve(null, PrefManager.appLanguage))
    }.getOrNull()

    /** True when the container's language is the player's own pick (never changed by the app). */
    fun isPlayerChoice(container: Container): Boolean {
        if (container.getExtra(EXTRA_CHOSEN) == "1") return true
        val current = container.language.lowercase(Locale.ROOT)
        if (current == ENGLISH) return false
        // A non-English language the app didn't set: the player's own (from before this marker existed).
        return container.getExtra(EXTRA_AUTO) != current
    }

    /**
     * What a player who never chose gets: their global default when they set one other than English,
     * otherwise the app's/phone's language.
     */
    private fun wantedLanguage(): String? {
        val global = runCatching { PrefManager.containerLanguage.lowercase(Locale.ROOT) }.getOrDefault(ENGLISH)
        if (global.isNotBlank() && global != ENGLISH) return global
        return phoneLanguage()
    }

    /**
     * The language a new download of [steamAppId] should fetch when no container exists yet (or the
     * container's language is not the player's pick). Falls back to [fallback] whenever anything is
     * unknown, so a download never asks for a language the game can't give.
     */
    fun languageForNewDownload(steamAppId: Int, container: Container?, fallback: String): String = runCatching {
        if (container != null && (isPlayerChoice(container) || container.language.lowercase(Locale.ROOT) != ENGLISH)) {
            return@runCatching container.language
        }
        // A game that runs through Valve's own client keeps the plain choice: the launch never switches
        // its language (Steam decides it there), so files in another language would only be fetched again.
        val viaValveClient = if (container != null) {
            container.isLaunchRealSteam || container.isLaunchBionicSteam
        } else {
            PrefManager.launchRealSteam || PrefManager.launchBionicSteam
        }
        if (viaValveClient) return@runCatching fallback
        if (runCatching { app.gamenative.utils.SteamUtils.hasCustomExecutables(steamAppId) }.getOrDefault(true)) {
            return@runCatching fallback
        }
        val wanted = wantedLanguage() ?: return@runCatching fallback
        if (wanted == fallback.lowercase(Locale.ROOT)) return@runCatching fallback
        val appInfo = SteamService.getAppInfoOf(steamAppId) ?: return@runCatching fallback
        val depotLanguages = baseLanguageDepots(appInfo.depots.values).mapTo(mutableSetOf()) { it.language }
        // Only a language with its own depot is known to be downloadable before the store list is read;
        // the licence check of the download itself still falls back when the depot isn't licensed.
        if (wanted in depotLanguages && licensedFor(steamAppId, wanted)) wanted else fallback
    }.getOrDefault(fallback)

    /**
     * Before a Steam game starts in the emulator mode: sets the game language as the rules above say
     * and writes Steam's "Language" registry value to match. Returns the new language when it changed
     * (for a short notice), null otherwise. Runs on a background thread; at most one store request per
     * game (kept), skipped when offline.
     */
    fun applyBeforeLaunch(context: Context, container: Container, steamAppId: Int, isOffline: Boolean): String? {
        val changed = runCatching { decide(container, steamAppId, isOffline) }
            .onFailure { Timber.w(it, "game language check failed for %d", steamAppId) }
            .getOrNull()
        if (changed != null) {
            val previous = container.language
            container.language = changed
            container.putExtra(EXTRA_AUTO, if (changed == ENGLISH) null else changed)
            // Older containers may keep the language as an extra too, which the emulator's settings read first.
            if (container.getExtra("language").isNotEmpty()) container.putExtra("language", changed)
            // LC_ALL (number and text format of the whole Windows side) is left as it is: only a language
            // the player picks in the game's settings changes it, so an automatic switch never changes how
            // a game reads numbers.
            // The emulator's settings files (configs.user.ini language=) are written again at this start,
            // exactly as after a language change in the game's settings.
            runCatching {
                val appDir = SteamService.getAppDirPath(steamAppId)
                MarkerUtils.removeMarker(appDir, Marker.STEAM_DLL_REPLACED)
                MarkerUtils.removeMarker(appDir, Marker.STEAM_COLDCLIENT_USED)
            }
            container.saveData()
            IgnyxTimeline.mark("game language: $previous -> $changed (player never chose one; app language ${phoneLanguage() ?: "-"})")
        } else {
            IgnyxTimeline.mark(
                "game language: ${container.language}" +
                    (if (isPlayerChoice(container)) " (player's choice)" else " (automatic)"),
            )
        }
        lastFallback = null
        var effective = container.language.lowercase(Locale.ROOT)
        runCatching {
            val chosen = container.language.lowercase(Locale.ROOT)
            effective = effectiveLanguage(container, steamAppId, isOffline)
            // What the Steam emulator tells the game (configs.user.ini language=). Kept apart from the
            // player's pick, which stays as it is; a change rewrites the emulator's settings at this start.
            val emuWanted = if (effective == chosen) "" else "$chosen>$effective"
            if (container.getExtra(EXTRA_EMU_LANGUAGE) != emuWanted) {
                container.putExtra(EXTRA_EMU_LANGUAGE, emuWanted.ifEmpty { null })
                val appDir = SteamService.getAppDirPath(steamAppId)
                MarkerUtils.removeMarker(appDir, Marker.STEAM_DLL_REPLACED)
                MarkerUtils.removeMarker(appDir, Marker.STEAM_COLDCLIENT_USED)
                container.saveData()
            }
            if (effective != chosen) {
                IgnyxTimeline.mark("game language: the game has no $chosen, its own setting gets $effective")
                val key = "$chosen>$effective"
                if (container.getExtra(EXTRA_FALLBACK_SHOWN) != key) {
                    lastFallback = chosen to effective
                    container.putExtra(EXTRA_FALLBACK_SHOWN, key)
                    container.saveData()
                }
            }
            syncGameLanguageFiles(container, steamAppId, effective)
        }.onFailure { Timber.w(it, "game language file not synced for %d", steamAppId) }
        syncSteamRegistryLanguage(container, effective)
        return changed
    }

    /** Language the Steam emulator reports when it differs from the container language (see [emulatorLanguage]). */
    const val EXTRA_EMU_LANGUAGE = "ignyxEmuLanguage"

    /** The language the Steam emulator should report to the game: the one the game really has. */
    fun emulatorLanguage(container: Container, fallback: String): String {
        // Stored as "picked>used": it applies only while the picked language is still the container's.
        val (picked, used) = container.getExtra(EXTRA_EMU_LANGUAGE).lowercase(Locale.ROOT).split('>')
            .takeIf { it.size == 2 } ?: return fallback
        if (picked != fallback.lowercase(Locale.ROOT)) return fallback
        return used.takeIf { it.isNotEmpty() && it.all { c -> c in 'a'..'z' } } ?: fallback
    }

    /** Set by [applyBeforeLaunch] when the picked language isn't in the game: (picked, used instead), once. */
    @Volatile
    var lastFallback: Pair<String, String>? = null
        private set

    private const val EXTRA_FALLBACK_SHOWN = "ignyxLanguageFallbackShown"

    /**
     * The language the game itself can show: the container language when the game has it; when the
     * game surely doesn't (its store list is known and has neither it nor a depot for it), the app's
     * (phone's) language when the game has that, else English. Unknown lists keep the container language.
     */
    private fun effectiveLanguage(container: Container, steamAppId: Int, isOffline: Boolean): String {
        val chosen = container.language.lowercase(Locale.ROOT)
        if (chosen == ENGLISH) return chosen
        val appInfo = SteamService.getAppInfoOf(steamAppId) ?: return chosen
        val depotLanguages = baseLanguageDepots(appInfo.depots.values).mapTo(mutableSetOf()) { it.language }
        if (chosen in depotLanguages) return chosen
        val store = storeLanguages(container, steamAppId, isOffline) ?: return chosen
        if (chosen in store) return chosen
        val app = phoneLanguage()?.lowercase(Locale.ROOT)
        if (app != null && app != chosen && (app in store || app in depotLanguages)) return app
        otherPhoneLanguage(chosen, store, depotLanguages)?.takeIf { languageFilesReady(steamAppId, it) }?.let { return it }
        if (ENGLISH in store || store.isEmpty()) return ENGLISH
        return storeOrder(container).firstOrNull { it in store } ?: ENGLISH
    }

    /**
     * Games that keep their own language in a settings file of the player's profile and stop asking
     * Steam once that file exists (Mafia II: Definitive Edition writes `<Language>english</Language>`
     * on its first start). Data, matched by the game's executable, so it works for every owner.
     * [dir] is under the Windows user folder; every sub-folder of it (one per Steam user) is looked at.
     */
    internal data class LanguageFile(
        val exeNames: Set<String>,
        val dir: String,
        val fileName: String,
        val tag: String,
        /** Steam language name -> the value the game writes in its file; only these are ever written. */
        val values: Map<String, String>,
    )

    internal val LANGUAGE_FILES = listOf(
        LanguageFile(
            exeNames = setOf("mafia ii definitive edition.exe"),
            dir = "Documents/My Games/Mafia II Definitive Edition/Data/profiles",
            fileName = "settings.xml",
            tag = "Language",
            // The languages the game has with full voice-over, written the way the game writes them.
            values = listOf("english", "russian", "german", "french", "italian", "spanish", "czech").associateWith { it },
        ),
    )

    /** Language this app last wrote into the game's own file, so a later pick in the game is respected. */
    private const val EXTRA_FILE_WRITTEN = "ignyxLanguageFileWritten"
    private const val FILE_BACKUP_SUFFIX = ".ignyx-orig"
    private const val MAX_LANGUAGE_FILE_BYTES = 256L * 1024

    /**
     * Puts the container language into the game's own language setting, only where that setting still
     * holds English (the value the game writes first) or the value this app wrote last time. A language
     * the player picked inside the game is never overwritten. Only the one value changes; the file keeps
     * its encoding and everything else; the original is kept beside it once as `.ignyx-orig`. Saves are
     * separate files and are never touched.
     */
    private fun syncGameLanguageFiles(container: Container, steamAppId: Int, language: String) {
        val target = language.lowercase(Locale.ROOT)
        if (!target.all { it in 'a'..'z' } || target.isEmpty()) return
        val gameDir = File(SteamService.getAppDirPath(steamAppId))
        if (!gameDir.isDirectory) return
        val rootDir = container.rootDir?.canonicalFile ?: return
        // Not canonical: the user's Documents folder may be a link, and the file is reached through it.
        val user = File(rootDir, ".wine/drive_c/users/${com.winlator.xenvironment.ImageFs.USER}")
        val lastWritten = container.getExtra(EXTRA_FILE_WRITTEN).lowercase(Locale.ROOT)
        var wrote = false
        for (entry in LANGUAGE_FILES) {
            if (!hasExe(gameDir, entry.exeNames)) continue
            val value = entry.values[target] ?: continue
            val base = File(user, entry.dir)
            if (!base.isDirectory) continue
            val profiles = base.listFiles()?.filter { it.isDirectory && !isLink(it) }.orEmpty()
            for (profile in profiles.take(16)) {
                val file = File(profile, entry.fileName)
                if (!file.isFile || isLink(file) || file.length() > MAX_LANGUAGE_FILE_BYTES) continue
                val bytes = file.readBytes()
                val charset = charsetOf(bytes)
                val text = String(bytes, charset)
                val rx = Regex("(<${entry.tag}>)\\s*([A-Za-z_]{2,20})\\s*(</${entry.tag}>)")
                val m = rx.find(text) ?: continue
                val current = m.groupValues[2].lowercase(Locale.ROOT)
                if (current == value.lowercase(Locale.ROOT)) continue
                // Before the app ever wrote this file, English is what the game wrote by itself. After that, only
                // the app's own last value is replaced: anything else (English included) is the player's pick.
                val untouched = if (lastWritten.isEmpty()) current == ENGLISH else current == lastWritten
                if (!untouched) {
                    IgnyxTimeline.mark("game language file: kept the player's ${m.groupValues[2]} in ${entry.fileName}")
                    continue
                }
                val backup = File(file.path + FILE_BACKUP_SUFFIX)
                if (!backup.exists()) file.copyTo(backup)
                val newText = text.replaceRange(m.range, m.groupValues[1] + value + m.groupValues[3])
                val tmp = File(file.path + ".ignyx-tmp")
                tmp.writeBytes(encodeLike(bytes, newText, charset))
                if (!tmp.renameTo(file)) {
                    tmp.delete()
                    continue
                }
                wrote = true
                IgnyxTimeline.mark("game language file: ${entry.fileName} ${m.groupValues[2]} -> $value")
            }
        }
        if (wrote && lastWritten != target) {
            container.putExtra(EXTRA_FILE_WRITTEN, target)
            container.saveData()
        }
    }

    private fun isLink(f: File): Boolean = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(true)

    private fun hasExe(gameDir: File, names: Set<String>): Boolean {
        fun walk(dir: File, depth: Int): Boolean {
            val children = dir.listFiles() ?: return false
            for (c in children) {
                if (c.isFile && c.name.lowercase(Locale.ROOT) in names) return true
            }
            if (depth <= 0) return false
            return children.any { it.isDirectory && !isLink(it) && walk(it, depth - 1) }
        }
        return walk(gameDir, 2)
    }

    private fun charsetOf(bytes: ByteArray): java.nio.charset.Charset = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8
        // No BOM: read byte for byte, so any non-UTF-8 text (an old code page) is written back unchanged.
        else -> Charsets.ISO_8859_1
    }

    /** Writes [text] back with the same charset (a BOM, if any, stays as it was: it is part of the text). */
    private fun encodeLike(original: ByteArray, text: String, charset: java.nio.charset.Charset): ByteArray =
        text.toByteArray(charset)

    private fun decide(container: Container, steamAppId: Int, isOffline: Boolean): String? {
        if (isPlayerChoice(container)) return null
        val current = container.language.lowercase(Locale.ROOT)
        val wanted = wantedLanguage() ?: return null
        // Nothing to decide: no store request, no work at this launch.
        if (wanted == current) return null
        val appInfo = SteamService.getAppInfoOf(steamAppId) ?: return null
        val langDepots = baseLanguageDepots(appInfo.depots.values)
        val depotLanguages = langDepots.mapTo(mutableSetOf()) { it.language }
        val store = if (wanted == ENGLISH || wanted in depotLanguages) null else storeLanguages(container, steamAppId, isOffline)
        val supported: Boolean? = when {
            wanted == ENGLISH -> true
            store != null -> wanted in store || wanted in depotLanguages
            wanted in depotLanguages -> true
            else -> null // not known yet (offline, store not read): nothing changes, asked again next start
        }
        val target = when (supported) {
            true -> wanted
            false -> store?.let { otherPhoneLanguage(wanted, it, depotLanguages) } ?: ENGLISH
            null -> return null
        }
        if (target == current) return null
        // Files of the target language must be there (or come with the first download).
        val depotsOfTarget = langDepots.filter { it.language == target }.map { it.depotId }
        if (depotsOfTarget.isNotEmpty()) {
            val installed = runCatching {
                DepotManifestFiles.installedManifests(SteamService.getAppDirPath(steamAppId)).keys
            }.getOrDefault(emptySet())
            val gameInstalled = installed.isNotEmpty() || SteamService.isAppInstalled(steamAppId)
            val ready = if (gameInstalled) depotsOfTarget.any { it in installed } else licensedFor(steamAppId, target)
            if (!ready) {
                IgnyxTimeline.mark("game language: $target is not downloaded for this game, keeping $current")
                return null
            }
        }
        // A target without a depot of its own is in the game's shared files (the store lists it). But when
        // the current language has its own depot installed, switching away would make later updates drop
        // that depot (mixed builds, missing files): keep the current language then.
        if (depotsOfTarget.isEmpty()) {
            val currentDepots = langDepots.filter { it.language == current }.map { it.depotId }
            if (currentDepots.isNotEmpty()) {
                val installed = runCatching {
                    DepotManifestFiles.installedManifests(SteamService.getAppDirPath(steamAppId)).keys
                }.getOrDefault(emptySet())
                if (currentDepots.any { it in installed }) {
                    IgnyxTimeline.mark("game language: $current has its own installed files, keeping it")
                    return null
                }
            }
        }
        return target
    }

    private fun baseLanguageDepots(depots: Collection<app.gamenative.data.DepotInfo>) = depots.filter {
        it.dlcAppId == SteamService.INVALID_APP_ID && it.language.isNotEmpty() && it.isWindowsCompatible &&
            (it.manifests.isNotEmpty() || it.sharedInstall)
    }

    private fun licensedFor(steamAppId: Int, language: String): Boolean {
        val appInfo = SteamService.getAppInfoOf(steamAppId) ?: return false
        val licensed = SteamService.getLicensedDepotIds(steamAppId)
        return baseLanguageDepots(appInfo.depots.values).any {
            it.language == language && (licensed == null || it.systemDefined || it.depotId in licensed)
        }
    }

    /** True when [language] has no files of its own, or some of them are installed for [steamAppId]. */
    private fun languageFilesReady(steamAppId: Int, language: String): Boolean = runCatching {
        val appInfo = SteamService.getAppInfoOf(steamAppId) ?: return@runCatching false
        val own = baseLanguageDepots(appInfo.depots.values).filter { it.language == language }.map { it.depotId }
        if (own.isEmpty()) return@runCatching true
        val installed = DepotManifestFiles.installedManifests(SteamService.getAppDirPath(steamAppId)).keys
        own.any { it in installed }
    }.getOrDefault(false)

    /**
     * A language from the phone's own list of languages (Settings, Languages, in the player's order) that the
     * game has, other than [missing] and English, for a game without [missing]. Null when the player listed none
     * the game has; English is the caller's last choice then, as before.
     */
    private fun otherPhoneLanguage(missing: String, store: Set<String>, depotLanguages: Set<String>): String? = runCatching {
        // The system list, not the app's own language setting.
        val list = android.content.res.Resources.getSystem().configuration.locales
        (0 until list.size()).asSequence()
            .mapNotNull { app.gamenative.html5.host.WebViewLocaleResolver.bcp47ToGoldberg(list[it].toLanguageTag()) }
            .firstOrNull { it != missing && it != ENGLISH && (it in store || it in depotLanguages) }
    }.getOrNull()

    /** The kept store list in the store's own order (its first language is the game's main one). */
    private fun storeOrder(container: Container): List<String> =
        container.getExtra(EXTRA_STORE).split(',').map { it.trim() }.filter { it.isNotEmpty() && it != STORE_NONE }

    /** The game's store language list, read once and kept in the container. Null when unknown. */
    private fun storeLanguages(container: Container, steamAppId: Int, isOffline: Boolean): Set<String>? {
        val kept = container.getExtra(EXTRA_STORE)
        if (kept == STORE_NONE) return null
        if (kept.isNotBlank()) return kept.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (isOffline) return null
        // A failed read is tried again after a day, so an unreachable store never slows every launch.
        val failedAt = container.getExtra(EXTRA_STORE_FAILED).toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()
        if (failedAt in 1..now && now - failedAt < STORE_RETRY_MS) return null
        val fetched = fetchStoreLanguages(steamAppId)
        if (fetched == null) {
            container.putExtra(EXTRA_STORE_FAILED, now.toString())
            container.saveData()
            return null
        }
        container.putExtra(EXTRA_STORE, if (fetched.isEmpty()) STORE_NONE else fetched.joinToString(","))
        container.saveData()
        return fetched.takeIf { it.isNotEmpty() }
    }

    /** Store list of [steamAppId] (empty when the store has none), null on a network error. */
    private fun fetchStoreLanguages(steamAppId: Int): Set<String>? = runCatching {
        val client = Net.http.newBuilder().callTimeout(4, TimeUnit.SECONDS).build()
        val request = Request.Builder()
            .url("https://store.steampowered.com/api/appdetails?appids=$steamAppId&l=english&filters=basic")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val body = response.body?.string() ?: return@runCatching null
            val entry = JSONObject(body).optJSONObject(steamAppId.toString()) ?: return@runCatching emptySet<String>()
            if (!entry.optBoolean("success", false)) return@runCatching emptySet<String>()
            parseStoreLanguages(entry.optJSONObject("data")?.optString("supported_languages").orEmpty())
        }
    }.onFailure { Timber.w(it, "store language list for %d not read", steamAppId) }.getOrNull()

    /** "English<strong>*</strong>, Spanish - Spain, Russian<br>..." -> Steam language names. */
    internal fun parseStoreLanguages(html: String): Set<String> {
        if (html.isBlank()) return emptySet()
        val text = html
            .replace(Regex("(?i)<br\\s*/?>.*$", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<[^>]*>"), "")
            .replace("*", "")
        return text.split(',', '\n').mapNotNull { storeNameToSteam(it.trim()) }.toSet()
    }

    internal fun storeNameToSteam(name: String): String? {
        val n = name.lowercase(Locale.ROOT).trim()
        if (n.isEmpty()) return null
        return when (n) {
            "spanish - spain", "spanish" -> "spanish"
            "spanish - latin america" -> "latam"
            "portuguese - brazil" -> "brazilian"
            "portuguese - portugal", "portuguese" -> "portuguese"
            "simplified chinese" -> "schinese"
            "traditional chinese" -> "tchinese"
            "korean" -> "koreana"
            else -> n.substringBefore(' ').takeIf { it.all { c -> c in 'a'..'z' } && it.isNotEmpty() }
        }
    }

    /**
     * Steam's client keeps its language in HKCU\Software\Valve\Steam "Language", and some games (and
     * launchers) read it instead of asking Steam. The emulator mode has no Steam client to write it, so
     * it is written here to match the game language: only when it isn't English or the value already
     * exists, so containers in English stay exactly as they were. Not with Valve's own client (it
     * writes the value itself).
     */
    private fun syncSteamRegistryLanguage(container: Container, effective: String) {
        if (container.isLaunchRealSteam || container.isLaunchBionicSteam) return
        runCatching {
            val userReg = File(container.rootDir, ".wine/user.reg")
            if (!userReg.isFile) return
            val language = effective.lowercase(Locale.ROOT)
            WineRegistryEditor(userReg).use { editor ->
                val existing = editor.getStringValue(STEAM_KEY, "Language")
                if (existing == language || (existing == null && language == ENGLISH)) return@use
                editor.setCreateKeyIfNotExist(true)
                editor.setStringValue(STEAM_KEY, "Language", language)
            }
        }.onFailure { Timber.w(it, "Steam language registry value not written") }
    }

    /** Language name in the app's language ("русский" for "russian"), for the settings list. */
    fun displayName(steamLanguage: String, inLocale: Locale = Locale.getDefault()): String? {
        val tag = when (steamLanguage.lowercase(Locale.ROOT)) {
            "arabic" -> "ar"; "bulgarian" -> "bg"; "schinese" -> "zh-Hans"; "tchinese" -> "zh-Hant"
            "czech" -> "cs"; "danish" -> "da"; "dutch" -> "nl"; "english" -> "en"; "finnish" -> "fi"
            "french" -> "fr"; "german" -> "de"; "greek" -> "el"; "hungarian" -> "hu"; "italian" -> "it"
            "japanese" -> "ja"; "koreana" -> "ko"; "norwegian" -> "nb"; "polish" -> "pl"
            "portuguese" -> "pt-PT"; "brazilian" -> "pt-BR"; "romanian" -> "ro"; "russian" -> "ru"
            "spanish" -> "es-ES"; "latam" -> "es-419"; "swedish" -> "sv"; "thai" -> "th"
            "turkish" -> "tr"; "ukrainian" -> "uk"; "vietnamese" -> "vi"
            else -> return null
        }
        val name = Locale.forLanguageTag(tag).getDisplayName(inLocale)
        if (name.isBlank() || name.equals(tag, ignoreCase = true)) return null
        return name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(inLocale) else it.toString() }
    }
}
