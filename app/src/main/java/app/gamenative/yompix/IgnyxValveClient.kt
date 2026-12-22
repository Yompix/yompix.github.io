package app.gamenative.yompix

import android.content.Context
import app.gamenative.R
import app.gamenative.data.GameSource
import app.gamenative.utils.Net
import app.gamenative.utils.launchdependencies.LaunchDependency
import app.gamenative.utils.launchdependencies.LaunchDependencyCallbacks
import com.winlator.container.Container
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Ignyx Play: Valve's current 64-bit Steam client for the x86_64 Wine mode ([IgnyxSteamX86]), downloaded by
 * the app itself from Valve's own update servers and checked against the SHA-256 sums in Valve's list.
 * Inside Wine the client's own updater never got even the list (0.9.38: it waits a minute at the
 * certificate's revocation check, then "http error 0"), and it asks for the 32-bit list, whose client
 * stopped at 1769731672. Nothing in the files is changed.
 *
 * As a launch dependency it only downloads, with progress on the loading screen, into the app's own folder;
 * [install] puts the client in place once the game's Windows folder is ready.
 */
object IgnyxValveClient : LaunchDependency {
    private val HOSTS = listOf("https://client-update.fastly.steamstatic.com", "https://client-update.akamai.steamstatic.com")
    private const val LIST = "steam_client_win64"
    /** In Steam's folder: the version of the client installed by [install]. */
    private const val MARK = ".ignyx_valve_client"
    private const val READY = "ready"
    /** Room for the packages and the unpacked client (about 270 + 850 MB). */
    private const val NEEDED_BYTES = 1_400_000_000L

    private fun stage(context: Context) = File(context.filesDir, "ignyx_valve_client")

    private fun steamDir(context: Context, container: Container): File {
        val driveC = container.rootDir?.let { File(it, ".wine/drive_c") }
            ?: File(ImageFs.find(context).rootDir, ImageFs.WINEPREFIX + "/drive_c")
        return File(driveC, "Program Files (x86)/Steam")
    }

    fun isInstalled(steamDir: File): Boolean = File(steamDir, MARK).isFile && File(steamDir, "steam.exe").isFile

    /** The packaged client is coming back: this one no longer counts as installed. */
    fun forget(steamDir: File) {
        File(steamDir, MARK).delete()
    }

    override fun appliesTo(container: Container, gameSource: GameSource, gameId: Int): Boolean =
        gameSource == GameSource.STEAM && container.isLaunchRealSteam && !container.isLaunchBionicSteam &&
            !container.isLaunchHeadlessSteam && IgnyxSteamX86.allowsClientUpdate(container)

    override fun isSatisfied(context: Context, container: Container, gameSource: GameSource, gameId: Int): Boolean =
        isInstalled(steamDir(context, container)) || File(stage(context), READY).isFile

    override fun getLoadingMessage(context: Context, container: Container, gameSource: GameSource, gameId: Int): String =
        context.getString(R.string.ignyx_valve_client_download, 0, 0)

    override suspend fun install(
        context: Context,
        container: Container,
        callbacks: LaunchDependencyCallbacks,
        gameSource: GameSource,
        gameId: Int,
    ) = withContext(Dispatchers.IO) {
        val dir = stage(context).apply { mkdirs() }
        try {
            val text = fetchList()
            val manifest = IgnyxValvePackages.parse(text)
            val wanted = manifest.packages.map { it.name }.toSet()
            dir.listFiles()?.forEach { if (it.name !in wanted) it.deleteRecursively() }
            val total = manifest.totalSize
            var done = dir.listFiles().orEmpty().sumOf { it.length() }
            if (dir.usableSpace < NEEDED_BYTES - done) throw IOException(context.getString(R.string.ignyx_valve_client_space))
            IgnyxTimeline.mark("valve client ${manifest.version}: ${manifest.packages.size} packages, ${total shr 20} MB, ${done shr 20} MB here already")
            done = 0L
            var lastTenth = -1
            val report = { bytes: Long ->
                callbacks.setLoadingMessage(context.getString(R.string.ignyx_valve_client_download, (bytes shr 20).toInt(), (total shr 20).toInt()))
                callbacks.setLoadingProgress(bytes.toFloat() / total)
                val tenth = (bytes * 10 / total).toInt()
                if (tenth != lastTenth) {
                    lastTenth = tenth
                    IgnyxTimeline.mark("valve client download: ${tenth * 10}%")
                }
            }
            for (pkg in manifest.packages) {
                val file = File(dir, pkg.name)
                if (!IgnyxValvePackages.isIntact(file, pkg)) {
                    file.delete()
                    val before = done
                    var problem: IOException? = null
                    for (attempt in 0 until 4) {
                        ensureActive()
                        problem = try {
                            download("${HOSTS[attempt % HOSTS.size]}/${pkg.name}", file) { got ->
                                ensureActive()
                                report(before + got.coerceAtMost(pkg.size))
                            }
                            if (IgnyxValvePackages.isIntact(file, pkg)) null else IOException("the file arrived damaged")
                        } catch (e: IOException) {
                            e
                        }
                        if (problem == null) break
                        file.delete()
                        IgnyxTimeline.mark("valve client: ${pkg.name.take(24)} try ${attempt + 1} failed (${problem.javaClass.simpleName})")
                    }
                    problem?.let { throw it }
                }
                done += pkg.size
                report(done)
            }
            File(dir, "$LIST.manifest").writeText(text)
            File(dir, READY).writeText(manifest.version)
            IgnyxTimeline.mark("valve client ${manifest.version} downloaded and checked")
        } catch (e: IOException) {
            IgnyxTimeline.mark("valve client download failed: ${e.javaClass.simpleName} ${e.message.orEmpty().take(80)}")
            throw IOException(context.getString(R.string.ignyx_valve_client_failed, e.message ?: e.javaClass.simpleName), e)
        }
    }

    private val http by lazy {
        Net.http.newBuilder().callTimeout(0, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
    }

    private fun fetchList(): String {
        var problem: IOException? = null
        for (host in HOSTS + HOSTS) {
            try {
                http.newCall(Request.Builder().url("$host/$LIST").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    return r.body!!.string()
                }
            } catch (e: IOException) {
                problem = e
            }
        }
        throw problem ?: IOException("no answer")
    }

    private fun download(url: String, to: File, progress: (Long) -> Unit) {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val input = r.body!!.byteStream()
            to.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var got = 0L
                var told = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    got += n
                    if (got - told >= 1 shl 20) {
                        told = got
                        progress(got)
                    }
                }
            }
        }
    }

    /**
     * Puts the downloaded client into [steamDir]. Everything is unpacked next to it first, so a failure
     * leaves the client that was there; then [clearOld] removes the old program files and the new ones are
     * moved in. Games, saves, config and the sign-in are not touched. True when the client is in place.
     */
    fun install(context: Context, steamDir: File, clearOld: () -> Unit): Boolean {
        val dir = stage(context)
        if (!File(dir, READY).isFile) return false
        val fresh = File(steamDir, ".ignyx_new_client")
        return runCatching {
            val began = System.currentTimeMillis()
            val list = File(dir, "$LIST.manifest")
            val manifest = IgnyxValvePackages.parse(list.readText())
            fresh.deleteRecursively()
            fresh.mkdirs()
            val files = manifest.packages.sumOf { IgnyxValvePackages.unpack(File(dir, it.name), it, fresh) }
            // Steam reads its own version from here, as after its own update.
            File(fresh, "package").mkdirs()
            list.copyTo(File(fresh, "package/$LIST.manifest"), overwrite = true)
            forget(steamDir)
            clearOld()
            // The mark of another, headless client: with it the packaged client would be unpacked over this one.
            File(steamDir, ".gamenative_headless").delete()
            IgnyxValvePackages.moveInto(fresh, steamDir)
            File(steamDir, MARK).writeText(manifest.version)
            dir.deleteRecursively()
            IgnyxTimeline.mark("valve client ${manifest.version} installed: $files files in ${(System.currentTimeMillis() - began) / 1000} s")
            true
        }.getOrElse {
            IgnyxTimeline.mark("valve client install failed: ${it.javaClass.simpleName} ${it.message.orEmpty().take(100)}")
            fresh.deleteRecursively()
            // Fetched and checked again at the next start.
            File(dir, READY).delete()
            false
        }
    }
}
