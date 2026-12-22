package app.gamenative.yompix

import android.os.FileObserver
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Ignyx Play: watches a launch from the moment the game screen opens, so the log shows what really
 * happened inside the emulator, also during a black screen: which programs started and ended (and
 * how long they ran), and which files were created, written, deleted or moved in the game folder,
 * the Steam folder, Steam's logs, the player's AppData and Documents and Windows' system folders.
 * It only records names into [IgnyxTimeline], never file contents or full paths outside these
 * folders. Light by design: one /proc look every 2 s and kernel file events for the first
 * 3 minutes of a launch (longer while Valve's client runs), then one look every 20 s; stopped when the game ends.
 */
object IgnyxWatch {
    private const val PROCESS_POLL_MS = 2_000L
    /** The launch itself is watched closely; after that a look now and then is enough, the game needs the CPU. */
    private const val CLOSE_LOOK_MS = 3 * 60_000L
    private const val CALM_POLL_MS = 20_000L
    private const val WATCH_LIMIT_MS = 35 * 60_000L
    private const val SAME_FILE_QUIET_MS = 30_000L
    private const val MAX_DIRS = 24

    @Volatile private var generation = 0

    /** Windows program names seen in the last process look (lower case). */
    @Volatile var runningNames: Set<String> = emptySet()
        private set
    private val observers = mutableListOf<FileObserver>()
    private val lastFileEvent = HashMap<String, Long>()

    fun start(prefixDrive: File?, gameDir: File?) {
        stop()
        val gen = synchronized(this) { ++generation }
        thread(name = "ignyx-watch-proc", isDaemon = true) { watchProcesses(gen) }
        runCatching { watchFiles(prefixDrive, gameDir) }
    }

    fun stop() {
        synchronized(this) {
            generation++
            observers.forEach { runCatching { it.stopWatching() } }
            observers.clear()
            lastFileEvent.clear()
        }
    }

    private fun watchProcesses(gen: Int) {
        val started = System.currentTimeMillis()
        val myUid = android.os.Process.myUid()
        val myPid = android.os.Process.myPid().toString()
        val known = HashMap<String, Pair<String, Long>>() // pid -> (name, first seen)
        while (generation == gen && System.currentTimeMillis() - started < WATCH_LIMIT_MS) {
            runCatching {
                val now = System.currentTimeMillis()
                val seen = HashMap<String, String>()
                File("/proc").listFiles { f -> f.name.all(Char::isDigit) && f.name != myPid }.orEmpty().forEach { dir ->
                    runCatching {
                        if (known.containsKey(dir.name)) {
                            seen[dir.name] = known[dir.name]!!.first
                            return@runCatching
                        }
                        val uid = File(dir, "status").useLines { lines ->
                            lines.firstOrNull { it.startsWith("Uid:") }?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
                        }
                        if (uid != myUid) return@runCatching
                        val cmd = File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ').trim()
                        val name = programName(cmd) ?: return@runCatching
                        seen[dir.name] = name
                    }
                }
                runningNames = seen.values.toSet()
                for ((pid, name) in seen) if (!known.containsKey(pid)) {
                    known[pid] = name to now
                    IgnyxTimeline.mark("process started: $name")
                }
                val gone = known.keys.filter { it !in seen }
                for (pid in gone) {
                    val (name, since) = known.remove(pid) ?: continue
                    IgnyxTimeline.mark("process ended: $name (ran ${(now - since) / 1000} s)")
                }
            }
            // Valve's own client still starts the game itself, long after the launch: its watchers need the close look.
            val calm = now() - started > CLOSE_LOOK_MS && "steam.exe" !in runningNames
            if (calm) endFileWatch(gen)
            Thread.sleep(if (calm) CALM_POLL_MS else PROCESS_POLL_MS)
        }
    }

    private fun now() = System.currentTimeMillis()

    private fun endFileWatch(gen: Int) = synchronized(this) {
        if (generation != gen || observers.isEmpty()) return@synchronized
        observers.forEach { runCatching { it.stopWatching() } }
        observers.clear()
        IgnyxTimeline.mark("launch watch: over, the game runs without it")
    }

    /** The Windows program's file name, or the Wine/emulator part's own name; null for anything else. */
    private fun programName(cmd: String): String? {
        IgnyxStuckSnapshot.exeName(cmd)?.let { return it.lowercase(Locale.ROOT) }
        val first = cmd.substringBefore(' ').substringAfterLast('/')
        return when {
            first == "wineserver" || cmd.contains("/wineserver") -> "wineserver"
            first.startsWith("FEX") || first == "box64" || first == "box86" -> first.take(24)
            else -> null
        }
    }

    private fun watchFiles(prefixDrive: File?, gameDir: File?) {
        val dirs = LinkedHashMap<File, String>()
        fun add(dir: File?, label: String) {
            if (dir == null || !dir.isDirectory || dirs.size >= MAX_DIRS) return
            if (runCatching { java.nio.file.Files.isSymbolicLink(dir.toPath()) }.getOrDefault(true)) return
            dirs[dir] = label
        }
        add(gameDir, "game")
        gameDir?.listFiles()?.filter { it.isDirectory }?.take(8)?.forEach { add(it, "game/" + it.name) }
        if (prefixDrive != null) {
            val steam = File(prefixDrive, "Program Files (x86)/Steam")
            add(steam, "Steam")
            add(File(steam, "logs"), "Steam/logs")
            add(File(steam, "config"), "Steam/config")
            add(File(steam, "dumps"), "Steam/dumps")
            val user = File(prefixDrive, "users/xuser")
            add(File(user, "AppData/Local"), "AppData/Local")
            add(File(user, "AppData/Roaming"), "AppData/Roaming")
            add(File(user, "Documents"), "Documents")
            add(File(prefixDrive, "windows/system32"), "system32")
            add(File(prefixDrive, "windows/syswow64"), "syswow64")
        }
        val mask = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF
        synchronized(this) {
            for ((dir, label) in dirs) {
                val obs = object : FileObserver(dir, mask) {
                    override fun onEvent(event: Int, path: String?) = onFileEvent(label, event, path)
                }
                obs.startWatching()
                observers.add(obs)
            }
        }
    }

    private fun onFileEvent(label: String, event: Int, path: String?) {
        val what = when (event and FileObserver.ALL_EVENTS) {
            FileObserver.CREATE -> "created"
            FileObserver.DELETE -> "deleted"
            FileObserver.MOVED_FROM -> "moved away"
            FileObserver.MOVED_TO -> "moved in"
            FileObserver.CLOSE_WRITE -> "written"
            FileObserver.DELETE_SELF -> "folder deleted"
            else -> return
        }
        val name = (path ?: "").take(80)
        val key = "$label/$name/$what"
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (observers.isEmpty()) return
            val last = lastFileEvent[key]
            if (last != null && now - last < SAME_FILE_QUIET_MS) return
            lastFileEvent[key] = now
            if (lastFileEvent.size > 2_000) lastFileEvent.clear()
        }
        IgnyxTimeline.mark("file $what: $label/$name")
    }
}
