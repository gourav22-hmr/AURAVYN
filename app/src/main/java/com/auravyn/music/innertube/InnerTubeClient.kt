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

object InnerTubeClient {
    private val http = OkHttpClient()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private const val BASE = "https://music.youtube.com/youtubei/v1"
    private const val ORIGIN = "https://music.youtube.com"
    private const val CLIENT_VERSION = "1.20250115.01.00"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun buildContext(): JSONObject = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", CLIENT_VERSION)
            .put("hl", "en")
            .put("gl", "IN")
    )

    private fun extractSapisid(cookies: String): String? {
        for (pair in cookies.split(";")) {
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
        addHeader("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
        addHeader("X-YouTube-Client-Name", "67")
        addHeader("X-YouTube-Client-Version", CLIENT_VERSION)
        if (!cookies.isNullOrBlank()) {
            addHeader("Cookie", cookies)
            addHeader("X-Goog-AuthUser", "0")
            extractSapisid(cookies)?.let { sapisid ->
                addHeader("Authorization", InnerTubeSigner.buildSapisidHash(sapisid, ORIGIN))
                addHeader("X-Origin", ORIGIN)
            }
        }
        return this
    }

    suspend fun searchSongs(query: String, cookies: String? = null): List<YtTrack> =
        withContext(Dispatchers.IO) {
            val withFilter = executeSearch(query, cookies, "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
            if (withFilter.isNotEmpty()) return@withContext withFilter
            executeSearch(query, cookies, null)
        }

    private fun executeSearch(query: String, cookies: String?, params: String?): List<YtTrack> {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("query", query)
        if (params != null) payload.put("params", params)

        val req = Request.Builder()
            .url("$BASE/search?prettyPrint=false")
            .applyYtHeaders(cookies)
            .post(payload.toString().toRequestBody(jsonType))
            .build()

        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val body = res.body?.string().orEmpty()
                parseAllMusicItems(JSONObject(body))
            }
        }.getOrDefault(emptyList())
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

            val homeItems = runCatching {
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use emptyList()
                    val body = res.body?.string().orEmpty()
                    parseAllMusicItems(JSONObject(body))
                }
            }.getOrDefault(emptyList())

            if (homeItems.isNotEmpty()) return@withContext homeItems

            val explore = runCatching {
                val p = JSONObject().put("context", buildContext()).put("browseId", "FEmusic_explore")
                val r = Request.Builder()
                    .url("$BASE/browse?prettyPrint=false")
                    .applyYtHeaders(null)
                    .post(p.toString().toRequestBody(jsonType))
                    .build()
                http.newCall(r).execute().use { res ->
                    if (!res.isSuccessful) return@use emptyList()
                    parseAllMusicItems(JSONObject(res.body?.string().orEmpty()))
                }
            }.getOrDefault(emptyList())
            if (explore.isNotEmpty()) return@withContext explore

            executeSearch("Top Bollywood Punjabi Songs India", null, null)
        }

    suspend fun getReelsFeed(cookies: String? = null): List<YtTrack> =
        withContext(Dispatchers.IO) {
            val home = runCatching { getHomeRecommendations(cookies) }.getOrDefault(emptyList())
            if (home.size >= 6) return@withContext home.shuffled()
            val hits = executeSearch("Latest Hindi Punjabi Songs", null, null)
            (home + hits).distinctBy { it.videoId }.shuffled()
        }

    private fun extractFirstText(obj: JSONObject?): String =
        obj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()

    private fun extractLastThumb(obj: JSONObject?): String {
        val thumbs = obj?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails") ?: return ""
        return if (thumbs.length() > 0) thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty() else ""
    }

    private fun parseAllMusicItems(root: JSONObject): List<YtTrack> {
        val results = mutableListOf<YtTrack>()

        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("musicResponsiveListItemRenderer")?.let { renderer ->
                        val videoId = renderer
                            .optJSONObject("overlay")
                            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                            ?.optJSONObject("content")
                            ?.optJSONObject("musicPlayButtonRenderer")
                            ?.optJSONObject("playNavigationEndpoint")
                            ?.optJSONObject("watchEndpoint")
                            ?.optString("videoId")
                            .orEmpty()
                            .ifBlank {
                                renderer.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
                            }

                        if (videoId.isNotBlank()) {
                            val flex = renderer.optJSONArray("flexColumns") ?: JSONArray()
                            val title = extractFirstText(
                                flex.optJSONObject(0)
                                    ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                                    ?.optJSONObject("text")
                            )
                            val artistRuns = flex.optJSONObject(1)
                                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                                ?.optJSONObject("text")
                                ?.optJSONArray("runs")
                            val artist = artistRuns?.optJSONObject(0)?.optString("text").orEmpty()
                            val duration = if (artistRuns != null && artistRuns.length() > 1) {
                                artistRuns.optJSONObject(artistRuns.length() - 1)?.optString("text")
                                    ?.takeIf { it.contains(":") }.orEmpty()
                            } else ""
                            val thumb = extractLastThumb(renderer.optJSONObject("thumbnail"))

                            if (title.isNotBlank()) {
                                results.add(YtTrack(videoId, title, artist, thumb, duration))
                            }
                        }
                    }

                    node.optJSONObject("musicTwoRowItemRenderer")?.let { renderer ->
                        val videoId = renderer
                            .optJSONObject("navigationEndpoint")
                            ?.optJSONObject("watchEndpoint")
                            ?.optString("videoId")
                            .orEmpty()
                            .ifBlank {
                                renderer.optJSONObject("thumbnailOverlay")
                                    ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                                    ?.optJSONObject("content")
                                    ?.optJSONObject("musicPlayButtonRenderer")
                                    ?.optJSONObject("playNavigationEndpoint")
                                    ?.optJSONObject("watchEndpoint")
                                    ?.optString("videoId")
                                    .orEmpty()
                            }

                        if (videoId.isNotBlank()) {
                            val title = extractFirstText(renderer.optJSONObject("title"))
                            val subtitleRuns = renderer.optJSONObject("subtitle")?.optJSONArray("runs")
                            val artist = subtitleRuns?.optJSONObject(0)?.optString("text").orEmpty()
                            val thumb = extractLastThumb(renderer.optJSONObject("thumbnailRenderer"))
                            if (title.isNotBlank()) {
                                results.add(YtTrack(videoId, title, artist, thumb))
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
