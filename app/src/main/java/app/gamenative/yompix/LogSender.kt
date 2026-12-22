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

    private const val BIONIC_TRY_MIN_FRAMES = 300L
    private const val BIONIC_TRY_MIN_RUN_MS = 90_000L
    private val STEAM_ID3 = Regex("\\[[A-Za-z]:\\d:\\d+(:\\d+)?\\]")
    private val IPV4 = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b")
    private val IPV6 = Regex("(?i)\\b(?:[0-9a-f]{1,4}:){3,7}[0-9a-f]{1,4}\\b|\\b[0-9a-f]{1,4}::(?:[0-9a-f]{1,4}:)*[0-9a-f]{1,4}\\b")
    private val URL_QUERY = Regex("\\?[^\\s'\"]+")

    /** Leaves out Steam ids, IP addresses and link parameters from a line that goes into the shared log. */
    private fun scrub(line: String): String =
        line.replace(STEAM_ID3, "[id]").replace(IPV6, "[ip]").replace(IPV4, "[ip]").replace(URL_QUERY, "?[..]")

    @Volatile private var startedAt = 0L
    @Volatile private var logFile: File? = null
    @Volatile private var appId: String = ""

    /** Set when the player leaves a game stuck on a black screen: that log goes out however long it ran. */
    @Volatile var forceNextSend = false

    /** What the game's processes were doing when the black screen card came up (this run only). */
    @Volatile var stuckSnapshot: String = ""

    /** How Steam's preparing of the game's own executable went this launch (this run only). */
    @Volatile var cegNote: String = "not run"
    @Volatile var cegOutput: String = ""

    /** "1" after a run of this game that lasted longer than a crash would. */
    private const val EXTRA_RUN_OK = "ignyxLastRunOk"

    /**
     * Whether this launch should keep the Vulkan wrapper's detailed report (written every frame):
     * yes until the game has had one good run, and again after a short (crash-like) run.
     */
    fun wantsWrapperReport(container: Container): Boolean = runCatching {
        // Not tied to the detailed log switch: the per-frame lines say little once a game runs, and
        // writing them makes it stutter, so they stay off after a good run even with that switch on.
        container.getExtra(EXTRA_RUN_OK) != "1"
    }.getOrDefault(true)

    /** The log of the latest run, read on the phone by the crash helper. */
    fun currentLog(forAppId: String): File? = logFile.takeIf { appId == forAppId }
        ?.also { runCatching { GuestLogWriter.flush() } }

    fun markStart(log: File?, id: String) {
        startedAt = System.currentTimeMillis()
        IgnyxTimeline.mark("game screen opened")
        forceNextSend = false
        stuckSnapshot = ""
        cegNote = "not run"
        cegOutput = ""
        IgnyxLaunchNotice.reset()
        logFile = log
        appId = id
    }

    fun afterExit(context: Context?, container: Container, reason: String, frames: Long?) {
        IgnyxTimeline.mark("game ended: $reason, frames=${frames ?: -1}")
        IgnyxWatch.stop()
        IgnyxSteamNudge.stop()
        IgnyxLive.stop()
        val ctx = context?.applicationContext ?: return
        val started = startedAt
        if (started == 0L) return
        // Ignyx Play: the Android Steam client try for a per-account game counts as failed when the
        // game barely drew anything; the next launch then makes the last try (see PluviaMain).
        runCatching {
            if (container.isLaunchBionicSteam && container.getExtra("ignyxCegBionic") == "1") {
                val drawn = frames ?: 0L
                val ran = System.currentTimeMillis() - started
                // A quick quit says nothing either way; only a long run with almost nothing drawn is a failure.
                val mark = when {
                    drawn >= BIONIC_TRY_MIN_FRAMES -> "ok"
                    ran >= BIONIC_TRY_MIN_RUN_MS -> "failed"
                    else -> null
                }
                if (mark != null) {
                    container.putExtra("ignyxCegBionic", mark)
                    container.saveData()
                }
            }
        }
        startedAt = 0L
        val ranMs = System.currentTimeMillis() - started
        // A slow 64-bit game gets one try of the faster CPU mode, undone by itself if it crashes (IgnyxSpeedTry).
        // Run here, on the exit thread, before anything else saves the container: it only reads small values
        // (and the game exe's first bytes on the very first decision).
        IgnyxSpeedTry.afterRun(ctx, container, appId.ifEmpty { container.id }, reason, ranMs, frames)?.let { res ->
            main { SnackbarManager.show(ctx.getString(res)) }
        }
        IgnyxCodeCache.afterRun(container, reason, ranMs)
        // A run long enough not to look like a crash lets the next run of this game play without the
        // wrapper's per-frame report; a short one turns it back on for the next run.
        runCatching {
            val ok = if (ranMs > CRASH_WINDOW_MS) "1" else "0"
            if (container.getExtra(EXTRA_RUN_OK) != ok) {
                container.putExtra(EXTRA_RUN_OK, ok)
                container.saveData()
            }
        }
        // Ignyx Play: with the detailed log switch on, every launch's log goes out, however it ended.
        val live = runCatching { IgnyxLive.isOn(ctx) }.getOrDefault(false)
        val forced = forceNextSend || live || runCatching { PrefManager.ignyxDiagnostics }.getOrDefault(false)
        forceNextSend = false
        if (ranMs > CRASH_WINDOW_MS && !forced) return
        val log = logFile
        val id = appId
        val containerJson = runCatching { container.containerJson }.getOrNull()
        val stuck = stuckSnapshot
        stuckSnapshot = ""
        val ceg = cegNote
        val cegOut = cegOutput
        val rootDir = runCatching { container.rootDir }.getOrNull()
        CoroutineScope(Dispatchers.IO).launch {
            delay(1500) // Wine дописывает журнал после выхода
            // Every line the game printed is in the log file before the report reads it (off the UI thread).
            runCatching { GuestLogWriter.flush() }
            runCatching {
                val state = runCatching { ignyxState(container, id, ceg, cegOut) }.getOrElse { "(state unavailable)" }
                val report = redact(buildReport(ctx, id, reason, ranMs, frames, log, containerJson, state, stuck, rootDir, started))
                val code = upload(report)
                if (live) IgnyxLive.ended(ctx, code)
                // Ignyx Play: a copy goes to Downloads/IgnyxPlay too, so a log can be sent as a file when no
                // paste site answers (the redacted report: no account details in it).
                val savedFile = saveToDownloads(ctx, report)
                if (code != null) {
                    ctx.getSharedPreferences("ignyxplay", Context.MODE_PRIVATE).edit().putString("last_code", code).apply()
                    main {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Ignyx Play", code))
                        val msg = ctx.getString(app.gamenative.R.string.ignyx_log_sent, code)
                        SnackbarManager.show(msg)
                    }
                } else {
                    val f = File(ctx.getExternalFilesDir(null), "ignyx_report.txt")
                    f.writeText(report)
                    main {
                        val msg = ctx.getString(
                            if (savedFile) app.gamenative.R.string.ignyx_log_saved_file else app.gamenative.R.string.ignyx_log_not_sent,
                        )
                        SnackbarManager.show(msg)
                    }
                }
            }.onFailure { Timber.w(it, "Ignyx log send failed") }
        }
    }

    private val LIVE_SKIP = listOf("steamid", "token", "account", "password", "login", "connect=", "persona", "friend", "cookie", "ticket", "country", "cellid", "machine", "hostname", "proxy")

    /** The newest cleaned lines of Steam's own update, connection and console logs, for the live report. */
    internal fun liveSteamLines(rootDir: File?, sinceMs: Long): List<String> = runCatching {
        val logs = File(rootDir ?: return@runCatching emptyList<String>(), ".wine/drive_c/Program Files (x86)/Steam/logs")
        listOf("bootstrap_log.txt", "connection_log.txt", "console_log.txt", "custom_log.txt", "service_log.txt", "steamui.txt", "gameprocess_log.txt").flatMap { name ->
            val f = File(logs, name)
            if (!f.isFile || java.nio.file.Files.isSymbolicLink(f.toPath()) || f.lastModified() < sinceMs) return@flatMap emptyList<String>()
            val tail = java.io.RandomAccessFile(f, "r").use { raf ->
                val from = (raf.length() - 8_192L).coerceAtLeast(0L)
                raf.seek(from)
                val buf = ByteArray((raf.length() - from).toInt())
                raf.readFully(buf)
                String(buf, Charsets.UTF_8).lines().let { if (from > 0L) it.drop(1) else it }
            }
            tail.filter { l -> l.isNotBlank() && LIVE_SKIP.none { l.contains(it, ignoreCase = true) } }
                .takeLast(12).map { name.substringBefore('_') + ": " + cleanCegText(scrub(it)).trim().take(200) }
        }
    }.getOrDefault(emptyList())

    private fun main(block: () -> Unit) = Handler(Looper.getMainLooper()).post { runCatching(block) }

    private fun buildReport(
        ctx: Context,
        id: String,
        reason: String,
        ranMs: Long,
        frames: Long?,
        log: File?,
        containerJson: String?,
        state: String,
        stuck: String,
        rootDir: File?,
        startedAtMs: Long,
    ): String {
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
        sb.append("\n=== ignyx state ===\n").append(state).append('\n')
        sb.append("\n=== launch steps ===\n").append(IgnyxTimeline.text().lines().joinToString("\n") { scrub(it) }).append('\n')
        sb.append("\n=== steam client logs (last lines) ===\n").append(steamLogs(rootDir, startedAtMs)).append('\n')
        if (stuck.isNotEmpty()) sb.append("\n=== black screen: what the game was doing ===\n").append(stuck).append('\n')
        sb.append("\n=== game settings files changed this run ===\n").append(changedConfigFiles(rootDir, startedAtMs)).append('\n')
        sb.append("\n=== container ===\n").append(containerJson ?: "(none)").append('\n')
        val diag = runCatching { DiagnosticsLog.file(ctx, id) }.getOrNull()
        sb.append("\n=== vulkan wrapper diag ===\n")
        if (diag != null && diag.exists() && diag.lastModified() >= startedAtMs - 60_000L) {
            sb.append(diag.readText().take(200_000))
        } else {
            sb.append("(not written this run)")
        }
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
            val p = ProcessBuilder("logcat", "-d", "-t", "6000", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start()
            // logcat -d normally ends by itself; if it ever hangs, it is stopped so the report still goes out.
            val killer = Thread {
                try {
                    Thread.sleep(LOGCAT_MAX_MS)
                    p.destroy()
                } catch (ignored: InterruptedException) {
                }
            }.apply { isDaemon = true; start() }
            // Lines that repeat many times a second would push the useful ones out; they are counted instead.
            // Only the newest LOGCAT_KEEP chars are held, so memory stays small however long the lines are.
            var dropped = 0
            val kept = ArrayDeque<String>()
            var keptChars = 0
            try {
                runCatching {
                    p.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { raw ->
                            if (NOISY_LOGCAT.any { raw.contains(it) }) {
                                dropped++
                            } else {
                                val line = raw.take(LOGCAT_LINE_MAX)
                                kept.addLast(line)
                                keptChars += line.length + 1
                                while (keptChars > LOGCAT_KEEP && kept.size > 1) keptChars -= kept.removeFirst().length + 1
                            }
                        }
                    }
                }
                p.waitFor(2, TimeUnit.SECONDS)
            } finally {
                killer.interrupt()
                p.destroy()
            }
            if (dropped > 0) sb.append("(").append(dropped).append(" repeated lines left out)\n")
            kept.forEach { sb.append(it).append('\n') }
        }.onFailure { sb.append("(logcat unavailable)\n") }
        return sb.toString()
    }

    private val NOISY_LOGCAT = listOf("missing shm for slot", "QueueBuffer time out")
    private const val LOGCAT_MAX_MS = 10_000L
    private const val LOGCAT_LINE_MAX = 1_000
    private const val LOGCAT_KEEP = 150_000

    /**
     * Steam's helper output from the "prepare the game's executable" pass, made safe for a public
     * paste: lines that mention accounts, sign-in or keys are dropped (only counted), long hex or
     * base64 runs (sealed tokens, tickets) are hidden, and the player's own names and tokens are
     * replaced. redact() runs again on the whole report afterwards.
     */
    fun cleanCegText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val secrets = runCatching {
            listOf(PrefManager.username, PrefManager.steamUserName, PrefManager.refreshToken, PrefManager.accessToken)
        }.getOrDefault(emptyList()).filter { it.length >= 3 }
        var hidden = 0
        val sb = StringBuilder()
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (CEG_SENSITIVE.containsMatchIn(line) || secrets.any { line.contains(it, ignoreCase = true) }) {
                hidden++
                continue
            }
            val safe = CEG_LONG_B64.replace(CEG_LONG_HEX.replace(line, "<hidden>"), "<hidden>")
            sb.append(safe.take(300)).append('\n')
        }
        if (hidden > 0) sb.append("(").append(hidden).append(" lines with account or key details left out)\n")
        return sb.toString().takeLast(2000)
    }

    private val CEG_SENSITIVE = Regex(
        "(?i)(token|ticket|passw|secret|auth|cookie|session|refresh|account|login|logon|user|persona|" +
            "steamid|guard|credential|key|sign|email|@)",
    )
    private val CEG_LONG_HEX = Regex("[0-9A-Fa-f]{20,}")
    private val CEG_LONG_B64 = Regex("[A-Za-z0-9+/_=-]{32,}")

    /** Ignyx's own switches for this game, so a log shows how the game was started. */
    private fun ignyxState(container: Container, id: String, ceg: String, cegOut: String): String {
        val sb = StringBuilder()
        sb.append("safe_launch: ").append(app.gamenative.utils.IgnyxScreenFit.isSafeLaunch(container)).append('\n')
        sb.append("screen: ").append(container.screenSize).append(" (stored ").append(container.storedScreenSize).append(")\n")
        sb.append("fit_screen: ").append(PrefManager.ignyxFitScreen).append(", render_scale: ").append(PrefManager.ignyxRenderScale).append('\n')
        // Same order as the start command: the bridge wins when both switches are on.
        val mode = when {
            container.isLaunchBionicSteam -> "steam bridge"
            container.isLaunchHeadlessSteam -> "steam client (headless)"
            container.isLaunchRealSteam -> "steam client"
            else -> "steam emulator"
        }
        sb.append("steam_mode: ").append(mode)
            .append(if (container.getExtra("ignyxCegRealSteam").isNotEmpty()) " (switched by Ignyx for a per-account executable)" else "")
            .append('\n')
        sb.append("steam_prepare_pass: ").append(ceg).append('\n')
        // The app's own download state of the game, and what Steam's client is told is installed:
        // a game handed to Valve's client half-downloaded makes it update the same files.
        runCatching {
            val gid = app.gamenative.utils.ContainerUtils.extractGameIdFromContainerId(id)
            val dir = app.gamenative.service.SteamService.getAppDirPath(gid)
            val job = app.gamenative.service.SteamService.getAppDownloadInfo(gid)
            sb.append("game_download: complete=").append(app.gamenative.utils.MarkerUtils.hasMarker(dir, app.gamenative.enums.Marker.DOWNLOAD_COMPLETE_MARKER))
                .append(", in_progress_mark=").append(app.gamenative.utils.MarkerUtils.hasMarker(dir, app.gamenative.enums.Marker.DOWNLOAD_IN_PROGRESS_MARKER))
                .append(", active_job=").append(if (job == null) "none" else "%.1f%% %s".format(job.getProgress() * 100f, job.getCurrentStatusMessage().take(60)))
                .append('\n')
            val acf = File(container.rootDir, ".wine/drive_c/Program Files (x86)/Steam/steamapps/appmanifest_$gid.acf")
            if (acf.isFile && acf.length() < 64_000) {
                val t = acf.readText()
                val flags = Regex("\"StateFlags\"\\s+\"(\\d+)\"").find(t)?.groupValues?.get(1) ?: "?"
                val depots = Regex("\"(\\d{3,})\"\\s*\\{\\s*\"manifest\"").findAll(t).map { it.groupValues[1] }.toList()
                val lang = Regex("\"language\"\\s+\"([a-z]+)\"").find(t)?.groupValues?.get(1) ?: "?"
                sb.append("steam_appmanifest: state=").append(flags).append(", language=").append(lang)
                    .append(", installed_depots=").append(depots.joinToString(",")).append('\n')
            }
            // What Steam's own client says about this game (update state, errors), last lines only.
            val contentLog = File(container.rootDir, ".wine/drive_c/Program Files (x86)/Steam/logs/content_log.txt")
            if (contentLog.isFile) {
                val lines = java.io.RandomAccessFile(contentLog, "r").use { raf ->
                    val start = (raf.length() - 262_144L).coerceAtLeast(0L)
                    raf.seek(start)
                    val buf = ByteArray((raf.length() - start).toInt())
                    raf.readFully(buf)
                    String(buf, Charsets.UTF_8).lines()
                }.filter { it.contains("AppID $gid ") || it.contains("missing", ignoreCase = true) }.takeLast(20)
                if (lines.isNotEmpty()) {
                    sb.append("steam_content_log (this game, last lines):\n")
                    lines.forEach { sb.append("  ").append(scrub(it).take(220)).append('\n') }
                }
            }
        }
        if (cegOut.isNotBlank()) {
            // The end of the helper's output says why it stopped; Wine's own "fixme" noise is left out.
            val tail = cegOut.lines().filter { it.isNotBlank() && !it.contains("fixme:") && !it.contains(":trace:") }.takeLast(40)
            sb.append("steam_prepare_output (last lines):\n")
            tail.forEach { sb.append("  ").append(scrub(it).take(220)).append('\n') }
        }
        val fixes = app.gamenative.utils.IgnyxGameFixes.lastApplied
        sb.append("game_fixes: ").append(fixes.ifEmpty { "none" }).append('\n')
        if (app.gamenative.utils.ContainerUtils.extractGameSourceFromContainerId(id) == app.gamenative.data.GameSource.STEAM) runCatching {
            val steamId = app.gamenative.utils.ContainerUtils.extractGameIdFromContainerId(id)
            val dir = app.gamenative.service.SteamService.getAppDirPath(steamId)
            val prepared = app.gamenative.utils.MarkerUtils.hasMarker(dir, app.gamenative.enums.Marker.STEAM_CEG_WRAPPED)
            val needs = app.gamenative.utils.SteamUtils.hasCustomExecutables(steamId)
            sb.append("steam_exe_prepared: ").append(prepared).append(", needs_prepare: ").append(needs).append('\n')
            // Whether Steam wrote the game's own file during this launch (only size and time, never the file).
            val exeRel = app.gamenative.service.SteamService.getInstalledExe(steamId)
            val exe = if (exeRel.isNotBlank()) File(dir, exeRel.replace('\\', '/')) else null
            if (exe != null && exe.isFile) {
                val started = IgnyxLaunchNotice.launchStartedAt
                sb.append("game_exe: ").append(exe.name).append(", ").append(exe.length()).append(" bytes")
                    .append(", written this launch: ").append(started > 0L && exe.lastModified() >= started).append('\n')
            }
            sb.append("steam_tries: ").append(
                listOf(
                    "ignyxCegRealSteam", "ignyxCegWow", "ignyxCegX86", "ignyxCegBox64", "ignyxCegBionic", "ignyxCegNoSync",
                    IgnyxSteamX86.K_STATE, "ignyxX86Wine", "ignyxX86Launches", "ignyxX86Refusals",
                )
                    .filter { container.getExtra(it).isNotEmpty() }.joinToString(", ") { it + "=" + container.getExtra(it).take(30) }.ifEmpty { "none" },
            ).append('\n')
        }
        // What Steam's helper itself last wrote: its stage file and the result of preparing the game.
        runCatching {
            val steamDir = File(container.rootDir, ".wine/drive_c/Program Files (x86)/Steam")
            for (name in listOf("steamhost_status", "steamhost_ceg_result", "steamhost_ceg")) {
                val f = File(steamDir, name)
                if (!f.isFile || java.nio.file.Files.isSymbolicLink(f.toPath()) || f.length() > 4096) continue
                val text = cleanCegText(f.readText()).replace('\n', ' ').take(300)
                sb.append(name).append(": ").append(text.ifBlank { "(empty)" }).append('\n')
            }
            // When the helper gave up, the texts inside its own program around that word (and the
            // STEAMHOST_ settings it reads) say what it checked. Only the program's built-in texts.
            val result = runCatching { File(steamDir, "steamhost_ceg_result").readText().trim() }.getOrDefault("") +
                " " + runCatching { File(steamDir, "steamhost_status").readText().trim() }.getOrDefault("")
            val word = Regex("failed\\s+([A-Za-z_]+)").find(result)?.groupValues?.get(1)
            if (word != null) {
                // The texts stored right before and after the helper's own error message usually name
                // what it checks (settings, registry keys, files): the program's built-in texts only.
                helperNeighbours(steamDir, "client environment invalid").takeIf { it.isNotEmpty() }?.let { n ->
                    sb.append("steam_helper_neighbours (client environment invalid):\n")
                    n.forEach { sb.append("  ").append(it).append('\n') }
                }
                val hits = helperTexts(steamDir, word)
                if (hits.isNotEmpty()) {
                    sb.append("steam_helper_texts (").append(word).append("):\n")
                    hits.forEach { sb.append("  ").append(it).append('\n') }
                }
            }
        }
        // What Steam's Android client host wrote (Android Steam client mode only): the last lines,
        // without lines that carry account, id or sign-in details.
        if (container.isLaunchBionicSteam) runCatching {
            val f = File(IgnyxLaunchNotice.appContext?.cacheDir ?: return@runCatching, "sb_host.log")
            if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) {
                val skip = listOf("steamid", "token", "account", "password", "login", "connect=", "persona", "SB_", "friend")
                // The file grows across runs: only its last 64 KB are read.
                val tail = java.io.RandomAccessFile(f, "r").use { raf ->
                    val start = (raf.length() - 65_536L).coerceAtLeast(0L)
                    raf.seek(start)
                    val buf = ByteArray((raf.length() - start).toInt())
                    raf.readFully(buf)
                    String(buf, Charsets.UTF_8)
                }
                val lines = tail.lines().let { if (f.length() > 65_536L) it.drop(1) else it }.takeLast(400)
                    .filter { line -> skip.none { line.contains(it, ignoreCase = true) } }
                    .map { line -> scrub(line).take(200) }
                    .takeLast(60)
                val cleaned = cleanCegText(lines.joinToString("\n"))
                sb.append("steam_android_host:\n")
                cleaned.lineSequence().filter { it.isNotBlank() }.forEach { sb.append("  ").append(it).append('\n') }
            } else {
                sb.append("steam_android_host: no log\n")
            }
        }
        return sb.toString().trimEnd()
    }

    /**
     * The last lines of the Steam client's own logs in the game's Steam folder (connection, start-up,
     * errors), with account, id, sign-in and address details left out. They say why Steam stopped.
     */
    private fun steamLogs(rootDir: File?, sinceMs: Long): String = runCatching {
        val steamDir = File(rootDir ?: return@runCatching "(no container)", ".wine/drive_c/Program Files (x86)/Steam")
        val logs = File(steamDir, "logs")
        if (!logs.isDirectory && !steamDir.isDirectory) return@runCatching "(no Steam folder)"
        val skip = listOf("steamid", "token", "account", "password", "login", "connect=", "persona", "friend", "cookie", "ticket", "country", "cellid", "machine", "hostname", "proxy")
        val out = StringBuilder()
        // The helper's own logs (in the Steam folder) first: they say why it gave up.
        val files = listOf("steamhost.log", "steamhost_service.log").map { File(steamDir, it) } +
            listOf("bootstrap_log.txt", "connection_log.txt", "stderr.txt", "drm_log.txt", "content_log.txt", "appinfo_log.txt",
                // Why Steam's web view (steamwebhelper) did not come up: Steam's own console and the web view's logs.
                "console_log.txt", "custom_log.txt", "service_log.txt", "steamui.txt", "gameprocess_log.txt", "webhelper.txt", "webhelper_js.txt",
                "cef_log.txt", "steamui_html.txt").map { File(logs, it) }
        for (f in files) {
            val name = f.name
            if (!f.isFile || java.nio.file.Files.isSymbolicLink(f.toPath())) continue
            // A file Steam didn't touch during this launch only tells about an older one.
            if (sinceMs > 0L && f.lastModified() < sinceMs - 120_000L) continue
            val tail = java.io.RandomAccessFile(f, "r").use { raf ->
                val start = (raf.length() - 32_768L).coerceAtLeast(0L)
                raf.seek(start)
                val buf = ByteArray((raf.length() - start).toInt())
                raf.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
            val lines = tail.lines().let { if (f.length() > 32_768L) it.drop(1) else it }
                .filter { line -> line.isNotBlank() && skip.none { line.contains(it, ignoreCase = true) } }
                .map { scrub(it).take(220) }
                .takeLast(40)
            if (lines.isEmpty()) continue
            out.append("--- ").append(name).append('\n')
            // The helper's own "FATAL: ... not set / invalid" lines carry no values, only setting names,
            // so they are kept even where the general cleaning would hide a line naming the account.
            tail.lines().filter { l ->
                l.contains("FATAL") && (l.contains("not set") || l.contains("invalid")) && '=' !in l && !Regex("\\d{6,}").containsMatchIn(l)
            }.distinct().takeLast(5).forEach { out.append("  ").append(scrub(it).take(160)).append('\n') }
            cleanCegText(lines.joinToString("\n")).lineSequence().filter { it.isNotBlank() }.forEach { out.append("  ").append(it).append('\n') }
        }
        out.toString().ifEmpty { "(no Steam log lines)" }
    }.getOrElse { "(not read)" }

    /**
     * Printable texts (plain and UTF-16) built into the Steam helper programs in [steamDir] that
     * contain [word], "STEAMHOST_" or "environment". At most 60, each up to 160 characters.
     */
    private fun helperTexts(steamDir: File, word: String): List<String> = runCatching {
        val files = steamDir.listFiles { f ->
            f.isFile && f.name.lowercase(Locale.ROOT).let { it == "steam.exe" || (it.startsWith("steamhost") && it.endsWith(".exe")) } &&
                f.length() in 1..48_000_000L && !java.nio.file.Files.isSymbolicLink(f.toPath())
        }.orEmpty()
        val keys = listOf(word.lowercase(Locale.ROOT), "steamhost_", "environment", "gamenative", "/data/", "getenv")
        val out = LinkedHashSet<String>()
        for (f in files) {
            val bytes = f.readBytes()
            fun take(t: String) {
                if (t.length >= 6 && keys.any { t.lowercase(Locale.ROOT).contains(it) }) out.add(f.name + ": " + t.take(160))
            }
            val ascii = StringBuilder()
            for (b in bytes) {
                val c = b.toInt() and 0xff
                if (c in 0x20..0x7e) ascii.append(c.toChar()) else { if (ascii.length >= 6) take(ascii.toString()); ascii.setLength(0) }
                if (out.size >= 60) break
            }
            val wide = StringBuilder()
            var i = 0
            while (i + 1 < bytes.size && out.size < 60) {
                val c = (bytes[i].toInt() and 0xff) or ((bytes[i + 1].toInt() and 0xff) shl 8)
                if (c in 0x20..0x7e) wide.append(c.toChar()) else { if (wide.length >= 6) take(wide.toString()); wide.setLength(0) }
                i += 2
            }
        }
        out.toList().take(60)
    }.getOrDefault(emptyList())

    /** The 25 built-in texts on each side of [needle] in the Steam helper programs, in file order. */
    private fun helperNeighbours(steamDir: File, needle: String): List<String> = runCatching {
        val files = steamDir.listFiles { f ->
            f.isFile && f.name.lowercase(Locale.ROOT).let { it == "steam.exe" || (it.startsWith("steamhost") && it.endsWith(".exe")) } &&
                f.length() in 1..48_000_000L && !java.nio.file.Files.isSymbolicLink(f.toPath())
        }.orEmpty()
        val out = ArrayList<String>()
        for (f in files) {
            val bytes = f.readBytes()
            val texts = ArrayList<Pair<Int, String>>()
            val cur = StringBuilder()
            var start = 0
            for ((i, b) in bytes.withIndex()) {
                val c = b.toInt() and 0xff
                if (c in 0x20..0x7e) {
                    if (cur.isEmpty()) start = i
                    cur.append(c.toChar())
                } else {
                    if (cur.length >= 4) texts.add(start to cur.toString())
                    cur.setLength(0)
                }
            }
            val idx = texts.indexOfFirst { it.second.contains(needle, ignoreCase = true) }
            if (idx < 0) continue
            for (j in (idx - 25).coerceAtLeast(0)..(idx + 25).coerceAtMost(texts.size - 1)) {
                val (off, t) = texts[j]
                out.add(f.name + " @" + Integer.toHexString(off) + (if (j == idx) " >> " else "    ") + t.take(120))
            }
        }
        out
    }.getOrDefault(emptyList())

    private const val CONFIG_MAX_FILES = 15
    private const val CONFIG_MAX_BYTES = 4096L
    private const val CONFIG_SHOWN_CHARS = 600
    private val CONFIG_EXTENSIONS = setOf("cfg", "ini", "xml", "txt", "json")
    /** Folders never looked into: saves, profiles, store and account data, Wine's own caches. */
    private val SKIP_DIR_WORDS = listOf(
        "save", "profile", "steam", "goldberg", "account", "login", "user", "cloud", "auth", "token",
        "credential", "cookie", "session", "temp", "cache", "microsoft", "epic", "ubisoft", "origin", "ea games",
    )
    /** Files never shown, even when small and in a settings folder. */
    private val SKIP_FILE_WORDS = SKIP_DIR_WORDS + listOf("license", "licence", "key", "password", "secret", "id.txt", "name")
    /** Lines that could name the player or hold a secret are shown as hidden, the rest as written. */
    private val HIDE_LINE = Regex(
        "(?i)(name|user|login|account|mail|pass|token|auth|session|cookie|ticket|serial|key|nick|player|steam|secret|licen|credential|ip_?addr|address|[a-z]:\\\\|/storage/|/sdcard/|/data/)",
    )

    /**
     * Small settings files the game wrote in the player's folders during this run: name, size and
     * the start of the text. Save and profile folders are skipped; personal data is removed later.
     */
    private fun changedConfigFiles(rootDir: File?, sinceMs: Long): String = runCatching {
        val root = rootDir ?: return@runCatching "(none)"
        val user = File(root, ".wine/drive_c/users/${com.winlator.xenvironment.ImageFs.USER}")
        val since = sinceMs - 60_000L
        val out = StringBuilder()
        var shown = 0
        var walked = 0
        val dirs = listOf("AppData/Local", "AppData/Roaming", "Documents").map { File(user, it) }
        val queue = ArrayDeque<Pair<File, Int>>()
        val userCanon = user.canonicalFile
        dirs.filter {
            it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) &&
                it.canonicalFile.path.startsWith(userCanon.path + File.separator)
        }.forEach { queue.add(it to 0) }
        while (queue.isNotEmpty() && shown < CONFIG_MAX_FILES && walked < 6000) {
            val (dir, depth) = queue.removeFirst()
            for (f in dir.listFiles().orEmpty()) {
                if (++walked > 6000) break
                if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue
                val lower = f.name.lowercase(Locale.ROOT)
                if (f.isDirectory) {
                    if (depth < 5 && SKIP_DIR_WORDS.none { lower.contains(it) }) queue.add(f to depth + 1)
                    continue
                }
                if (f.lastModified() < since || f.extension.lowercase(Locale.ROOT) !in CONFIG_EXTENSIONS) continue
                if (f.length() > CONFIG_MAX_BYTES || lower.endsWith(".ignyx-tmp")) continue
                if (SKIP_FILE_WORDS.any { lower.contains(it) }) continue
                val rel = f.relativeTo(user).invariantSeparatorsPath
                val text = runCatching { f.readText(Charsets.ISO_8859_1) }.getOrDefault("")
                    .filter { it == '\n' || it == '\t' || it >= ' ' }.take(CONFIG_SHOWN_CHARS)
                    .lines().joinToString("\n") { line -> if (HIDE_LINE.containsMatchIn(line)) "<line hidden>" else line }
                out.append("-- ").append(rel).append(" (").append(f.length()).append(" bytes)\n").append(text).append('\n')
                if (++shown >= CONFIG_MAX_FILES) break
            }
        }
        out.toString().ifEmpty { "(none)" }
    }.getOrElse { "(not read)" }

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

    /** Writes [report] to Downloads/IgnyxPlay as a new text file (Android 10 and later). True when it was written. */
    private fun saveToDownloads(ctx: Context, report: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching false
        val name = "IgnyxPlay-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/IgnyxPlay")
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
        val ok = resolver.openOutputStream(uri)?.use { it.write(report.toByteArray(Charsets.UTF_8)); true } ?: false
        if (!ok) resolver.delete(uri, null, null)
        ok
    }.onFailure { Timber.w(it, "log not saved to Downloads") }.getOrDefault(false)

    /**
     * A report over a paste service's limit loses the middle of the Wine log, not its end: the last lines
     * before the game stopped are the ones that say why.
     */
    internal fun fitReport(report: String, max: Int): String {
        if (report.length <= max) return report
        val note = "\n... middle left out to fit ...\n"
        val wine = report.indexOf("=== wine / dxvk log ===")
        val logcat = report.indexOf("=== app logcat")
        // The part before the Wine log and the first lines of it stay, up to half of the room.
        val head = (if (wine in 0 until max / 2) wine + max / 10 else max / 2).coerceAtMost(max / 2)
        val room = max - head - 2 * note.length
        if (logcat <= head) return report.take(head) + note + report.takeLast(room)
        val app = minOf(report.length - logcat, room / 4)
        return report.take(head) + note + report.substring(maxOf(head, logcat - (room - app)), logcat) + note + report.takeLast(app)
    }

    private fun upload(report: String): String? {
        val http = Net.http.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
        runCatching {
            val body = fitReport(report, PASTE_MAX).toRequestBody("text/plain; charset=utf-8".toMediaType())
            http.newCall(Request.Builder().url("https://paste.rs/").post(body).build()).execute().use { r ->
                val url = r.body?.string()?.trim().orEmpty()
                if (r.isSuccessful && url.startsWith("https://paste.rs/")) return url.removePrefix("https://")
            }
        }.onFailure { Timber.w(it, "paste.rs failed") }
        runCatching {
            val form = FormBody.Builder()
                .add("content", fitReport(report, DPASTE_MAX))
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
