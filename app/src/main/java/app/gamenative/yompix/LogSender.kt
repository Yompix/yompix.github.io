package app.gamenative.yompix

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.gamenative.BuildConfig
import app.gamenative.PrefManager
import app.gamenative.ui.util.SnackbarManager
import app.gamenative.utils.DiagnosticsLog
import app.gamenative.utils.Net
import com.winlator.container.Container
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber

/**
 * Ignyx Play: после короткого запуска (похоже на вылет) сам собирает журнал Wine/DXVK/обёртки Vulkan,
 * убирает личное (имя Steam, номер аккаунта, почты, токены) и отправляет текст на paste.rs
 * (запасной dpaste.com). Код вида paste.rs/Ab3 копируется в буфер, чтобы вставить его в чат.
 * Сохранения, игру и вход в Steam не трогает: только читает свои журналы.
 */
object LogSender {
    /** Дольше этого считаем, что игра шла, и ничего не отправляем. */
    private const val CRASH_WINDOW_MS = 4 * 60_000L
    private const val PASTE_MAX = 900_000
    private const val DPASTE_MAX = 240_000

    @Volatile private var startedAt = 0L
    @Volatile private var logFile: File? = null
    @Volatile private var appId: String = ""

    /** Set when the player leaves a game stuck on a black screen: that log goes out however long it ran. */
    @Volatile var forceNextSend = false

    /** The log of the latest run, read on the phone by the crash helper. */
    fun currentLog(forAppId: String): File? = logFile.takeIf { appId == forAppId }

    fun markStart(log: File?, id: String) {
        startedAt = System.currentTimeMillis()
        forceNextSend = false
        logFile = log
        appId = id
    }

    fun afterExit(context: Context?, container: Container, reason: String, frames: Long?) {
        val ctx = context?.applicationContext ?: return
        val started = startedAt
        if (started == 0L) return
        startedAt = 0L
        val ranMs = System.currentTimeMillis() - started
        val forced = forceNextSend
        forceNextSend = false
        if (ranMs > CRASH_WINDOW_MS && !forced) return
        val log = logFile
        val id = appId
        val containerJson = runCatching { container.containerJson }.getOrNull()
        CoroutineScope(Dispatchers.IO).launch {
            delay(1500) // Wine дописывает журнал после выхода
            runCatching {
                val report = redact(buildReport(ctx, id, reason, ranMs, frames, log, containerJson))
                val code = upload(report)
                if (code != null) {
                    ctx.getSharedPreferences("ignyxplay", Context.MODE_PRIVATE).edit().putString("last_code", code).apply()
                    main {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Ignyx Play", code))
                        val msg = "Журнал отправлен: $code\nКод скопирован, вставь его в чат."
                        SnackbarManager.show(msg)
                    }
                } else {
                    val f = File(ctx.getExternalFilesDir(null), "ignyx_report.txt")
                    f.writeText(report)
                    main {
                        val msg = "Журнал не отправился: нет интернета? Он сохранён, отправлю при следующем вылете."
                        SnackbarManager.show(msg)
                    }
                }
            }.onFailure { Timber.w(it, "Ignyx log send failed") }
        }
    }

    private fun main(block: () -> Unit) = Handler(Looper.getMainLooper()).post { runCatching(block) }

    private fun buildReport(ctx: Context, id: String, reason: String, ranMs: Long, frames: Long?, log: File?, containerJson: String?): String {
        val sb = StringBuilder()
        val utc = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        sb.append("=== Ignyx Play ").append(BuildConfig.VERSION_NAME).append(" ===\n")
        sb.append("time_utc: ").append(utc.format(Date())).append('\n')
        sb.append("game: ").append(id).append('\n')
        sb.append("exit_reason: ").append(reason).append('\n')
        sb.append("ran_sec: ").append(ranMs / 1000).append('\n')
        sb.append("frames: ").append(frames ?: -1).append('\n')
        sb.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("android: ").append(Build.VERSION.RELEASE).append(" (sdk ").append(Build.VERSION.SDK_INT).append(")\n")
        if (Build.VERSION.SDK_INT >= 31) sb.append("soc: ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL).append('\n')
        sb.append("hardware: ").append(Build.HARDWARE).append(" board: ").append(Build.BOARD).append('\n')
        val old = File(ctx.getExternalFilesDir(null), "ignyx_report.txt")
        if (old.exists() && old.length() > 0) {
            sb.append("\n=== previous unsent report (short) ===\n").append(old.readText().take(20_000)).append('\n')
            old.delete()
        }
        sb.append("\n=== container ===\n").append(containerJson ?: "(none)").append('\n')
        val diag = runCatching { DiagnosticsLog.file(ctx, id) }.getOrNull()
        sb.append("\n=== vulkan wrapper diag ===\n")
        if (diag != null && diag.exists()) sb.append(diag.readText().take(200_000)) else sb.append("(none)")
        sb.append("\n\n=== wine / dxvk log ===\n")
        if (log != null && log.exists()) {
            val lines = log.readLines()
            val head = lines.take(400)
            val tail = if (lines.size > 400) lines.takeLast(minOf(4000, lines.size - 400)) else emptyList()
            head.forEach { sb.append(it.take(500)).append('\n') }
            if (lines.size > 400 + tail.size) sb.append("... ").append(lines.size - 400 - tail.size).append(" lines skipped ...\n")
            tail.forEach { sb.append(it.take(500)).append('\n') }
        } else sb.append("(no log file)\n")
        sb.append("\n=== app logcat (own process, last lines) ===\n")
        runCatching {
            val p = ProcessBuilder("logcat", "-d", "-t", "1200", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(5, TimeUnit.SECONDS)
            sb.append(out.takeLast(150_000))
        }.onFailure { sb.append("(logcat unavailable)\n") }
        return sb.toString()
    }

    /** Убирает личное: имя аккаунта Steam, его номер, почты, токены и пароли. */
    internal fun redact(text: String): String {
        var t = text
        val user = runCatching { PrefManager.username }.getOrDefault("")
        if (user.length >= 3) t = t.replace(user, "<steam_user>", ignoreCase = true)
        val sid = runCatching { PrefManager.steamUserSteamId64 }.getOrDefault(0L)
        if (sid > 0) t = t.replace(sid.toString(), "<steam_id>")
        t = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}").replace(t, "<email>")
        t = Regex("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}(\\.[A-Za-z0-9_-]+)?").replace(t, "<token>")
        t = Regex("(?i)(token|ticket|password|passwd|secret|auth|cookie|session|refresh|apikey|api_key)([\"'\\s:=]{1,4})[A-Za-z0-9+/=_\\-.]{12,}")
            .replace(t) { m -> m.groupValues[1] + m.groupValues[2] + "<hidden>" }
        t = Regex("\\b7656119\\d{10}\\b").replace(t, "<steam_id>")
        return t
    }

    private fun upload(report: String): String? {
        val http = Net.http.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
        runCatching {
            val body = report.take(PASTE_MAX).toRequestBody("text/plain; charset=utf-8".toMediaType())
            http.newCall(Request.Builder().url("https://paste.rs/").post(body).build()).execute().use { r ->
                val url = r.body?.string()?.trim().orEmpty()
                if (r.isSuccessful && url.startsWith("https://paste.rs/")) return url.removePrefix("https://")
            }
        }.onFailure { Timber.w(it, "paste.rs failed") }
        runCatching {
            val form = FormBody.Builder()
                .add("content", report.take(DPASTE_MAX))
                .add("syntax", "text")
                .add("expiry_days", "7")
                .build()
            http.newCall(
                Request.Builder().url("https://dpaste.com/api/v2/").header("User-Agent", "IgnyxPlay").post(form).build(),
            ).execute().use { r ->
                val url = r.body?.string()?.trim().orEmpty()
                if (r.isSuccessful && url.startsWith("https://dpaste.com/")) return url.removePrefix("https://")
            }
        }.onFailure { Timber.w(it, "dpaste failed") }
        return null
    }
}
