package app.gamenative.utils

import android.content.Context
import app.gamenative.api.IgnyxCloud
import app.gamenative.api.sanitizeCommunityConfig
import com.winlator.core.GPUInformation
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Play crash helper.
 *
 * After a short run it reads the game's own Wine/DXVK log on the phone and turns it into a short
 * signature from a fixed list (for example `vk_device_lost`). Only that word, the game's name and the
 * Mali chip name leave the phone. The Mali base answers with a setting that fixed the same crash for
 * other players on the same chip family. Applying it keeps the player's own settings for undo.
 */
object IgnyxCrashHelper {
    private const val EXTRA_LAST_CRASH = "ignyx_last_crash_sig"
    const val EXTRA_FIX_SIG = "ignyx_crash_fix_sig"
    private val SIG_RE = Regex("^[a-z0-9_]{3,40}$")

    data class Fix(val sig: String, val runId: Long, val helped: Int, val config: JsonObject)

    /** Ordered: the first rule that matches wins. Patterns are matched in lower case. */
    private val RULES: List<Pair<String, List<String>>> = listOf(
        "vk_device_lost" to listOf("vk_error_device_lost", "device lost"),
        "vk_out_of_memory" to listOf("vk_error_out_of_device_memory", "vk_error_out_of_host_memory", "out of video memory"),
        "vk_init_failed" to listOf("vk_error_initialization_failed", "vkcreatedevice failed", "vkcreateinstance failed", "failed to create vulkan"),
        "vk_missing_feature" to listOf("vk_error_feature_not_present", "vk_error_extension_not_present", "required feature not supported"),
        "dxvk_no_adapter" to listOf("no adapters found", "dxvk: no adapter", "d3d11createdevice: failed", "failed to create d3d11 device"),
        "d3d9_device_failed" to listOf("d3d9: failed to create device", "createdevice: failed", "d3d9device: failed"),
        "missing_dll" to listOf("err:module:import_dll", "err:module:load_dll", "library not found"),
        "steam_api_failed" to listOf("steamapi_init failed", "steam_api init failed", "steam must be running"),
        "out_of_memory" to listOf("out of memory", "std::bad_alloc", "cannot allocate memory"),
        "wine_page_fault" to listOf("page fault on", "unhandled exception", "unhandled page fault"),
        "box64_sigsegv" to listOf("sigsegv", "signal 11"),
        "sigill" to listOf("sigill", "illegal instruction"),
    )

    /** Signature of a short run from the last part of the log. Never contains anything personal. */
    fun signature(log: File?, frames: Long?): String {
        val text = runCatching {
            if (log != null && log.exists()) {
                // Only the end of the log: a long log must not be read whole into memory.
                java.io.RandomAccessFile(log, "r").use { f ->
                    val size = f.length()
                    val start = maxOf(0L, size - 512L * 1024L)
                    val bytes = ByteArray((size - start).toInt())
                    f.seek(start)
                    f.readFully(bytes)
                    String(bytes, Charsets.UTF_8).lines().takeLast(4000).joinToString("\n") { it.take(400) }.lowercase()
                }
            } else ""
        }.getOrDefault("")
        for ((sig, needles) in RULES) {
            if (needles.any { text.contains(it) }) return sig
        }
        return if (frames != null && frames <= 0L) "no_first_frame" else "early_exit"
    }

    /** Remembers the crash so that a later change of settings followed by a good run counts as its fix. */
    fun markCrash(context: Context, appId: String, sig: String) {
        if (!SIG_RE.matches(sig)) return
        runCatching {
            val container = ContainerUtils.getContainer(context, appId)
            container.putExtra(EXTRA_LAST_CRASH, sig)
            container.putExtra(EXTRA_FIX_SIG, "")
            container.saveData()
        }
    }

    /**
     * After a good long run that followed a change of settings, the last crash is taken as fixed by
     * the new settings. The feedback sends the signature only with a good mark (server checks too).
     */
    fun promoteAfterGoodRun(context: Context, appId: String) {
        runCatching {
            val container = ContainerUtils.getContainer(context, appId)
            val last = container.getExtra(EXTRA_LAST_CRASH, "")
            if (SIG_RE.matches(last)) {
                container.putExtra(EXTRA_FIX_SIG, last)
                container.putExtra(EXTRA_LAST_CRASH, "")
                container.saveData()
            }
        }
    }

    /** Asks the Mali base for a setting that fixed this crash for others. Null when there is none. */
    suspend fun lookup(context: Context, appId: String, sig: String): Fix? = withContext(Dispatchers.IO) {
        if (!SIG_RE.matches(sig)) return@withContext null
        try {
            val gameName = ContainerUtils.resolveGameName(appId).trim()
            if (gameName.isEmpty()) return@withContext null
            val gpu = runCatching { GPUInformation.getRenderer(context) }.getOrNull().orEmpty()
            if (!gpu.contains("mali", true) && !gpu.contains("immortalis", true)) return@withContext null
            val base = IgnyxCloud.endpoint("api/crash-help")?.toHttpUrlOrNull() ?: return@withContext null
            val url = base.newBuilder()
                .addQueryParameter("sig", sig)
                .addQueryParameter("gameName", gameName.take(200))
                .addQueryParameter("gpu", gpu.take(120))
                .build()
            IgnyxCloud.http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val len = r.body?.contentLength() ?: -1L
                if (len > 64 * 1024) return@withContext null
                val body = r.body?.string()?.takeIf { it.length <= 64 * 1024 } ?: return@withContext null
                val runs = JSONObject(body).optJSONArray("runs") ?: return@withContext null
                if (runs.length() == 0) return@withContext null
                val run = runs.getJSONObject(0)
                val raw = run.optJSONObject("configs") ?: return@withContext null
                val clean = sanitizeCommunityConfig(Json.parseToJsonElement(raw.toString()).jsonObject)
                if (clean.isEmpty()) return@withContext null
                Fix(sig = sig, runId = run.optLong("id"), helped = run.optInt("helped", 1).coerceAtLeast(1), config = clean)
            }
        } catch (e: Exception) {
            Timber.w(e, "Ignyx crash help lookup failed")
            null
        }
    }

    /** Applies the found setting after keeping the player's own one for «Вернуть мои прежние настройки». */
    suspend fun apply(context: Context, appId: String, fix: Fix): Boolean = withContext(Dispatchers.IO) {
        try {
            val parsed = BestConfigService.parseConfigToContainerData(
                context = context,
                configJson = fix.config,
                matchType = "gpu_family_match",
                applyKnownConfig = true,
                forceApply = true,
                preserveConfigValues = true,
            )
            if (parsed.isNullOrEmpty()) return@withContext false
            IgnyxConfigUndo.backup(context, appId)
            val container = ContainerUtils.getOrCreateContainer(context, appId)
            val updated = ContainerUtils.applyBestConfigMapToContainerData(ContainerUtils.toContainerData(container), parsed)
            ContainerUtils.applyToContainer(context, container, updated)
            SessionReport.markConfigApplied(container, "imported")
            // Counted as a fix only after a good long run with this setting (promoteAfterGoodRun).
            container.putExtra(EXTRA_LAST_CRASH, fix.sig)
            container.putExtra(EXTRA_FIX_SIG, "")
            container.putExtra("config_changed", "true")
            container.saveData()
            true
        } catch (e: Exception) {
            Timber.w(e, "Ignyx crash fix apply failed")
            false
        }
    }
}
