package app.gamenative.yompix

import java.io.File
import java.io.RandomAccessFile

/**
 * Ignyx Play: what Valve's own Steam client says about itself in its logs, read only from the
 * part written during this launch:
 * - connection_log.txt: whether it is signed in to the player's account (every line carries the
 *   client's state in brackets, e.g. "[Logged On, ...]", "[Logging On, ...]", "[Logged Off, ...]",
 *   and the server's answer to a sign-in is a "RecvMsgClientLogOnResponse() : ... 'OK'" line);
 * - bootstrap_log.txt: whether Steam is updating or restarting itself right now.
 * Nothing from these logs is stored or shown except the state and Steam's short answer word
 * (like "OK" or "Expired"); the account id on those lines is never kept.
 */
object IgnyxSteamSession {
    enum class Logon { NO_ATTEMPT, IN_PROGRESS, LOGGED_ON, LOGGED_OFF, REFUSED }

    data class State(val logon: Logon, val answer: String = "")

    private val STATE_TAG = Regex("""^\[\d{4}-\d\d-\d\d \d\d:\d\d:\d\d]\s*\[([A-Za-z ]+?)\s*,""")
    private val LOGON_ANSWER = Regex("""RecvMsgClientLogOnResponse\(\)[^']*'([A-Za-z0-9 _]{1,40})'""")
    private const val MAX_READ = 262_144L

    fun connectionLog(steamDir: File) = File(steamDir, "logs/connection_log.txt")
    fun bootstrapLog(steamDir: File) = File(steamDir, "logs/bootstrap_log.txt")

    fun offsetOf(f: File): Long = runCatching { if (f.isFile) f.length() else 0L }.getOrDefault(0L)

    /** The client's sign-in state from the connection log lines written since [fromOffset]. */
    fun logonState(steamDir: File, fromOffset: Long): State {
        val text = newText(connectionLog(steamDir), fromOffset) ?: return State(Logon.NO_ATTEMPT)
        var attempted = false
        var lastTag = ""
        var refused = ""
        var loggedOnSeen = false
        text.lineSequence().forEach { line ->
            STATE_TAG.find(line)?.groupValues?.get(1)?.trim()?.lowercase()?.let { tag ->
                lastTag = tag
                if (tag == "connecting" || tag == "connected" || tag == "logging on") {
                    attempted = true
                    // A new sign-in round: an earlier 'OK' no longer says Steam is signed in now.
                    loggedOnSeen = false
                }
                if (tag == "logged on") { attempted = true; loggedOnSeen = true; refused = "" }
            }
            if (line.contains("Logging on", ignoreCase = true) || line.contains("with JWT", ignoreCase = true)) attempted = true
            LOGON_ANSWER.find(line)?.groupValues?.get(1)?.let { answer ->
                attempted = true
                if (answer.equals("OK", ignoreCase = true)) {
                    loggedOnSeen = true
                    refused = ""
                } else {
                    refused = answer
                }
            }
        }
        return when {
            lastTag == "logged on" -> State(Logon.LOGGED_ON)
            // A refusal Steam did not get past since (it retries busy servers by itself).
            refused.isNotEmpty() && !isTemporary(refused) -> State(Logon.REFUSED, refused)
            loggedOnSeen && lastTag == "logged off" -> State(Logon.LOGGED_OFF)
            // Steam answered 'OK' to its sign-in and has not logged off since, even if its state tag
            // line (another client build) isn't there.
            loggedOnSeen -> State(Logon.LOGGED_ON)
            attempted -> State(Logon.IN_PROGRESS, refused)
            else -> State(Logon.NO_ATTEMPT)
        }
    }

    /** How often Steam lost its connection to Valve's server since [fromOffset]. */
    fun connectionLosses(steamDir: File, fromOffset: Long): Int =
        newText(connectionLog(steamDir), fromOffset)?.lineSequence()?.count { it.contains("ConnectionDisconnected(") } ?: 0

    /** Answers Steam gets past by trying again by itself (busy or unreachable servers). */
    private fun isTemporary(answer: String): Boolean {
        val a = answer.lowercase().replace(" ", "")
        return a.contains("busy") || a.contains("timeout") || a.contains("tryanother") ||
            a.contains("serviceunavailable") || a.contains("noconnection") || a.contains("remotecallfailed") ||
            a.contains("ratelimit") || a.contains("pending")
    }

    /**
     * True while Steam is updating or restarting itself: its bootstrap log was written in the last
     * [quietMs] milliseconds during this launch. A start request sent then can land on a client
     * that is being replaced.
     */
    fun bootstrapBusy(steamDir: File, fromOffset: Long, quietMs: Long): Boolean = runCatching {
        val f = bootstrapLog(steamDir)
        f.isFile && f.length() != fromOffset && System.currentTimeMillis() - f.lastModified() < quietMs
    }.getOrDefault(false)

    private fun newText(f: File, fromOffset: Long): String? = runCatching {
        if (!f.isFile) return null
        RandomAccessFile(f, "r").use { raf ->
            val len = raf.length()
            // A smaller file was started anew (Steam rotates its logs): all of it is new then.
            var start = if (len < fromOffset) 0L else fromOffset
            if (len - start > MAX_READ) start = len - MAX_READ
            if (len <= start) return null
            raf.seek(start)
            val buf = ByteArray((len - start).toInt())
            raf.readFully(buf)
            String(buf, Charsets.UTF_8)
        }
    }.getOrNull()
}
