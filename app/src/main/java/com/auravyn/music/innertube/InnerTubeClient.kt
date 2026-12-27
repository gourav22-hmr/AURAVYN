package com.auravyn.music.innertube

import com.auravyn.music.auth.InnerTubeSigner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class YtTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val durationText: String = ""
)

/**
 * Native YouTube Music InnerTube (WEB_REMIX) client.
 * Works WITHOUT sign-in for search, India home recommendations, and Reels feed.
 * When signed in, automatically attaches SAPISIDHASH for personalized recommendations.
 */
object InnerTubeClient {
    private val http = OkHttpClient()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private const val BASE = "https://music.youtube.com/youtubei/v1"
    private const val ORIGIN = "https://music.youtube.com"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private fun buildContext(): JSONObject = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", "1.20261201.01.00")
            .put("hl", "en")
            .put("gl", "IN")
    )

    private fun extractSapisid(cookies: String): String? {
        val pairs = cookies.split(";")
        for (pair in pairs) {
            val trimmed = pair.trim()
            if (trimmed.startsWith("SAPISID=")) return trimmed.removePrefix("SAPISID=")
            if (trimmed.startsWith("__Secure-3PAPISID=")) return trimmed.removePrefix("__Secure-3PAPISID=")
        }
        return null
    }

    private fun Request.Builder.applyYtHeaders(cookies: String?): Request.Builder {
        addHeader("Origin", ORIGIN)
        addHeader("Referer", "$ORIGIN/")
        addHeader("User-Agent", UA)
        if (!cookies.isNullOrBlank()) {
            addHeader("Cookie", cookies)
            extractSapisid(cookies)?.let { sapisid ->
                addHeader("Authorization", InnerTubeSigner.buildSapisidHash(sapisid, ORIGIN))
                addHeader("X-Origin", ORIGIN)
            }
        }
        return this
    }

    suspend fun searchSongs(query: String, cookies: String? = null): List<YtTrack> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("query", query)
                // Songs-only filter on YouTube Music
                .put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")

            val req = Request.Builder()
                .url("$BASE/search?prettyPrint=false")
                .applyYtHeaders(cookies)
                .post(payload.toString().toRequestBody(jsonType))
                .build()

            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val body = res.body?.string().orEmpty()
                parseMusicShelfItems(JSONObject(body))
            }
        }

    suspend fun getHomeRecommendations(cookies: String? = null): List<YtTrack> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("browseId", "FEmusic_home")

            val req = Request.Builder()
                .url("$BASE/browse?prettyPrint=false")
                .applyYtHeaders(cookies)
                .post(payload.toString().toRequestBody(jsonType))
                .build()

            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val body = res.body?.string().orEmpty()
                parseMusicShelfItems(JSONObject(body))
            }
        }

    suspend fun getReelsFeed(cookies: String? = null): List<YtTrack> =
        withContext(Dispatchers.IO) {
            val home = runCatching { getHomeRecommendations(cookies) }.getOrDefault(emptyList())
            if (home.size >= 8) return@withContext home.shuffled()
            // Public trending fallback query when signed out
            val trending = runCatching { searchSongs("Top India Hits 2026", cookies) }.getOrDefault(emptyList())
            (home + trending).distinctBy { it.videoId }.shuffled()
        }

    private fun parseMusicShelfItems(root: JSONObject): List<YtTrack> {
        val results = mutableListOf<YtTrack>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val renderer = node.optJSONObject("musicResponsiveListItemRenderer")
                    if (renderer != null) {
                        val videoId = renderer
                            .optJSONObject("overlay")
                            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                            ?.optJSONObject("content")
                            ?.optJSONObject("musicPlayButtonRenderer")
                            ?.optJSONObject("playNavigationEndpoint")
                            ?.optJSONObject("watchEndpoint")
                            ?.optString("videoId")
                            .orEmpty()

                        if (videoId.isNotBlank()) {
                            val flex = renderer.optJSONArray("flexColumns") ?: JSONArray()
                            val title = flex.optJSONObject(0)
                                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                                ?.optJSONObject("text")
                                ?.optJSONArray("runs")
                                ?.optJSONObject(0)
                                ?.optString("text")
                                .orEmpty()
                            val artistRuns = flex.optJSONObject(1)
                                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                                ?.optJSONObject("text")
                                ?.optJSONArray("runs")
                            val artist = artistRuns?.optJSONObject(0)?.optString("text").orEmpty()
                            val duration = if (artistRuns != null && artistRuns.length() > 1) {
                                artistRuns.optJSONObject(artistRuns.length() - 1)?.optString("text")
                                    ?.takeIf { it.contains(":") }.orEmpty()
                            } else ""

                            val thumbs = renderer.optJSONObject("thumbnail")
                                ?.optJSONObject("musicThumbnailRenderer")
                                ?.optJSONObject("thumbnail")
                                ?.optJSONArray("thumbnails")
                            val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                                thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                            } else ""

                            if (title.isNotBlank()) {
                                results.add(YtTrack(videoId, title, artist, thumbUrl, duration))
                            }
                        }
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()))
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i))
                }
            }
        }
        walk(root)
        return results.distinctBy { it.videoId }
    }
}
