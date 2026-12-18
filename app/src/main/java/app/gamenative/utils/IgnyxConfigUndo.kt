package app.gamenative.utils

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import timber.log.Timber
import java.io.File

/**
 * "Always a way back": before settings from the shared Mali base replace a game's own settings,
 * the game's settings are kept here. Only the first copy is kept (your own settings, not the
 * previous base entry), and it goes away once restored. Saves are never touched.
 */
object IgnyxConfigUndo {
    private fun file(context: Context, appId: String): File {
        val safe = appId.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80)
        return File(File(context.filesDir, "ignyx_config_undo"), "$safe.json")
    }

    fun has(context: Context, appId: String): Boolean = file(context, appId).isFile

    /** Keep the game's current settings, unless an older copy is already kept. */
    fun backup(context: Context, appId: String) {
        try {
            val f = file(context, appId)
            if (f.isFile) return
            val container = ContainerUtils.getOrCreateContainer(context, appId)
            val text = JSONObject(container.containerJson).toString()
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (e: Exception) {
            Timber.w(e, "IgnyxConfigUndo: backup failed for $appId")
        }
    }

    /** Puts the kept settings back. Returns true when done. */
    suspend fun restore(context: Context, appId: String): Boolean {
        val f = file(context, appId)
        if (!f.isFile) return false
        return try {
            val json = Json.parseToJsonElement(f.readText()).jsonObject
            val map = BestConfigService.parseConfigToContainerData(
                context, json, "exact_gpu_match", true, forceApply = true, preserveConfigValues = true, keepRedistOff = true,
            )
            if (map.isNullOrEmpty()) return false
            val container = ContainerUtils.getOrCreateContainer(context, appId)
            val current = ContainerUtils.toContainerData(container)
            ContainerUtils.applyToContainer(context, container, ContainerUtils.applyBestConfigMapToContainerData(current, map))
            SessionReport.markConfigApplied(container, "imported")
            f.delete()
            true
        } catch (e: Exception) {
            Timber.w(e, "IgnyxConfigUndo: restore failed for $appId")
            false
        }
    }
}
