package app.gamenative.yompix

import android.content.Context
import app.gamenative.utils.Net
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber

/**
 * Ignyx Play: while the player has switched it on, what a launch is doing is sent once a minute to a
 * private channel on ntfy.sh, and the code of the full log at the end, so the developer sees it without
 * the player copying anything. Off by default. The channel's name is made at random on this phone when
 * the switch is turned on; it is not in the app or its source, so only someone the player gives it to
 * can read it. ntfy.sh keeps messages for about 12 hours. Everything sent goes through the same
 * cleaning as the log (no password, token, account name, Steam id or address).
 */
object IgnyxLive {
    private const val PREFS = "ignyxplay"
    private const val K_ON = "live_on"
    private const val K_CHANNEL = "live_channel"
    private const val EVERY_MS = 60_000L
    private const val FIRST_MS = 20_000L
    /** ntfy.sh takes 250 messages a day per phone; one launch uses at most this many. */
    private const val MAX_MESSAGES = 45
    /** ntfy.sh turns longer messages into file attachments. */
    private const val MAX_BYTES = 3800
    private val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
    @Volatile private var generation = 0
    /** Steps already sent, kept from the loading screen to the game screen. */
    @Volatile private var seen = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isOn(ctx: Context): Boolean = runCatching { prefs(ctx).getBoolean(K_ON, false) }.getOrDefault(false)

    /** Switches it on or off; returns the channel's code when on. Switching it on again keeps the code. */
    fun set(ctx: Context, on: Boolean): String? {
        val p = prefs(ctx)
        if (!on) {
            generation++
            p.edit().putBoolean(K_ON, false).apply()
            return null
        }
        val random = SecureRandom()
        val code = p.getString(K_CHANNEL, null)
            ?: ("ignyx-" + (1..20).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString(""))
        p.edit().putBoolean(K_ON, true).putString(K_CHANNEL, code).apply()
        return code
    }

    /** Called when Play is pressed and again when the game screen opens; [title] says which. */
    fun start(context: Context, title: String, rootDir: File?) {
        val gen = ++generation
        val ctx = context.applicationContext
        if (!isOn(ctx)) return
        val startedAt = System.currentTimeMillis()
        thread(name = "ignyx-live", isDaemon = true) {
            runCatching {
                send(ctx, "$title, Ignyx Play ${app.gamenative.BuildConfig.VERSION_NAME}")
                var lastSteam = emptySet<String>()
                var sent = 0
                Thread.sleep(FIRST_MS)
                while (generation == gen && sent < MAX_MESSAGES) {
                    val (total, steps) = IgnyxTimeline.newerThan(seen)
                    seen = total
                    val news = steps.filterNot { it.contains("  file ") }
                    val steam = LogSender.liveSteamLines(rootDir, startedAt)
                    val newSteam = steam.filterNot { it in lastSteam }
                    lastSteam = steam.toSet()
                    if (news.isNotEmpty() || newSteam.isNotEmpty()) {
                        // Each half keeps its newest lines when there are too many.
                        val text = newest(news, MAX_BYTES / 2) + "\n--- steam\n" + newest(newSteam, MAX_BYTES / 2 - 20)
                        send(ctx, text)
                        sent++
                    }
                    Thread.sleep(EVERY_MS)
                }
            }.onFailure { Timber.w(it, "live report stopped") }
        }
    }

    fun stop() {
        generation++
    }

    /** The full log's code (or that it was not sent), when the game has ended. Call off the main thread. */
    fun ended(ctx: Context, code: String?) {
        if (isOn(ctx)) send(ctx, "END, full log: ${code ?: "not sent"}")
    }

    private fun newest(lines: List<String>, maxBytes: Int): String {
        val out = ArrayDeque<String>()
        var size = 0
        for (l in lines.asReversed()) {
            size += l.toByteArray(Charsets.UTF_8).size + 1
            if (size > maxBytes) break
            out.addFirst(l)
        }
        return out.joinToString("\n")
    }

    private fun send(ctx: Context, text: String) {
        val channel = prefs(ctx).getString(K_CHANNEL, null) ?: return
        runCatching {
            val body = LogSender.redact(text).toRequestBody("text/plain; charset=utf-8".toMediaType())
            Net.http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url("https://ntfy.sh/$channel").post(body).build()).execute().close()
        }.onFailure { Timber.d("live report not sent: %s", it.javaClass.simpleName) }
    }
}
