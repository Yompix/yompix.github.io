package app.gamenative.yompix

import com.winlator.container.Container
import java.io.File
import java.nio.file.Files
import java.util.Locale

/**
 * Ignyx Play: a short check before each game start of what the game needs, written to the launch
 * timeline so one report shows it all: the game's own executable, the Windows folders of the
 * container, Steam's client files when the game runs through Steam, and the libraries the game
 * ships for itself (VC++, DirectX, PhysX, .NET in its redist folders), which the launch installs
 * from the game's own folder. It only reads; Steam's client files that are missing are put back by
 * the Steam start itself (the client is extracted again when steam.exe is gone).
 */
object IgnyxHealthCheck {
    fun run(container: Container, gameDir: File?, exeRelative: String?) {
        runCatching {
            val notes = mutableListOf<String>()
            val root = container.rootDir ?: return
            val win = File(root, ".wine/drive_c/windows")
            val sys32 = File(win, "system32")
            val wow = File(win, "syswow64")
            notes += "windows folders " + if (sys32.isDirectory && wow.isDirectory) "ok" else "MISSING"
            if (gameDir != null) {
                if (!gameDir.isDirectory) {
                    notes += "game folder MISSING"
                } else {
                    val exe = exeRelative?.replace('\\', '/')?.trim('/')?.takeIf { it.isNotEmpty() }
                    if (exe != null) notes += "game exe " + if (File(gameDir, exe).isFile) "ok" else "MISSING ($exe)"
                    notes += "game libraries: " + redist(gameDir).ifEmpty { "none shipped" }
                }
            }
            if (container.isLaunchRealSteam) {
                val steam = File(root, ".wine/drive_c/Program Files (x86)/Steam")
                val need = listOf("steam.exe", "steamclient.dll", "steamclient64.dll")
                val missing = need.filter { !File(steam, it).isFile }
                notes += "steam client " + if (missing.isEmpty()) "ok" else "missing " + missing.joinToString() + " (put back by the Steam start)"
            }
            IgnyxTimeline.mark("self-check: " + notes.joinToString("; "))
        }
    }

    /** Library installers the game ships in its own redist folders, by kind. */
    private fun redist(gameDir: File): String {
        val kinds = linkedSetOf<String>()
        fun scan(dir: File, depth: Int) {
            if (depth > 3 || kinds.size > 6) return
            dir.listFiles()?.forEach { f ->
                if (Files.isSymbolicLink(f.toPath())) return@forEach
                val n = f.name.lowercase(Locale.ROOT)
                when {
                    n.contains("vcredist") || n.startsWith("vc_redist") -> kinds += "VC++"
                    n == "directx" || n.startsWith("dxsetup") || n.contains("dxwebsetup") -> kinds += "DirectX"
                    n.contains("physx") -> kinds += "PhysX"
                    n.startsWith("dotnet") || n.contains("netfx") -> kinds += ".NET"
                    n.contains("xnafx") || n.startsWith("xna") -> kinds += "XNA"
                    n.contains("openal") -> kinds += "OpenAL"
                }
                if (f.isDirectory && (depth < 1 || n.contains("redist") || n.contains("support") || n.contains("directx") || n.contains("physx") || n.contains("vcredist"))) scan(f, depth + 1)
            }
        }
        scan(gameDir, 0)
        return kinds.joinToString()
    }
}
