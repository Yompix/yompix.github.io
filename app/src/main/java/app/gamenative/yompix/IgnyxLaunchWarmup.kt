package app.gamenative.yompix

import android.content.Context
import android.os.SystemClock
import app.gamenative.NetworkMonitor
import app.gamenative.PluviaApp
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.data.GameSource
import app.gamenative.enums.Marker
import app.gamenative.launch.SteamAgreementGate
import app.gamenative.service.SteamService
import app.gamenative.ui.STEAM_EMULATOR_ARCHIVE
import app.gamenative.utils.BestConfigService
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.ManifestInstaller
import app.gamenative.utils.MarkerUtils
import app.gamenative.utils.SteamUtils
import app.gamenative.utils.downloader.DXWrapperDownloader
import app.gamenative.utils.downloader.GraphicsDriverDownloader
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.core.DXVKHelper
import com.winlator.core.DefaultVersion
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import timber.log.Timber

/**
 * Ignyx Play: one tap on Play. The files a game's launch needs (the Windows layer archive, the
 * Steam emulator files, the Wine / DXVK / driver packages its settings name, Valve's client for a
 * game that needs it) used to be downloaded only after Play was pressed, while the player waited.
 * They are now fetched in the background as soon as an install finishes or an installed game's
 * page is opened. Only missing files are fetched; nothing is installed over a running game, no game
 * file or save is touched, and «Wi-Fi only» is respected.
 *
 * A launch waits for a warm-up that is still running (with its progress on screen) before its own
 * downloads start, so the same file is never written twice at once. A warm-up never starts while a
 * game runs or shortly after a launch was asked for.
 */
object IgnyxLaunchWarmup {
    private const val TAG = "IgnyxWarmup"

    /** After a launch is asked for, warm-ups stay away for this long (the launch downloads itself). */
    private const val QUIET_AFTER_LAUNCH_MS = 20 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val warmed = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var launchAskedAt = 0L
    @Volatile private var currentLabel = ""
    @Volatile private var currentProgress = -1f

    private fun busy(): Boolean {
        val asked = launchAskedAt
        return PluviaApp.xEnvironment != null ||
            (asked != 0L && SystemClock.elapsedRealtime() - asked < QUIET_AFTER_LAUNCH_MS)
    }

    /** A launch was asked for: warm-ups that haven't started stay away (one already running finishes). */
    fun launchAsked() {
        launchAskedAt = SystemClock.elapsedRealtime()
    }

    /** Starts the background downloads for [appId] (a container id like STEAM_7670). Cheap to call again. */
    fun warm(context: Context, appId: String) {
        if (appId.isBlank() || busy() || !warmed.add(appId)) return
        val app = context.applicationContext
        scope.launch {
            val done = mutex.withLock {
                runCatching { warmNow(app, appId) }
                    .onFailure { Timber.tag(TAG).w(it, "Warm-up for %s stopped; the launch downloads what is missing", appId) }
                    .getOrDefault(false)
            }
            // Not finished (no network, Wi-Fi only, a launch came, no container yet): a later page visit tries again.
            if (!done) warmed.remove(appId)
        }
    }

    /**
     * Called by the launch before its own downloads. Waits for a running warm-up (showing what it
     * fetches), and keeps new warm-ups away while the launch works.
     */
    suspend fun awaitBeforeLaunch(context: Context, setLoadingMessage: (String) -> Unit, setLoadingProgress: (Float) -> Unit) {
        launchAskedAt = SystemClock.elapsedRealtime()
        if (!mutex.isLocked) return
        Timber.tag(TAG).i("Launch waits for the background download to finish")
        IgnyxTimeline.mark("Ignyx: launch waits for the background download of launch files")
        coroutineScope {
            val ticker = launch {
                while (isActive) {
                    setLoadingMessage(context.getString(R.string.ignyx_warmup_wait, currentLabel))
                    setLoadingProgress(currentProgress)
                    delay(250)
                }
            }
            try {
                mutex.withLock { }
            } finally {
                ticker.cancel()
            }
        }
        setLoadingMessage(context.getString(R.string.main_loading))
        setLoadingProgress(-1f)
    }

    /** True for an installed Steam game whose executable Steam prepares per account and that is not prepared yet. */
    fun needsSteamPrepare(context: Context, appId: String): Boolean = runCatching {
        if (ContainerUtils.extractGameSourceFromContainerId(appId) != GameSource.STEAM) return@runCatching false
        val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
        if (!SteamService.isAppInstalled(gameId)) return@runCatching false
        // A game the player moved back from Valve's client to another Steam mode by hand: their choice.
        val c = runCatching { ContainerManager(context).getContainerById(appId) }.getOrNull()
        if (c != null && c.getExtra("ignyxCegRealSteam").isNotEmpty() && !c.isLaunchRealSteam) return@runCatching false
        val dir = SteamService.getAppDirPath(gameId)
        !MarkerUtils.hasMarker(dir, Marker.STEAM_CEG_WRAPPED) && !IgnyxSteamX86.startedFile(dir).isFile &&
            SteamUtils.hasCustomExecutables(gameId)
    }.getOrDefault(false)

    /**
     * For the game page notice: an installed Steam game whose executable Steam prepares per account
     * and that has not yet been started that way on this phone. Unlike [needsSteamPrepare], a game the
     * player moved off Valve's client still counts, because its Steam version still works poorly here.
     */
    fun steamVersionWorksPoorly(appId: String): Boolean = runCatching {
        if (ContainerUtils.extractGameSourceFromContainerId(appId) != GameSource.STEAM) return@runCatching false
        val gameId = ContainerUtils.extractGameIdFromContainerId(appId)
        if (!SteamService.isAppInstalled(gameId)) return@runCatching false
        val dir = SteamService.getAppDirPath(gameId)
        !MarkerUtils.hasMarker(dir, Marker.STEAM_CEG_WRAPPED) && !IgnyxSteamX86.startedFile(dir).isFile &&
            SteamUtils.hasCustomExecutables(gameId)
    }.getOrDefault(false)

    private fun networkAllowed(): Boolean =
        NetworkMonitor.hasInternet.value && (!PrefManager.downloadOnWifiOnly || NetworkMonitor.hasWifiOrEthernet.value)

    /** Returns true when every step ran (each step only fetches what is missing). */
    private suspend fun warmNow(context: Context, appId: String): Boolean {
        if (busy() || !networkAllowed()) return false
        val manager = ContainerManager(context)
        // The container is made by the install dialog or the first visit of the game page; not made here,
        // so two places never make it at once.
        if (!manager.hasContainer(appId)) return false
        val container = manager.getContainerById(appId) ?: return false
        val variant = container.containerVariant
        if (variant.equals(Container.CONTAINER_VARIANT_HTML5, ignoreCase = true)) return true
        val source = ContainerUtils.extractGameSourceFromContainerId(appId)
        val gameId = runCatching { ContainerUtils.extractGameIdFromContainerId(appId) }.getOrNull()
        Timber.tag(TAG).i("Background download of launch files for %s (%s)", appId, variant)

        var anyFailed = false
        suspend fun step(label: String, block: suspend CoroutineScope.() -> Unit): Boolean {
            if (busy() || !networkAllowed()) return false
            currentLabel = label
            currentProgress = -1f
            return try {
                coroutineScope { block() }
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // The launch tries the same file again with its own messages.
                Timber.tag(TAG).w(e, "Background download of %s failed", label)
                anyFailed = true
                true
            } finally {
                currentProgress = -1f
            }
        }

        val progress: (Float) -> Unit = { currentProgress = it.coerceIn(0f, 1f) }

        if (source == GameSource.STEAM && SteamService.isConnected && SteamService.isLoggedIn) {
            // The Subscriber Agreement check the launch makes once per app start: asked now, so Play doesn't wait.
            runCatching { SteamAgreementGate.warm() }
        }

        if (!step("Windows") {
                if (!SteamService.isImageFsInstallable(context, variant)) {
                    SteamService.downloadImageFs(progress, this, variant = variant, context = context).await()
                }
                if (variant.equals(Container.GLIBC) && !SteamService.isFileInstallable(context, "imagefs_patches_gamenative.tzst")) {
                    SteamService.downloadImageFsPatches(progress, this, context = context).await()
                }
            }
        ) return false

        if (!container.isUseLegacyDRM && !container.isLaunchRealSteam &&
            !SteamService.isFileInstallable(context, STEAM_EMULATOR_ARCHIVE)
        ) {
            if (!step("Steam") { SteamService.downloadFile(progress, this, context, STEAM_EMULATOR_ARCHIVE).await() }) return false
        }

        // Wine / Proton, DXVK, box64 / FEX, drivers named by the game's settings (what the launch installs first).
        val requests = runCatching {
            BestConfigService.resolveMissingManifestInstallRequests(
                context,
                Json.parseToJsonElement(container.containerJson).jsonObject,
                "exact_gpu_match",
            )
        }.getOrDefault(emptyList())
        for (request in requests) {
            if (!step(request.entry.name) {
                    ManifestInstaller.installManifestEntry(context, request.entry, request.isDriver, request.contentType, progress)
                }
            ) return false
        }

        // Packages the game screen extracts at boot (downloaded there on first use otherwise).
        val dxwrapper = container.dxWrapper.orEmpty()
        val dxConfig = DXVKHelper.parseConfig(container.dxWrapperConfig)
        val dxvkId = when {
            dxwrapper == "dxvk" -> dxConfig.get("version").takeIf { it.isNotEmpty() }?.let { "dxvk-$it" }
            dxwrapper.startsWith("dxvk-") -> dxwrapper
            else -> null
        }
        if (dxvkId != null) {
            if (!step(dxvkId) {
                    DXWrapperDownloader.ensureDXWrapperAvailable(context, dxvkId, progress)
                    DXWrapperDownloader.ensureDXWrapperAvailable(context, "d8vk-${DefaultVersion.D8VK}", progress)
                }
            ) return false
        }
        val driver = container.graphicsDriver.orEmpty().lowercase(Locale.ROOT)
        if (variant.equals(Container.BIONIC) && driver.startsWith("wrapper")) {
            if (!step(driver) {
                    GraphicsDriverDownloader.ensureGraphicsDriverAvailable(context, driver, progress)
                    GraphicsDriverDownloader.ensureGraphicsDriverAvailable(context, "extra_libs", progress)
                }
            ) return false
        }

        // Valve's own Steam client, for a game already set to it or one whose executable Steam
        // prepares per account (the launch switches those to the client).
        val wantsValveClient = (container.isLaunchRealSteam && !container.isLaunchHeadlessSteam) || container.isLaunchBionicSteam ||
            (source == GameSource.STEAM && gameId != null && !container.isLaunchHeadlessSteam && needsSteamPrepare(context, appId))
        if (wantsValveClient && !SteamService.isFileInstallable(context, "steam.tzst")) {
            if (!step("Steam client") { SteamService.downloadSteam(progress, this, context = context).await() }) return false
        }

        currentLabel = ""
        if (anyFailed) {
            // Tried again next time (the launch also fetches what is still missing).
            Timber.tag(TAG).i("Launch files for %s: some downloads failed", appId)
            return false
        }
        Timber.tag(TAG).i("Launch files for %s are ready", appId)
        return true
    }
}
