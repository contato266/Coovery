package com.arflix.tv.data.repository

import com.arflix.tv.data.model.StreamSource
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Asks coovery.com.br for the video URL registered in the WordPress plugin.
 * The site only answers when the Firebase account is signed in.
 *
 * The lookup is capped so playback can start within about two seconds: the
 * Firebase token is reused and one request is shared by parallel callers.
 * A hit is kept only long enough for the details screen and the player to
 * share that opening. The next viewing asks the site again, because a stored
 * link is often already spent and then the player sits until the startup
 * timeout.
 */
@Singleton
class CooveryFontesRepository @Inject constructor(
    okHttpClient: OkHttpClient
) {
    private val fastClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(1, TimeUnit.SECONDS)
        .readTimeout(1, TimeUnit.SECONDS)
        .writeTimeout(1, TimeUnit.SECONDS)
        .callTimeout(1_200, TimeUnit.MILLISECONDS)
        .build()

    /** Used when the link already failed to open. A fresh URL is worth waiting for. */
    private val recoveryClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private val cache = ConcurrentHashMap<String, CachedStreams>()
    private val gates = ConcurrentHashMap<String, Mutex>()

    @Volatile
    private var tokenCache: CachedToken? = null

    suspend fun movie(tmdbId: Int?, forceRefresh: Boolean = false): List<StreamSource> =
        load("movie", tmdbId, null, null, forceRefresh)

    suspend fun episode(tmdbId: Int?, season: Int, episode: Int, forceRefresh: Boolean = false): List<StreamSource> =
        load("series", tmdbId, season, episode, forceRefresh)

    fun forget(type: String, tmdbId: Int?, season: Int?, episode: Int?) {
        if (tmdbId == null || tmdbId <= 0) return
        cache.remove(cacheKey(type, tmdbId, season, episode))
    }

    private suspend fun load(
        type: String,
        tmdbId: Int?,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean
    ): List<StreamSource> {
        if (tmdbId == null || tmdbId <= 0) return emptyList()
        if (type == "series" && (season == null || season < 1 || episode == null || episode < 1)) {
            return emptyList()
        }
        val key = cacheKey(type, tmdbId, season, episode)
        if (forceRefresh) cache.remove(key)
        if (!forceRefresh) fresh(key)?.let { return it }
        val gate = gates.getOrPut(key) { Mutex() }
        return gate.withLock {
            if (!forceRefresh) fresh(key)?.let { return@withLock it }
            val budget = if (forceRefresh) RECOVERY_BUDGET_MS else LOOKUP_BUDGET_MS
            val result = withTimeoutOrNull(budget) {
                withContext(Dispatchers.IO) { fetch(type, tmdbId, season, episode, patient = forceRefresh) }
            }
            if (result != null) {
                val ttl = if (result.isEmpty()) EMPTY_TTL_MS else HIT_TTL_MS
                cache[key] = CachedStreams(System.currentTimeMillis() + ttl, result)
            }
            result.orEmpty()
        }
    }

    private fun cacheKey(type: String, tmdbId: Int, season: Int?, episode: Int?): String =
        "$type:$tmdbId:${season ?: 0}:${episode ?: 0}"

    private fun fresh(key: String): List<StreamSource>? {
        val entry = cache[key] ?: return null
        if (entry.expiresAtMs <= System.currentTimeMillis()) {
            cache.remove(key, entry)
            return null
        }
        return entry.streams
    }

    private suspend fun fetch(
        type: String,
        tmdbId: Int,
        season: Int?,
        episode: Int?,
        patient: Boolean
    ): List<StreamSource>? {
        val token = firebaseToken(forceRefresh = false) ?: return emptyList()
        val first = request(token, type, tmdbId, season, episode, patient)
        if (first is PluginHttp.Failed) return null
        if (first !is PluginHttp.Unauthorized) return first.streams
        tokenCache = null
        val refreshed = firebaseToken(forceRefresh = true) ?: return emptyList()
        val second = request(refreshed, type, tmdbId, season, episode, patient)
        if (second is PluginHttp.Failed) return null
        return second.streams
    }

    private suspend fun request(
        token: String,
        type: String,
        tmdbId: Int,
        season: Int?,
        episode: Int?,
        patient: Boolean
    ): PluginHttp {
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("type", type)
            .addQueryParameter("tmdb_id", tmdbId.toString())
            .apply {
                if (season != null && episode != null) {
                    addQueryParameter("season", season.toString())
                    addQueryParameter("episode", episode.toString())
                }
            }
            .build()
        val callRequest = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .build()
        val response = execute(callRequest, patient) ?: return PluginHttp.Failed
        if (response.code == 401) return PluginHttp.Unauthorized
        if (response.code !in 200..299) return PluginHttp.Body(emptyList())
        return PluginHttp.Body(parseCooveryPluginStreams(response.body))
    }

    private suspend fun firebaseToken(forceRefresh: Boolean): String? {
        if (!forceRefresh) {
            tokenCache?.takeIf { it.expiresAtMs - System.currentTimeMillis() > TOKEN_REFRESH_MARGIN_MS }
                ?.let { return it.token }
        }
        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() ?: return null
        return suspendCancellableCoroutine { continuation ->
            user.getIdToken(forceRefresh)
                .addOnSuccessListener { result ->
                    val token = result.token?.takeIf { it.isNotBlank() }
                    val expires = result.expirationTimestamp.takeIf { it > 0L }
                        ?: (System.currentTimeMillis() + TOKEN_FALLBACK_TTL_MS)
                    if (token != null) tokenCache = CachedToken(token, expires)
                    if (continuation.isActive) continuation.resume(token)
                }
                .addOnFailureListener {
                    if (continuation.isActive) continuation.resume(null)
                }
        }
    }

    private suspend fun execute(request: Request, patient: Boolean): HttpBody? = suspendCancellableCoroutine { continuation ->
        val call = (if (patient) recoveryClient else fastClient).newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { open ->
                    val body = HttpBody(open.code, open.body?.string().orEmpty())
                    if (continuation.isActive) continuation.resume(body)
                }
            }
        })
    }

    private data class CachedStreams(val expiresAtMs: Long, val streams: List<StreamSource>)
    private data class CachedToken(val token: String, val expiresAtMs: Long)
    private data class HttpBody(val code: Int, val body: String)
    private sealed class PluginHttp {
        abstract val streams: List<StreamSource>
        data object Failed : PluginHttp() {
            override val streams: List<StreamSource> = emptyList()
        }
        data object Unauthorized : PluginHttp() {
            override val streams: List<StreamSource> = emptyList()
        }
        data class Body(override val streams: List<StreamSource>) : PluginHttp()
    }

    companion object {
        const val ADDON_ID = "coovery-fontes"
        private const val ENDPOINT = "https://coovery.com.br/wp-json/coovery/v1/stream"
        private const val LOOKUP_BUDGET_MS = 1_600L
        private const val RECOVERY_BUDGET_MS = 9_000L
        /** Shares one opening between the details screen and the player. Not the next viewing. */
        internal const val HIT_TTL_MS = 20_000L
        private const val EMPTY_TTL_MS = 20_000L
        private const val TOKEN_REFRESH_MARGIN_MS = 60_000L
        private const val TOKEN_FALLBACK_TTL_MS = 50 * 60_000L
    }
}

internal fun parseCooveryPluginStreams(body: String): List<StreamSource> {
    val streams = runCatching { JSONObject(body).optJSONArray("streams") }.getOrNull() ?: return emptyList()
    return buildList {
        for (index in 0 until streams.length()) {
            val item = streams.optJSONObject(index) ?: continue
            val url = item.optString("url").trim()
            if (!url.startsWith("https://") && !url.startsWith("http://")) continue
            val title = item.optString("title").trim().ifBlank { "Coovery" }
            add(
                StreamSource(
                    source = title,
                    addonName = "Coovery",
                    addonId = CooveryFontesRepository.ADDON_ID,
                    quality = "",
                    size = "",
                    url = url
                )
            )
        }
    }
}
