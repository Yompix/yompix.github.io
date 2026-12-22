package app.gamenative.yompix

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Ignyx Play: a step-by-step record of one launch (start screen stages, Steam helper stages, the
 * automatic tries, the preparing pass, how the game ended), with the seconds since the launch
 * began. It goes into the launch report, so a problem shows where it happened. Only short texts
 * written by the app itself are kept here, never account data.
 */
object IgnyxTimeline {
    private const val MAX = 800
    private val entries = ArrayDeque<String>()
    @Volatile private var startedAt = 0L
    private var last = ""
    /** How many steps were ever added, also those already dropped from [entries]. */
    private var added = 0L

    fun start() = synchronized(this) {
        entries.clear()
        last = ""
        startedAt = System.currentTimeMillis()
        add("launch started")
    }

    /** Adds a step; the same text twice in a row is kept once. */
    fun mark(text: String?) {
        val t = text?.trim()?.replace('\n', ' ')?.take(600) ?: return
        if (t.isEmpty()) return
        synchronized(this) {
            if (t == last) return
            last = t
            add(t)
        }
    }

    private fun add(t: String) {
        val now = System.currentTimeMillis()
        val since = if (startedAt > 0L) "%7.1fs".format(Locale.US, (now - startedAt) / 1000.0) else "      ?"
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(now))
        entries.addLast("$clock +$since  $t")
        added++
        while (entries.size > MAX) entries.removeFirst()
    }

    /** The steps added after the first [seen] ones, with the new count to ask with next time. */
    fun newerThan(seen: Long): Pair<Long, List<String>> = synchronized(this) {
        added to entries.toList().takeLast((added - seen).coerceIn(0L, entries.size.toLong()).toInt())
    }

    fun text(): String = synchronized(this) { if (entries.isEmpty()) "(empty)" else entries.joinToString("\n") }
}
