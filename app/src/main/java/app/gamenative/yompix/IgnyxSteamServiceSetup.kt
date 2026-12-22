package app.gamenative.yompix

import com.winlator.core.WineRegistryEditor
import java.io.File

/**
 * Ignyx Play: Valve's current, 64-bit Steam client can't load its Steam Client Service into itself as the
 * 32-bit one did; it needs the service registered in Windows, and otherwise asks the player to install it
 * ("Install service"). Steam's own installer (steamservice.exe /install) copies the service next to the
 * other shared files and registers it; the same is done here before Windows starts, with Valve's own
 * unchanged files from the client the app has just installed.
 */
object IgnyxSteamServiceSetup {
    internal const val NAME = "Steam Client Service"
    internal const val IMAGE_PATH = "\"C:\\Program Files (x86)\\Common Files\\Steam\\steamservice.exe\" /RunAsService"
    internal const val VALVE_KEY = "Software\\Wow6432Node\\Valve\\SteamService"
    internal const val STEAM_PATH = "C:\\Program Files (x86)\\Steam"
    private val FILES = listOf("steamservice.exe", "steamservice.dll", "drivers.exe", "secure_desktop_capture.exe", "service_minimum_versions.vdf")

    /** Copies the service's files and registers it. Safe to call at every launch; only differences are written. */
    fun prepare(driveC: File, systemReg: File) {
        runCatching {
            val copied = copyFiles(File(driveC, "Program Files (x86)/Steam/bin"), File(driveC, "Program Files (x86)/Common Files/Steam"))
            if (copied < 0) {
                IgnyxTimeline.mark("steam service: its files are missing in Steam's folder")
                return
            }
            val written = register(systemReg)
            IgnyxTimeline.mark("steam service: " + (if (written) "registered" else "was registered already") + ", $copied files copied")
        }.onFailure { IgnyxTimeline.mark("steam service setup failed: ${it.javaClass.simpleName} ${it.message.orEmpty().take(100)}") }
    }

    /** How many files were copied, or -1 when the client has no service to copy. */
    internal fun copyFiles(bin: File, target: File): Int {
        val have = bin.listFiles().orEmpty().filter { it.isFile }.associateBy { it.name.lowercase() }
        if ("steamservice.exe" !in have || "steamservice.dll" !in have) return -1
        target.mkdirs()
        val there = target.listFiles().orEmpty().filter { it.isFile }.associateBy { it.name.lowercase() }
        var copied = 0
        for (name in FILES) {
            val from = have[name] ?: continue
            // An existing file keeps its spelling, so no second one differing only in case appears.
            val to = there[name] ?: File(target, name)
            if (to.isFile && to.length() == from.length() && to.readBytes().contentEquals(from.readBytes())) continue
            val tmp = File(target, "$name.ignyx-tmp")
            from.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(to)) {
                tmp.delete()
                error("could not write $name")
            }
            copied++
        }
        return copied
    }

    /** True when something had to be written. */
    internal fun register(systemReg: File): Boolean {
        if (!systemReg.isFile) error("no system.reg")
        return WineRegistryEditor(systemReg).use { reg ->
            // Where this Wine keeps its services: the plain key, or the numbered one a link points to.
            val services = listOf("System\\CurrentControlSet\\Services", "System\\ControlSet001\\Services")
                .firstOrNull { reg.getStringValue("$it\\RpcSs", "ObjectName") != null } ?: "System\\CurrentControlSet\\Services"
            val key = "$services\\$NAME"
            val done = reg.getStringValue(key, "ImagePath") == IMAGE_PATH &&
                runCatching { reg.getDwordValue(key, "Start") }.getOrNull() == START_DEMAND &&
                reg.getStringValue(VALVE_KEY, "installpath_default") == STEAM_PATH
            if (done) return@use false
            reg.setCreateKeyIfNotExist(true)
            reg.setStringValue(key, "Description", "Steam Client Service monitors and updates Steam content")
            reg.setStringValue(key, "DisplayName", NAME)
            reg.setDwordValue(key, "ErrorControl", 1)
            reg.setStringValue(key, "ImagePath", IMAGE_PATH)
            reg.setStringValue(key, "ObjectName", "LocalSystem")
            reg.setDwordValue(key, "PreshutdownTimeout", 180_000)
            reg.setDwordValue(key, "Start", START_DEMAND)
            reg.setDwordValue(key, "Type", 0x10)
            reg.setStringValue(VALVE_KEY, "installpath_default", STEAM_PATH)
            true
        }
    }

    private const val START_DEMAND = 3
}
