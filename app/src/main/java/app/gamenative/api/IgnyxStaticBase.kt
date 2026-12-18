package app.gamenative.api

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play: ready Mali settings that we check and publish ourselves, read-only, as one file in the
 * app's own GitHub branch. Works with no server and no account; the app reads it by itself.
 *
 * Safety:
 * - One fixed https address on GitHub; nothing in the file can point the app elsewhere.
 * - Size limit, format version, at most [MAX_ENTRIES] entries.
 * - Each config passes the same allowlist as shared configs (data only: no programs, paths or loader
 *   variables) and must be a complete container config, or the entry is skipped.
 * - Any failure keeps the last good copy, or nothing: the app then keeps its own defaults.
 */
object IgnyxStaticBase {
    private const val TAG = "IgnyxStaticBase"
    const val URL = "https://raw.githubusercontent.com/Yompix/yompix.github.io/ignyx-play/yompix/configs/mali.json"
    private const val MAX_BYTES = 256 * 1024L
    private const val MAX_ENTRIES = 500
    private const val REFRESH_MS = 6 * 60 * 60 * 1000L
    private const val FAIL_RETRY_MS = 10 * 60 * 1000L
    private const val PREFS = "ignyx_static_base"

    private val GPU_EXACT = Regex("^arm:[a-z]\\d{1,4}$")
    private val GPU_FAMILY = Regex("^arm:[a-z]\\d_{0,3}$")

    private lateinit var appContext: Context
    private val prefs: SharedPreferences? get() =
        if (::appContext.isInitialized) appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) else null

    @Volatile private var lastFailAt = 0L
    @Volatile private var parsed: Pair<String, List<Entry>>? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal data class Entry(
        val gameNorm: String,
        val gpu: String,
        val store: String,
        val config: JSONObject,
    )

    /**
     * A best-config answer in the same shape as the server's, or null when the file has nothing for
     * this game on this Mali chip. Call off the main thread.
     */
    fun bestConfigJson(gameName: String, gpuName: String, gameStore: String): JSONObject? {
        val entries = entries() ?: return null
        val name = norm(gameName)
        if (name.isEmpty()) return null
        val exact = canonicalCommunityGpu(gpuName).takeIf { GPU_EXACT.matches(it) } ?: return null
        val family = communityMaliFamily(gpuName) ?: return null
        val store = normalizeCommunityGameStore(gameStore)
        val forGame = entries.filter { it.gameNorm == name && (it.store.isEmpty() || it.store == store) }
        val (entry, matchType) = forGame.firstOrNull { it.gpu == exact }?.let { it to "exact_gpu_match" }
            ?: forGame.firstOrNull { it.gpu == family }?.let { it to "gpu_family_match" }
            ?: return null
        val label = "Mali-" + entry.gpu.removePrefix("arm:").replace("_", "x").uppercase(Locale.ENGLISH)
        return JSONObject()
            .put("bestConfig", JSONObject(entry.config.toString()))
            .put("matchType", matchType)
            .put("matchedGpu", label)
            .put("matchedDeviceId", JSONObject.NULL)
            .put("matchedStore", entry.store.ifEmpty { store })
    }

    /** True when a valid copy of the file is at hand (cached or fresh). */
    fun hasFile(): Boolean = entries() != null

    /** Downloads the file in the background so a game launch can use the cached copy. */
    fun prefetch() {
        entries()
    }

    /** Own short timeouts: this file must never hold up a game start for long. */
    private val http by lazy {
        IgnyxCloud.http.newBuilder()
            .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun entries(): List<Entry>? {
        val text = fileText() ?: return null
        parsed?.let { (src, list) -> if (src == text) return list }
        val list = parse(text) ?: return null
        parsed = text to list
        return list
    }

    /** The file, refreshed now and then; the last good copy when GitHub can't be reached. */
    private fun fileText(): String? {
        val p = prefs ?: return null
        val cached = p.getString("text", null)
        val age = System.currentTimeMillis() - p.getLong("at", 0L)
        if (cached != null && age in 0..REFRESH_MS) return cached
        if (System.currentTimeMillis() - lastFailAt < FAIL_RETRY_MS) return cached
        return try {
            val request = Request.Builder().url(URL).get().build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    lastFailAt = System.currentTimeMillis()
                    return cached
                }
                val body = response.body ?: return cached
                if (body.contentLength() > MAX_BYTES) {
                    lastFailAt = System.currentTimeMillis()
                    return cached
                }
                val source = body.source()
                source.request(MAX_BYTES + 1)
                if (source.buffer.size > MAX_BYTES) {
                    Timber.tag(TAG).w("settings file is too big, ignored")
                    lastFailAt = System.currentTimeMillis()
                    return cached
                }
                val text = source.buffer.readUtf8()
                if (parse(text) == null) {
                    Timber.tag(TAG).w("settings file is not valid, keeping the last good copy")
                    lastFailAt = System.currentTimeMillis()
                    return cached
                }
                p.edit().putString("text", text).putLong("at", System.currentTimeMillis()).apply()
                text
            }
        } catch (e: Exception) {
            lastFailAt = System.currentTimeMillis()
            Timber.tag(TAG).d("settings file not reachable: ${e.message}")
            cached
        }
    }

    /** Null when the file as a whole is not ours to trust (wrong format); bad entries are skipped. */
    internal fun parse(text: String): List<Entry>? = try {
        val root = JSONObject(text)
        if (root.optInt("format", 0) != 1) {
            null
        } else {
            val configs = root.optJSONArray("configs") ?: JSONArray()
            if (configs.length() > MAX_ENTRIES) {
                null
            } else {
                (0 until configs.length()).mapNotNull { i -> parseEntry(configs.optJSONObject(i)) }
            }
        }
    } catch (e: Throwable) {
        null
    }

    private fun parseEntry(item: JSONObject?): Entry? {
        item ?: return null
        val name = norm(item.optString("game").take(200))
        if (name.isEmpty()) return null
        val gpu = item.optString("gpu").trim().lowercase(Locale.ENGLISH)
        if (!GPU_EXACT.matches(gpu) && !GPU_FAMILY.matches(gpu)) return null
        val store = item.optString("store").trim().let { if (it.isEmpty()) "" else normalizeCommunityGameStore(it) }
        val raw = item.optJSONObject("config") ?: return null
        val clean = runCatching {
            sanitizeCommunityConfig(Json.parseToJsonElement(raw.toString()).jsonObject)
        }.getOrNull() ?: return null
        if (!isValidCommunityConfig(clean)) return null
        return Entry(name, gpu, store, JSONObject(clean.toString()))
    }

    private fun norm(value: String): String =
        value.lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]+"), "")
}
