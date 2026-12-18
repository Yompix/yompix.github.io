package app.gamenative.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/** Sends one game run (rating + the game's settings) to our own Mali base, Ignyx Cloud. */
object GameRunApi {

    enum class Outcome { OK, NEED_LOGIN, NOT_SET_UP, RATE_LIMITED, FAILED }

    suspend fun submit(
        gameName: String,
        deviceModel: String,
        deviceManufacturer: String,
        gpuName: String,
        socName: String?,
        androidVersion: String,
        appVersion: String,
        configs: JSONObject,
        rating: Int,
        tags: List<String>,
        notes: String?,
        avgFps: Float?,
        sessionLengthSec: Int?,
        gameStore: String = "steam",
        fixedCrashSig: String? = null,
    ): Outcome = withContext(Dispatchers.IO) {
        val url = IgnyxCloud.endpoint("api/game-run") ?: return@withContext Outcome.NOT_SET_UP
        val auth = IgnyxCloud.authHeader() ?: return@withContext Outcome.NEED_LOGIN

        // Only the allowlisted settings leave the phone (no paths, drives, programs or
        // loader variables), the same list the base accepts.
        val cleanConfig = runCatching {
            JSONObject(sanitizeCommunityConfig(Json.parseToJsonElement(configs.toString()).jsonObject).toString())
        }.getOrElse { JSONObject() }

        val body = JSONObject().apply {
            put("gameName", gameName.take(200))
            put("deviceModel", deviceModel.take(64))
            put("deviceManufacturer", deviceManufacturer.take(64))
            put("gpuName", gpuName.take(96))
            put("socName", socName?.take(64))
            put("androidVersion", androidVersion.take(16))
            put("appVersion", appVersion.take(32))
            put("gameStore", gameStore.take(16))
            put("configs", cleanConfig)
            put("rating", rating)
            put("tags", JSONArray(tags.take(8)))
            put("notes", notes?.take(200))
            if (avgFps != null) put("avgFps", avgFps.toDouble()) else put("avgFps", JSONObject.NULL)
            if (sessionLengthSec != null) put("sessionLengthSec", sessionLengthSec) else put("sessionLengthSec", JSONObject.NULL)
            fixedCrashSig?.takeIf { Regex("^[a-z0-9_]{3,40}$").matches(it) }?.let { put("fixedCrashSig", it) }
        }

        try {
            val request = Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .header("Authorization", auth)
                .build()
            IgnyxCloud.http.newCall(request).execute().use { r ->
                when {
                    r.isSuccessful -> Outcome.OK
                    r.code == 401 -> {
                        IgnyxCloud.signOut()
                        Outcome.NEED_LOGIN
                    }
                    r.code == 429 -> Outcome.RATE_LIMITED
                    else -> {
                        Timber.tag("GameRunApi").w("game-run HTTP ${r.code}")
                        Outcome.FAILED
                    }
                }
            }
        } catch (e: Exception) {
            Timber.tag("GameRunApi").w("game-run failed: ${e.message}")
            Outcome.FAILED
        }
    }
}
