package app.gamenative.api

import app.gamenative.BuildConfig
import app.gamenative.utils.Net
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_CONCURRENT_DEVICE_REQUESTS = 4
private const val MAX_DEVICE_SLICE_PAGES = 25
private const val MAX_API_PAGE_SIZE = 200
private const val MAX_CONFIG_VALUE_CHARS = 64 * 1024
private const val MAX_LAUNCH_ARGUMENT_CHARS = 4 * 1024
private const val MAX_ENVIRONMENT_VARIABLES = 64
private const val MAX_ENVIRONMENT_NAME_CHARS = 128
private const val MAX_ENVIRONMENT_VALUE_CHARS = 4 * 1024
private const val MAX_METADATA_CHARS = 256
private const val MAX_NOTES_CHARS = 4 * 1024
private const val MAX_TAGS = 20
private const val MAX_TAG_CHARS = 64
private const val CACHE_TTL_MILLIS = 2 * 60 * 1000L
private const val MAX_REQUESTS_PER_WINDOW = 4
private const val REQUEST_WINDOW_MILLIS = 10_000L
private const val DEFAULT_RATE_LIMIT_COOLDOWN_MILLIS = REQUEST_WINDOW_MILLIS
private const val MAX_RATE_LIMIT_COOLDOWN_MILLIS = 60_000L

enum class CommunityConfigSort(val apiValue: String) {
    HIGHEST_RATED("rating"),
    NEWEST("created_at"),
}

internal enum class CommunityGpuCompatibility {
    ADRENO_STANDARD,
    ADRENO_ELITE,
    MALI,
    OTHER,
    UNKNOWN,
}

data class CommunityGame(
    val id: Int,
    val name: String,
)

data class CommunityConfigDevice(
    val id: Int,
    val model: String,
    val gpu: String,
    val androidVersion: String,
    val soc: String,
)

data class CommunityConfigRun(
    val id: Long,
    val rating: Int,
    val averageFps: Double?,
    val tags: List<String>,
    val notes: String,
    val config: JsonObject,
    val createdAt: String,
    val appVersion: String,
    val sessionLengthSeconds: Long?,
    val gameStore: String,
    val device: CommunityConfigDevice,
) {
    fun configString(key: String): String {
        val element = config[key] ?: return ""
        return (element as? JsonPrimitive)?.contentOrNull ?: element.toString()
    }
}

internal fun CommunityConfigRun.communityIdentityKey(): String = "$id:${device.id}:$createdAt"

data class CommunityConfigPage(
    val runs: List<CommunityConfigRun>,
    val total: Int,
    val page: Int,
    val hasMore: Boolean,
)

class CommunityConfigApiException(
    message: String,
    val statusCode: Int? = null,
    cause: Throwable? = null,
) : IOException(message, cause)

private class ExpiringCache<K, V>(
    private val maxEntries: Int,
    private val ttlMillis: Long,
) {
    private data class Entry<V>(val value: V, val expiresAtNanos: Long)

    private val entries = object : LinkedHashMap<K, Entry<V>>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (System.nanoTime() >= entry.expiresAtNanos) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        entries[key] = Entry(value, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ttlMillis))
    }

    @Synchronized
    fun clear() = entries.clear()
}

internal class CommunityRequestThrottle(
    private val maxRequests: Int = MAX_REQUESTS_PER_WINDOW,
    windowMillis: Long = REQUEST_WINDOW_MILLIS,
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleepNanos: (Long) -> Unit = { TimeUnit.NANOSECONDS.sleep(it) },
) {
    private val windowNanos = TimeUnit.MILLISECONDS.toNanos(windowMillis)
    private val requestStarts = ArrayDeque<Long>(maxRequests)
    private var blockedUntilNanos = 0L

    init {
        require(maxRequests > 0)
        require(windowMillis > 0)
    }

    fun awaitPermit() {
        while (true) {
            val waitNanos = synchronized(this) {
                val now = nanoTime()
                val expiredAt = now - windowNanos
                while (requestStarts.isNotEmpty() && requestStarts.first() <= expiredAt) {
                    requestStarts.removeFirst()
                }

                val quotaWaitNanos = if (requestStarts.size >= maxRequests) {
                    requestStarts.first() + windowNanos - now
                } else {
                    0L
                }
                val cooldownWaitNanos = blockedUntilNanos - now
                maxOf(quotaWaitNanos, cooldownWaitNanos).also {
                    if (it <= 0L) requestStarts.addLast(now)
                }
            }
            if (waitNanos <= 0L) {
                return
            }

            try {
                sleepNanos(waitNanos)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CommunityConfigApiException("Compatibility request was interrupted", cause = error)
            }
        }
    }

    @Synchronized
    fun postpone(delayMillis: Long) {
        blockedUntilNanos = maxOf(
            blockedUntilNanos,
            nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMillis.coerceAtLeast(0L)),
        )
    }
}

class CommunityConfigService internal constructor(
    private val client: OkHttpClient = Net.http,
    private val baseUrl: String? = null,
    private val requestThrottle: CommunityRequestThrottle = CommunityRequestThrottle(),
) {
    companion object {
        private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024

        val shared: CommunityConfigService by lazy { CommunityConfigService() }
    }

    private data class ConfigCacheKey(
        val gameId: Int,
        val gpu: String,
        val sort: CommunityConfigSort,
        val page: Int,
        val limit: Int,
        val deviceIds: List<Int>,
        val compatibility: CommunityGpuCompatibility?,
    )

    private val gameSearchCache = ExpiringCache<String, List<CommunityGame>>(12, CACHE_TTL_MILLIS)
    private val deviceSearchCache = ExpiringCache<String, List<CommunityConfigDevice>>(12, CACHE_TTL_MILLIS)
    private val configPageCache = ExpiringCache<ConfigCacheKey, CommunityConfigPage>(24, CACHE_TTL_MILLIS)

    fun clearConfigCache() {
        configPageCache.clear()
    }

    suspend fun searchGames(query: String): List<CommunityGame> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val normalizedQuery = query.trim()
        gameSearchCache.get(normalizedQuery.lowercase(Locale.ENGLISH))?.let { return@withContext it }
        val url = endpoint("api/games/search")
            .addQueryParameter("q", normalizedQuery)
            .build()
        parseGames(execute(url.toString())).also {
            gameSearchCache.put(normalizedQuery.lowercase(Locale.ENGLISH), it)
        }
    }

    suspend fun findGame(query: String): CommunityGame? {
        return selectCommunityGame(query, searchGames(query))
    }

    suspend fun findDevices(
        manufacturer: String,
        model: String,
        gpu: String,
        androidVersion: String,
    ): List<CommunityConfigDevice> {
        val query = communityDeviceQuery(manufacturer, model)
        fun select(devices: List<CommunityConfigDevice>) = selectCommunityDevices(
            devices = devices,
            manufacturer = manufacturer,
            model = model,
            currentGpu = gpu,
            androidVersion = androidVersion,
        )
        val primaryMatches = select(searchDevices(query))
        if (primaryMatches.isNotEmpty() || query.equals(model.trim(), ignoreCase = true)) {
            return primaryMatches
        }
        return select(searchDevices(model))
    }

    suspend fun searchDevices(model: String): List<CommunityConfigDevice> = withContext(Dispatchers.IO) {
        if (model.isBlank()) return@withContext emptyList()
        val normalizedModel = model.trim()
        deviceSearchCache.get(normalizedModel.lowercase(Locale.ENGLISH))?.let { return@withContext it }
        val url = endpoint("api/devices")
            .addQueryParameter("model", normalizedModel)
            .build()
        parseDevices(execute(url.toString())).also {
            deviceSearchCache.put(normalizedModel.lowercase(Locale.ENGLISH), it)
        }
    }

    suspend fun fetchConfigs(
        gameId: Int,
        gpu: String?,
        sort: CommunityConfigSort,
        page: Int,
        limit: Int = 20,
        deviceIds: List<Int> = emptyList(),
    ): CommunityConfigPage = withContext(Dispatchers.IO) {
        val validDeviceIds = deviceIds.filter { it > 0 }.distinct().sorted()
        val normalizedPage = page.coerceAtLeast(0)
        val normalizedLimit = limit.coerceIn(1, 50)
        val cacheKey = ConfigCacheKey(
            gameId = gameId,
            gpu = gpu.orEmpty().trim().lowercase(Locale.ENGLISH),
            sort = sort,
            page = normalizedPage,
            limit = normalizedLimit,
            deviceIds = validDeviceIds,
            compatibility = null,
        )
        configPageCache.get(cacheKey)?.let { return@withContext it }

        val result = if (validDeviceIds.size <= 1) {
            fetchConfigPage(
                gameId = gameId,
                gpu = gpu,
                sort = sort,
                page = normalizedPage,
                limit = normalizedLimit,
                deviceId = validDeviceIds.singleOrNull(),
            )
        } else {
            val endExclusive = (normalizedPage + 1L) * normalizedLimit
            if (endExclusive > Int.MAX_VALUE) {
                throw CommunityConfigApiException("Compatibility page is too large")
            }
            val targetCount = endExclusive.toInt()
            val requestLimiter = Semaphore(minOf(validDeviceIds.size, MAX_CONCURRENT_DEVICE_REQUESTS))
            val slices = coroutineScope {
                validDeviceIds.map { deviceId ->
                    async {
                        requestLimiter.withPermit {
                            fetchDeviceConfigSlice(
                                gameId = gameId,
                                sort = sort,
                                deviceId = deviceId,
                                targetCount = targetCount,
                                pageSize = normalizedLimit,
                            )
                        }
                    }
                }.awaitAll()
            }
            val mergedRuns = sortCommunityRuns(
                slices.flatMap { it.runs }.distinctBy { it.communityIdentityKey() },
                sort,
            )
            val startIndex = (normalizedPage.toLong() * normalizedLimit).toInt()
            CommunityConfigPage(
                runs = mergedRuns.drop(startIndex).take(normalizedLimit),
                total = slices.sumOf { it.total.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                page = normalizedPage,
                hasMore = mergedRuns.size > endExclusive || slices.any { it.hasMore },
            )
        }
        result.also { configPageCache.put(cacheKey, it) }
    }

    suspend fun fetchCompatibleConfigs(
        gameId: Int,
        currentGpu: String,
        sort: CommunityConfigSort,
        page: Int,
    ): CommunityConfigPage = withContext(Dispatchers.IO) {
        val currentCompatibility = communityGpuCompatibility(currentGpu)
        if (currentCompatibility == CommunityGpuCompatibility.UNKNOWN) {
            return@withContext CommunityConfigPage(emptyList(), 0, page.coerceAtLeast(0), false)
        }

        val normalizedPage = page.coerceAtLeast(0)
        val cacheKey = ConfigCacheKey(
            gameId = gameId,
            gpu = "",
            sort = sort,
            page = normalizedPage,
            limit = MAX_API_PAGE_SIZE,
            deviceIds = emptyList(),
            compatibility = currentCompatibility,
        )
        configPageCache.get(cacheKey)?.let { return@withContext it }
        val currentFamily = communityMaliFamily(currentGpu)
        val gpuQuery = currentFamily?.let { "family:$it" }
        val result = fetchConfigPage(
            gameId = gameId,
            gpu = gpuQuery,
            sort = sort,
            page = normalizedPage,
            limit = MAX_API_PAGE_SIZE,
            deviceId = null,
        )
        val compatibleRuns = sortCommunityRuns(
            result.runs.filter {
                currentFamily != null && communityMaliFamily(it.device.gpu) == currentFamily
            },
            sort,
        )
        CommunityConfigPage(
            runs = compatibleRuns,
            total = compatibleRuns.size,
            page = result.page,
            hasMore = result.hasMore,
        ).also { configPageCache.put(cacheKey, it) }
    }

    private data class DeviceConfigSlice(
        val runs: List<CommunityConfigRun>,
        val total: Int,
        val hasMore: Boolean,
    )

    private fun fetchDeviceConfigSlice(
        gameId: Int,
        sort: CommunityConfigSort,
        deviceId: Int,
        targetCount: Int,
        pageSize: Int,
    ): DeviceConfigSlice {
        val runs = LinkedHashMap<String, CommunityConfigRun>()
        var nextPage = 0
        var total = 0
        var hasMore: Boolean
        do {
            val result = fetchConfigPage(
                gameId = gameId,
                gpu = null,
                sort = sort,
                page = nextPage,
                limit = pageSize,
                deviceId = deviceId,
            )
            result.runs.forEach { runs.putIfAbsent(it.communityIdentityKey(), it) }
            total = maxOf(total, result.total)
            nextPage++
            val maximumPages = (total.toLong() + pageSize - 1) / pageSize
            hasMore = result.hasMore &&
                nextPage < maximumPages &&
                nextPage < MAX_DEVICE_SLICE_PAGES
        } while (runs.size < targetCount && hasMore)

        return DeviceConfigSlice(
            runs = runs.values.toList(),
            total = total,
            hasMore = hasMore,
        )
    }

    private fun fetchConfigPage(
        gameId: Int,
        gpu: String?,
        sort: CommunityConfigSort,
        page: Int,
        limit: Int,
        deviceId: Int?,
    ): CommunityConfigPage {
        val normalizedPage = page.coerceAtLeast(0)
        val normalizedLimit = limit.coerceIn(1, MAX_API_PAGE_SIZE)
        val validDeviceId = deviceId?.takeIf { it > 0 }
        val cacheKey = ConfigCacheKey(
            gameId = gameId,
            gpu = gpu.orEmpty().trim().lowercase(Locale.ENGLISH),
            sort = sort,
            page = normalizedPage,
            limit = normalizedLimit,
            deviceIds = listOfNotNull(validDeviceId),
            compatibility = null,
        )
        configPageCache.get(cacheKey)?.let { return it }

        val urlBuilder = endpoint("api/compatibility")
            .addQueryParameter("gameId", gameId.toString())
            .addQueryParameter("sort", sort.apiValue)
            .addQueryParameter("dir", "desc")
            .addQueryParameter("page", normalizedPage.toString())
            .addQueryParameter("limit", normalizedLimit.toString())
        if (validDeviceId != null) {
            urlBuilder.addQueryParameter("deviceId", validDeviceId.toString())
        } else {
            gpu?.trim()?.takeIf { it.isNotEmpty() }?.let {
                urlBuilder.addQueryParameter("gpu", it)
            }
        }
        return parseConfigPage(execute(urlBuilder.build().toString())).also {
            configPageCache.put(cacheKey, it)
        }
    }

    // Ignyx Play: our own Mali base (IgnyxCloud), never the old public service.
    private fun endpoint(path: String) = (baseUrl ?: IgnyxCloud.apiBase()
        ?: throw CommunityConfigApiException("Ignyx Cloud is not set up yet"))
        .toHttpUrlOrNull()
        ?.newBuilder()
        ?.addPathSegments(path)
        ?: throw CommunityConfigApiException("Invalid compatibility API URL")

    private fun execute(url: String): String {
        val request = Request.Builder().url(url).get().build()
        requestThrottle.awaitPermit()
        try {
            return client.newCall(request).execute().use { response ->
                val body = readBoundedBody(response.body)
                if (!response.isSuccessful) {
                    if (response.code == 429) {
                        val retryAfterMillis = parseCommunityRetryAfterMillis(
                            response.header("Retry-After"),
                        )
                            ?: DEFAULT_RATE_LIMIT_COOLDOWN_MILLIS
                        requestThrottle.postpone(retryAfterMillis)
                    }
                    throw CommunityConfigApiException(
                        message = parseErrorMessage(body)
                            .ifBlank { "Compatibility service returned HTTP ${response.code}" },
                        statusCode = response.code,
                    )
                }
                body
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: CommunityConfigApiException) {
            throw error
        } catch (error: IOException) {
            throw CommunityConfigApiException("Unable to reach the compatibility service", cause = error)
        }
    }

    private fun readBoundedBody(body: okhttp3.ResponseBody?): String {
        body ?: return ""
        if (body.contentLength() > MAX_RESPONSE_BYTES) {
            throw CommunityConfigApiException("Compatibility response is too large")
        }
        val source = body.source()
        source.request(MAX_RESPONSE_BYTES + 1)
        if (source.buffer.size > MAX_RESPONSE_BYTES) {
            throw CommunityConfigApiException("Compatibility response is too large")
        }
        return source.readString(Charsets.UTF_8)
    }

    private fun parseGames(body: String): List<CommunityGame> {
        return try {
            val games = JSONObject(body).optJSONArray("games") ?: JSONArray()
            buildList {
                for (index in 0 until games.length()) {
                    val game = games.optJSONObject(index) ?: continue
                    val id = game.optInt("id", 0)
                    val name = game.cleanString("name")
                    if (id > 0 && name.isNotEmpty()) add(CommunityGame(id, name))
                }
            }
        } catch (error: Exception) {
            throw CommunityConfigApiException("Invalid game search response", cause = error)
        }
    }

    private fun parseDevices(body: String): List<CommunityConfigDevice> {
        return try {
            val devices = JSONObject(body).optJSONArray("devices") ?: JSONArray()
            buildList {
                for (index in 0 until devices.length()) {
                    parseDevice(devices.optJSONObject(index))
                        ?.takeIf { it.id > 0 }
                        ?.let(::add)
                }
            }
        } catch (error: Exception) {
            throw CommunityConfigApiException("Invalid device response", cause = error)
        }
    }

    private fun parseConfigPage(body: String): CommunityConfigPage {
        return try {
            val root = JSONObject(body)
            val runsJson = root.optJSONArray("runs") ?: JSONArray()
            val rawRunCount = runsJson.length()
            val runs = buildList {
                for (index in 0 until runsJson.length()) {
                    parseRun(runsJson.optJSONObject(index))?.let(::add)
                }
            }
            val page = root.optInt("page", 0).coerceAtLeast(0)
            val pageSize = root.optInt("pageSize", rawRunCount).coerceAtLeast(rawRunCount).coerceAtLeast(1)
            val total = root.optInt("total", rawRunCount).coerceAtLeast(rawRunCount)
            CommunityConfigPage(
                runs = runs,
                total = total,
                page = page,
                hasMore = rawRunCount > 0 && (page + 1L) * pageSize < total,
            )
        } catch (error: CommunityConfigApiException) {
            throw error
        } catch (error: Exception) {
            throw CommunityConfigApiException("Invalid compatibility response", cause = error)
        }
    }

    private fun parseRun(run: JSONObject?): CommunityConfigRun? {
        run ?: return null
        val id = run.optLong("id", 0L)
        if (id <= 0) return null
        val configObject = when (val value = run.opt("configs")) {
            is JSONObject -> value
            is String -> runCatching { JSONObject(value) }.getOrNull()
            else -> null
        } ?: return null
        val config = runCatching {
            Json.parseToJsonElement(configObject.toString()).jsonObject
        }.getOrNull() ?: return null
        val safeConfig = sanitizeCommunityConfig(config)
        if (!isValidCommunityConfig(safeConfig)) return null
        return CommunityConfigRun(
            id = id,
            rating = run.optInt("rating", 0).coerceIn(0, 5),
            averageFps = if (run.isNull("avgFps")) null else run.optDouble("avgFps").takeIf { it.isFinite() },
            tags = run.optJSONArray("tags").toStringList(),
            notes = run.cleanString("notes", MAX_NOTES_CHARS),
            config = safeConfig,
            createdAt = run.cleanString("createdAt"),
            appVersion = run.cleanString("appVersion"),
            sessionLengthSeconds = parseSessionLength(run, configObject),
            gameStore = parseGameStore(run, configObject),
            device = parseDevice(run.optJSONObject("device"), run.optInt("deviceId", 0))
                ?: CommunityConfigDevice(0, "", "", "", ""),
        )
    }

    private fun parseSessionLength(run: JSONObject, config: JSONObject): Long? {
        val sessionMetadata = config.optJSONObject("sessionMetadata")
        return sequenceOf(
            run.optPositiveLong("sessionLengthSec"),
            run.optPositiveLong("session_length_sec"),
            sessionMetadata?.optPositiveLong("sessionLengthSec"),
            sessionMetadata?.optPositiveLong("session_length_sec"),
        ).filterNotNull().firstOrNull()
    }

    private fun parseGameStore(run: JSONObject, config: JSONObject): String {
        val explicitStore = sequenceOf("gameStore", "game_store", "store")
            .map { run.cleanString(it) }
            .firstOrNull { it.isNotEmpty() }
        return normalizeCommunityGameStore(explicitStore.orEmpty()).ifEmpty {
            inferCommunityGameStore(config.cleanString("id"))
        }
    }

    private fun parseDevice(device: JSONObject?, fallbackId: Int = 0): CommunityConfigDevice? {
        device ?: return null
        val id = device.optInt("id", fallbackId)
        val model = device.cleanString("model")
        if (model.isEmpty()) return null
        return CommunityConfigDevice(
            id = id,
            model = model,
            gpu = device.cleanString("gpu"),
            androidVersion = device.cleanString("androidVer"),
            soc = device.cleanString("soc"),
        )
    }

    private fun parseErrorMessage(body: String): String {
        return runCatching {
            val root = JSONObject(body)
            when (val error = root.opt("error")) {
                is JSONObject -> error.optString("message")
                is String -> error
                else -> root.optString("message")
            }
        }.getOrDefault("").trim().take(MAX_METADATA_CHARS)
    }
}

internal fun parseCommunityRetryAfterMillis(
    value: String?,
    nowEpochMillis: Long = System.currentTimeMillis(),
): Long? {
    val normalized = value?.trim().orEmpty()
    if (normalized.isEmpty()) return null

    normalized.toLongOrNull()?.takeIf { it > 0L }?.let { seconds ->
        return TimeUnit.SECONDS.toMillis(seconds.coerceAtMost(60L))
    }

    val retryAtMillis = runCatching {
        ZonedDateTime.parse(normalized, DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant()
            .toEpochMilli()
    }.getOrNull() ?: return null
    return (retryAtMillis - nowEpochMillis)
        .takeIf { it > 0L }
        ?.coerceIn(1_000L, MAX_RATE_LIMIT_COOLDOWN_MILLIS)
}

internal fun selectCommunityGame(query: String, games: List<CommunityGame>): CommunityGame? {
    if (games.isEmpty()) return null
    val normalizedQuery = normalizeCommunityGameName(query)
    return games.firstOrNull { normalizeCommunityGameName(it.name) == normalizedQuery }
}

internal fun communityDeviceQuery(manufacturer: String, model: String): String {
    val cleanManufacturer = manufacturer.trim()
    val cleanModel = model.trim()
    if (cleanManufacturer.isEmpty()) return cleanModel
    if (cleanModel.startsWith(cleanManufacturer, ignoreCase = true)) return cleanModel
    return "$cleanManufacturer $cleanModel".trim()
}

internal fun selectCommunityDevices(
    devices: List<CommunityConfigDevice>,
    manufacturer: String,
    model: String,
    currentGpu: String,
    androidVersion: String,
): List<CommunityConfigDevice> {
    val canonicalGpu = canonicalCommunityGpu(currentGpu)
    val canonicalAndroid = canonicalCommunityAndroid(androidVersion)
    val fullModel = canonicalCommunityDeviceModel(communityDeviceQuery(manufacturer, model))
    val shortModel = canonicalCommunityDeviceModel(model)
    return devices
        .asSequence()
        .filter { device ->
            val candidate = canonicalCommunityDeviceModel(device.model)
            candidate == fullModel || candidate == shortModel
        }
        .filter { device ->
            val deviceGpu = canonicalCommunityGpu(device.gpu)
            canonicalGpu.isEmpty() || deviceGpu.isEmpty() || deviceGpu == canonicalGpu
        }
        .distinctBy { it.id }
        .sortedWith(
            compareByDescending<CommunityConfigDevice> {
                canonicalGpu.isNotEmpty() && canonicalCommunityGpu(it.gpu) == canonicalGpu
            }.thenByDescending {
                canonicalAndroid.isNotEmpty() && canonicalCommunityAndroid(it.androidVersion) == canonicalAndroid
            }.thenByDescending { it.id },
        )
        .toList()
}

internal fun communityConfigMatchType(currentGpu: String, configGpu: String): String {
    val current = canonicalCommunityGpu(currentGpu)
    val candidate = canonicalCommunityGpu(configGpu)
    val currentCompatibility = communityGpuCompatibility(currentGpu)
    val candidateCompatibility = communityGpuCompatibility(configGpu)
    return when {
        current.isNotEmpty() && current == candidate -> "exact_gpu_match"
        currentCompatibility == candidateCompatibility &&
            currentCompatibility == CommunityGpuCompatibility.MALI &&
            communityMaliFamily(currentGpu) == communityMaliFamily(configGpu) -> "gpu_family_match"
        else -> "fallback_match"
    }
}

internal fun communityGpuCompatibility(value: String): CommunityGpuCompatibility {
    return when (val gpu = canonicalCommunityGpu(value)) {
        "" -> CommunityGpuCompatibility.UNKNOWN
        else -> when {
            gpu.matches(Regex("adreno:[67][0-9]{2}")) -> CommunityGpuCompatibility.ADRENO_STANDARD
            gpu == "adreno:a12" || gpu.matches(Regex("adreno:8[3-5][0-9]")) -> {
                CommunityGpuCompatibility.ADRENO_ELITE
            }
            gpu.matches(Regex("arm:[a-z]\\d+")) -> CommunityGpuCompatibility.MALI
            else -> CommunityGpuCompatibility.OTHER
        }
    }
}

/**
 * Mali generation family, e.g. Mali-G720 / G715 / G710 -> "arm:g7__" (one "_" per further digit, as in
 * SQL LIKE), so the old Mali-G71 or G76 never count as the same family as the G720. Null for non-Mali GPUs.
 */
internal fun communityMaliFamily(value: String): String? {
    val gpu = canonicalCommunityGpu(value)
    return Regex("^arm:([a-z])(\\d)(\\d*)$").find(gpu)?.let {
        "arm:${it.groupValues[1]}${it.groupValues[2]}" + "_".repeat(it.groupValues[3].length.coerceAtMost(3))
    }
}

internal fun normalizeCommunityGameStore(value: String): String {
    val normalized = value.lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]+"), "")
    return when (normalized) {
        "steam" -> "steam"
        "epic", "epicgames", "epicgamesstore" -> "epic"
        "gog", "gogcom" -> "gog"
        "amazon", "amazongames" -> "amazon"
        "custom", "customgame" -> "custom"
        else -> value.trim().take(MAX_METADATA_CHARS)
    }
}

private fun inferCommunityGameStore(configId: String): String {
    val normalized = configId.uppercase(Locale.ENGLISH)
    return when {
        normalized.startsWith("STEAM_") -> "steam"
        normalized.startsWith("EPIC_") -> "epic"
        normalized.startsWith("GOG_") -> "gog"
        normalized.startsWith("AMAZON_") -> "amazon"
        normalized.startsWith("CUSTOM_GAME_") -> "custom"
        else -> ""
    }
}

internal fun canonicalCommunityGpu(value: String): String {
    val cleaned = value
        .lowercase(Locale.ENGLISH)
        .replace("(tm)", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    if (cleaned.isEmpty()) return ""
    if (cleaned.contains("unknown") || cleaned == "n/a") return ""

    Regex("\\badreno[ -]*([a-z]?\\d+)\\b").find(cleaned)?.let {
        return "adreno:${it.groupValues[1]}"
    }
    Regex("\\b(mali|immortalis)[ -]*([a-z]\\d+)\\b").find(cleaned)?.let {
        return "arm:${it.groupValues[2]}"
    }
    Regex("\\bxclipse[ -]*(\\d+)\\b").find(cleaned)?.let {
        return "xclipse:${it.groupValues[1]}"
    }
    return cleaned.replace(Regex("[^a-z0-9]+"), "")
}

private fun normalizeCommunityGameName(value: String): String = value
    .lowercase(Locale.ENGLISH)
    .replace(Regex("[^a-z0-9]+"), " ")
    .trim()
    .replace(Regex("\\s+"), " ")

private fun canonicalCommunityAndroid(value: String): String = value
    .lowercase(Locale.ENGLISH)
    .replace("android", "")
    .trim()

private fun canonicalCommunityDeviceModel(value: String): String = value
    .lowercase(Locale.ENGLISH)
    .replace(Regex("[^a-z0-9]+"), "")

// Ignyx Play: the same limits as the Ignyx Cloud server (cloud/src/worker.js FIELDS).
private val communitySafeValue = Regex("[A-Za-z0-9 ._,=:;+|\\-]*")
private val communityWordValue = Regex("[A-Za-z0-9._\\-]*")
private val communityBoolValue = Regex("true|false")
private val communityFieldRules: Map<String, Pair<Int, Regex>> = mapOf(
    "graphicsDriver" to (64 to communityWordValue),
    "graphicsDriverVersion" to (64 to communityWordValue),
    "graphicsDriverConfig" to (4096 to communitySafeValue),
    "dxwrapper" to (32 to communityWordValue),
    "dxwrapperConfig" to (1024 to communitySafeValue),
    "startupSelection" to (4 to Regex("\\d*")),
    "box64Version" to (64 to communityWordValue),
    "box64Preset" to (64 to communityWordValue),
    "containerVariant" to (8 to Regex("bionic|glibc", RegexOption.IGNORE_CASE)),
    "wineVersion" to (64 to communityWordValue),
    "emulator" to (32 to communityWordValue),
    "fexcoreVersion" to (64 to communityWordValue),
    "fexcoreTSOMode" to (32 to communityWordValue),
    "fexcoreX87Mode" to (32 to communityWordValue),
    "fexcoreMultiBlock" to (32 to communityWordValue),
    "fexcorePreset" to (64 to communityWordValue),
    "useLegacyDRM" to (5 to communityBoolValue),
    "launchRealSteam" to (5 to communityBoolValue),
    "launchBionicSteam" to (5 to communityBoolValue),
    "steamOfflineMode" to (5 to communityBoolValue),
    "suspendPolicy" to (32 to communityWordValue),
    "cpuList" to (64 to Regex("[0-9,]*")),
    "cpuListWoW64" to (64 to Regex("[0-9,]*")),
    "audioDriver" to (32 to communityWordValue),
    "wincomponents" to (1024 to Regex("[A-Za-z0-9_=,.\\-]*")),
    "videoMemorySize" to (6 to Regex("\\d*")),
)

private val communityConfigAllowedKeys = setOf(
    "graphicsDriver",
    "graphicsDriverVersion",
    "graphicsDriverConfig",
    "dxwrapper",
    "dxwrapperConfig",
    "startupSelection",
    "box64Version",
    "box64Preset",
    "containerVariant",
    "wineVersion",
    "emulator",
    "fexcoreVersion",
    "fexcoreTSOMode",
    "fexcoreX87Mode",
    "fexcoreMultiBlock",
    "fexcorePreset",
    "useLegacyDRM",
    "launchRealSteam",
    "launchBionicSteam",
    "steamOfflineMode",
    "suspendPolicy",
    "cpuList",
    "cpuListWoW64",
    "audioDriver",
    "wincomponents",
    "videoMemorySize",
    "execArgs",
    "envVars",
)

private val communityEnvironmentNamePattern = Regex("[A-Za-z_][A-Za-z0-9_]*")

private val protectedCommunityEnvironmentNames = setOf(
    "ANDROID_ALSA_SERVER",
    "ANDROID_SYSVSHM_SERVER",
    "BOX64_BASH",
    "BOX64_PATH",
    "BOX86_BASH",
    "BOX86_PATH",
    "GUEST_PROGRAM_LAUNCHER_COMMAND",
    "HOME",
    "PATH",
    "PREFIX",
    "PROOT_LOADER",
    "PROOT_TMP_DIR",
    "TMPDIR",
    "WINELOADER",
    "WINEDLLPATH",
    "WINEPATH",
    "WINEPREFIX",
    "WINESERVER",
)

private fun isProtectedCommunityEnvironmentName(name: String): Boolean {
    val normalized = name.uppercase(Locale.ENGLISH)
    return normalized in protectedCommunityEnvironmentNames ||
        normalized.startsWith("LD_") ||
        normalized.startsWith("DYLD_") ||
        normalized.startsWith("BOX64_LD_") ||
        normalized.startsWith("BOX86_LD_")
}

// Ignyx Play: same allowlist as the Ignyx Cloud server. Only tuning knobs for the graphics and
// CPU layers; nothing that names a file, folder, library, loader or program to run.
private val communityEnvironmentPrefixes = listOf("DXVK_", "VKD3D_", "BOX64_", "FEX_", "MESA_", "ZINK_", "GALLIUM_")
private val communityEnvironmentExact = setOf(
    "WINEESYNC", "WINEFSYNC", "WINEDLLOVERRIDES", "WINEDEBUG", "WINE_DISABLE_FULLSCREEN_HACK",
)
private val communityEnvironmentBanned = Regex(
    "(_PATH|_FILE|_DIR|_DIRS|_LIB|_LIBRARY|_LOG|_CONFIG_FILE|_ICD|_LAYER|_LAYERS|_TRACE|_DUMP)$|LD_|PRELOAD|_BASH$|_EXEC|_SHADER_CACHE" +
        // Box64 reads more variables from BOX64_ENV / BOX64_ENVn and rc files; block those doors too.
        "|_ENV\\d*$|_ARGS$|LIBS$|RCFILE|ROOTFS|THUNK|_LOCATION$|_OVERRIDE$",
)
private val communityEnvironmentBadValue = Regex("LD_|PRELOAD|ICD", RegexOption.IGNORE_CASE)
private val communityEnvironmentStrictName = Regex("[A-Z][A-Z0-9_]{1,63}")
private val communityEnvironmentValue = Regex("[A-Za-z0-9_.,=:+\\-]{0,256}")
private val communityDllOverridesValue = Regex("[A-Za-z0-9_,=;.*\\-]{0,256}")

internal fun sanitizeCommunityEnvironmentVariables(value: String): String {
    if (value.length > 2048) return ""
    val environmentVariables = EnvVars(value)
    val sanitized = EnvVars()
    var accepted = 0
    for (name in environmentVariables) {
        val variableValue = environmentVariables.get(name)
        if (accepted >= 32) break
        if (!communityEnvironmentNamePattern.matches(name) ||
            !communityEnvironmentStrictName.matches(name) ||
            isProtectedCommunityEnvironmentName(name) ||
            communityEnvironmentBanned.containsMatchIn(name) ||
            !(name in communityEnvironmentExact || communityEnvironmentPrefixes.any { name.startsWith(it) })
        ) {
            continue
        }
        val valuePattern = if (name == "WINEDLLOVERRIDES") communityDllOverridesValue else communityEnvironmentValue
        if (!valuePattern.matches(variableValue)) continue
        if (communityEnvironmentBadValue.containsMatchIn(variableValue)) continue
        sanitized.put(name, variableValue)
        accepted++
    }
    return sanitized.toString()
}

private val communityLaunchArguments = Regex("([+\\-][A-Za-z0-9_.=+\\-]*( [+\\-][A-Za-z0-9_.=+\\-]*)*)?")

internal fun sanitizeCommunityConfig(config: JsonObject): JsonObject = JsonObject(
    buildMap {
        config.forEach { (key, value) ->
            if (key !in communityConfigAllowedKeys || value !is JsonPrimitive) return@forEach
            val content = value.contentOrNull ?: return@forEach
            if (content.length > MAX_CONFIG_VALUE_CHARS) return@forEach
            if (key != "envVars" && key != "graphicsDriverConfig" && content.length > 1024) return@forEach
            if (content.any { it.code < 0x20 || it == '\u007f' }) return@forEach

            when (key) {
                "execArgs" -> content.trim()
                    .takeIf { it.length <= 128 && communityLaunchArguments.matches(it) }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { put(key, JsonPrimitive(it)) }
                "envVars" -> sanitizeCommunityEnvironmentVariables(content)
                    .takeIf { it.isNotEmpty() }
                    ?.let { put(key, JsonPrimitive(it)) }
                else -> communityFieldRules[key]
                    ?.takeIf { (maxLength, pattern) -> content.trim().length <= maxLength && pattern.matches(content.trim()) }
                    ?.let { put(key, JsonPrimitive(content.trim())) }
            }
        }
    },
)

internal fun isSafeCommunityExecutablePath(path: String): Boolean {
    if (path.isEmpty() || path.length > MAX_LAUNCH_ARGUMENT_CHARS) return false
    if (path.any { it.code < 0x20 || it == '\u007f' }) return false
    if (path.startsWith("/") || path.startsWith("\\") || path.contains(':')) return false
    return path.split('/', '\\').none { it == ".." }
}

internal fun prepareCommunityConfigForApply(
    config: JsonObject,
    applyLaunchArguments: Boolean,
    applyEnvironmentVariables: Boolean,
): JsonObject = JsonObject(
    sanitizeCommunityConfig(config).filterKeys { key ->
        (key != "execArgs" || applyLaunchArguments) &&
            (key != "envVars" || applyEnvironmentVariables)
    },
)

internal fun isValidCommunityConfig(
    config: JsonObject,
    allowGlibc: Boolean = !BuildConfig.MODERN_ANDROID,
): Boolean {
    fun value(key: String) = (config[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    val variant = value("containerVariant")
    if (!variant.equals(Container.BIONIC, ignoreCase = true) &&
        !variant.equals(Container.GLIBC, ignoreCase = true)
    ) {
        return false
    }
    if (!allowGlibc && variant.equals(Container.GLIBC, ignoreCase = true)) return false
    if (!variant.equals(Container.GLIBC, ignoreCase = true) && value("wineVersion").isEmpty()) return false
    return value("dxwrapper").isNotEmpty() && value("dxwrapperConfig").isNotEmpty()
}

internal fun sortCommunityRuns(
    runs: List<CommunityConfigRun>,
    sort: CommunityConfigSort,
): List<CommunityConfigRun> {
    fun CommunityConfigRun.createdAtMillis(): Long = runCatching {
        OffsetDateTime.parse(createdAt).toInstant().toEpochMilli()
    }.getOrDefault(Long.MIN_VALUE)

    val comparator = when (sort) {
        CommunityConfigSort.HIGHEST_RATED -> compareByDescending<CommunityConfigRun> { it.rating }
            .thenByDescending { it.createdAtMillis() }
            .thenByDescending { it.id }
        CommunityConfigSort.NEWEST -> compareByDescending<CommunityConfigRun> { it.createdAtMillis() }
            .thenByDescending { it.id }
    }
    return runs.sortedWith(comparator)
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until minOf(length(), MAX_TAGS)) {
            if (isNull(index)) continue
            optString(index).trim().take(MAX_TAG_CHARS).takeIf { it.isNotEmpty() }?.let(::add)
        }
    }
}

private fun JSONObject.cleanString(key: String, maxLength: Int = MAX_METADATA_CHARS): String {
    if (isNull(key)) return ""
    return optString(key).trim().take(maxLength)
}

private fun JSONObject.optPositiveLong(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    return when (val value = opt(key)) {
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }?.takeIf { it > 0 }
}
