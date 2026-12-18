package app.gamenative.utils

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.widget.Toast
import app.gamenative.PluviaApp
import app.gamenative.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import timber.log.Timber

/**
 * Ignyx Play: game screenshot. Copies the game surface's last frame (no menu, no HUD, no touch
 * buttons, as those are separate views) and saves a PNG to Pictures/Ignyx Play in the phone's
 * gallery. One copy at a time; it costs nothing while not used.
 */
object IgnyxScreenshot {
    private const val FOLDER = "Ignyx Play"
    private val busy = AtomicBoolean(false)

    fun take(context: Context) {
        val app = context.applicationContext
        val surface = PluviaApp.xServerView as? SurfaceView
        if (surface == null || surface.width <= 0 || surface.height <= 0 || !surface.holder.surface.isValid) {
            toast(app, app.getString(R.string.ignyx_screenshot_failed))
            return
        }
        if (!busy.compareAndSet(false, true)) return
        val worker = HandlerThread("ignyx-shot").also { it.start() }
        val bitmap = try {
            Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            Timber.w(t, "screenshot bitmap failed")
            worker.quitSafely()
            busy.set(false)
            toast(app, app.getString(R.string.ignyx_screenshot_failed))
            return
        }
        try {
            PixelCopy.request(surface, bitmap, { result ->
                try {
                    if (result == PixelCopy.SUCCESS && save(app, bitmap)) {
                        toast(app, app.getString(R.string.ignyx_screenshot_saved))
                    } else {
                        Timber.w("screenshot copy result %d", result)
                        toast(app, app.getString(R.string.ignyx_screenshot_failed))
                    }
                } finally {
                    bitmap.recycle()
                    worker.quitSafely()
                    busy.set(false)
                }
            }, Handler(worker.looper))
        } catch (t: Throwable) {
            Timber.w(t, "screenshot request failed")
            bitmap.recycle()
            worker.quitSafely()
            busy.set(false)
            toast(app, app.getString(R.string.ignyx_screenshot_failed))
        }
    }

    private fun save(context: Context, bitmap: Bitmap): Boolean = runCatching {
        val name = "IgnyxPlay_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        val ok = try {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
        } catch (t: Throwable) {
            false
        }
        if (!ok) {
            runCatching { resolver.delete(uri, null, null) }
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        true
    }.onFailure { Timber.w(it, "screenshot save failed") }.getOrDefault(false)

    private fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
        }
    }
}
