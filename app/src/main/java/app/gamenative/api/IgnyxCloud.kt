package app.gamenative.api

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.gamenative.utils.Net
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import timber.log.Timber

/**
 * Ignyx Cloud: the shared base of Mali game settings (our own free Cloudflare server).
 *
 * - The server address is not baked into the app: CI publishes it as cloud.json on the
 *   ignyx-play release, and only a https://ignyx-cloud.<name>.workers.dev address is accepted.
 * - Reading settings needs no account. Sharing needs the optional yompix account
 *   (the same one as on the site and in «Друзья"). The account key is stored encrypted with a
 *   key from the Android Keystore that never leaves the phone.
 * - Nothing about Steam (login, tokens, saves) is ever sent here.
 */
object IgnyxCloud {
    private const val TAG = "IgnyxCloud"
    private const val CLOUD_JSON =
        "https://github.com/Yompix/yompix.github.io/releases/download/ignyx-play/cloud.json"
    private val API_PATTERN = Regex("^https://ignyx-cloud\\.[a-z0-9-]{1,63}\\.workers\\.dev$")
    private const val REFRESH_MS = 6 * 60 * 60 * 1000L
    private const val FAIL_RETRY_MS = 10 * 60 * 1000L

    const val YOMPIX_API = "https://office-dreams-production.up.railway.app/api/site/"
    const val YOMPIX_SITE_LOGIN = "https://yompix.github.io/studio/?login="
    const val YOMPIX_BOT_LOGIN = "https://t.me/officedream1_bot?start=login_"
    private val LOGIN_TOKEN = Regex("^[A-Za-z0-9_-]{22}$")
    private val ACCOUNT_ID = Regex("^[A-Za-z0-9_-]{12}$")
    private val ACCOUNT_KEY = Regex("^[A-Za-z0-9_-]{8,200}$")

    private const val KEY_ALIAS = "ignyx_cloud_account"
    private const val PREFS = "ignyx_cloud"

    private lateinit var appContext: Context
    private val prefs: SharedPreferences? get() =
        if (::appContext.isInitialized) appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) else null

    /** Short timeouts: the base is a nice-to-have and must never hold up a game start. */
    val http: OkHttpClient by lazy {
        Net.http.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Volatile private var lastFailAt = 0L

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    // ---------------------------------------------------------------- server address

    /** Cached address, or null when the base has not been set up yet. Never blocks. */
    fun cachedApiBase(): String? = prefs?.getString("api", null)?.takeIf { API_PATTERN.matches(it) }

    /** The base address; refreshes cloud.json now and then. Call off the main thread. */
    fun apiBase(): String? {
        val p = prefs ?: return null
        val cached = cachedApiBase()
        val age = System.currentTimeMillis() - p.getLong("api_at", 0L)
        if (cached != null && age in 0..REFRESH_MS) return cached
        if (System.currentTimeMillis() - lastFailAt < FAIL_RETRY_MS) return cached
        return try {
            val request = Request.Builder().url(CLOUD_JSON).get().build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    // 404 = the base was not set up yet (no Cloudflare keys); that is normal.
                    lastFailAt = System.currentTimeMillis()
                    return cached
                }
                val text = response.body?.source()?.let { src ->
                    src.request(4096)
                    src.buffer.readUtf8(minOf(src.buffer.size, 4096))
                }.orEmpty()
                val api = JSONObject(text).optString("api").trim().trimEnd('/')
                if (!API_PATTERN.matches(api)) {
                    Timber.tag(TAG).w("cloud.json has an address we don't accept")
                    lastFailAt = System.currentTimeMillis()
                    return cached
                }
                p.edit().putString("api", api).putLong("api_at", System.currentTimeMillis()).apply()
                api
            }
        } catch (e: Exception) {
            lastFailAt = System.currentTimeMillis()
            Timber.tag(TAG).d("cloud.json not reachable: ${e.message}")
            cached
        }
    }

    fun endpoint(path: String): String? = apiBase()?.let { "$it/${path.trimStart('/')}" }

    /** True once our server is set up. Until then sharing, ratings and sign-in stay hidden (no dead buttons). */
    val serverReady: Boolean get() = cachedApiBase() != null

    // ---------------------------------------------------------------- yompix account

    val isSignedIn: Boolean get() = prefs?.getString("acct_id", null) != null

    /** "Bearer id.key" for our base, or null when not signed in or the key can't be read. */
    fun authHeader(): String? {
        val p = prefs ?: return null
        val id = p.getString("acct_id", null)?.takeIf { ACCOUNT_ID.matches(it) } ?: return null
        val key = p.getString("acct_key", null)?.let { decrypt(it) }?.takeIf { ACCOUNT_KEY.matches(it) }
        if (key == null) {
            signOut()
            return null
        }
        return "Bearer $id.$key"
    }

    fun signOut() {
        prefs?.edit()?.remove("acct_id")?.remove("acct_key")?.apply()
    }

    /** Starts a device login. Returns the one-time token to show / open, or null. */
    suspend fun startLogin(): String? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(YOMPIX_API + "login")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(request).execute().use { r ->
                val j = JSONObject(r.body?.string().orEmpty().take(4096))
                j.optString("token").takeIf { j.optBoolean("ok") && LOGIN_TOKEN.matches(it) }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).d("login start failed: ${e.message}")
            null
        }
    }

    enum class LoginState { WAITING, DONE, EXPIRED, OFFLINE }

    /** Checks a started login once. On DONE the account is saved (encrypted). */
    suspend fun pollLogin(token: String): LoginState = withContext(Dispatchers.IO) {
        if (!LOGIN_TOKEN.matches(token)) return@withContext LoginState.EXPIRED
        try {
            val request = Request.Builder().url(YOMPIX_API + "login/" + token).get().build()
            http.newCall(request).execute().use { r ->
                val j = JSONObject(r.body?.string().orEmpty().take(8192))
                if (!j.optBoolean("ok")) return@withContext LoginState.EXPIRED
                if (j.optString("state") != "done") return@withContext LoginState.WAITING
                val id = j.optString("id")
                val key = j.optString("key")
                if (!ACCOUNT_ID.matches(id) || !ACCOUNT_KEY.matches(key)) return@withContext LoginState.EXPIRED
                val sealed = encrypt(key) ?: return@withContext LoginState.EXPIRED
                prefs?.edit()?.putString("acct_id", id)?.putString("acct_key", sealed)?.apply()
                LoginState.DONE
            }
        } catch (e: Exception) {
            LoginState.OFFLINE
        }
    }

    // ---------------------------------------------------------------- report a bad entry

    sealed class Result {
        object Ok : Result()
        object NeedLogin : Result()
        object NotSetUp : Result()
        data class Failed(val code: String) : Result()
    }

    suspend fun reportRun(runId: Long): Result = withContext(Dispatchers.IO) {
        val url = endpoint("api/runs/$runId/report") ?: return@withContext Result.NotSetUp
        val auth = authHeader() ?: return@withContext Result.NeedLogin
        try {
            val request = Request.Builder().url(url)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .header("Authorization", auth)
                .build()
            http.newCall(request).execute().use { r ->
                when {
                    r.isSuccessful -> Result.Ok
                    r.code == 401 -> { signOut(); Result.NeedLogin }
                    else -> Result.Failed(r.code.toString())
                }
            }
        } catch (e: Exception) {
            Result.Failed("offline")
        }
    }

    // ---------------------------------------------------------------- Keystore sealing

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    } catch (e: Exception) {
        Timber.tag(TAG).w("could not seal the account key")
        null
    }

    private fun decrypt(sealed: String): String? = try {
        val (iv, ct) = sealed.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        String(c.doFinal(ct), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }
}
