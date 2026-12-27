package com.auravyn.music.queue

import com.auravyn.music.innertube.YtTrack

data class TrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val genre: String,
    val durationSec: Int,
)

/**
 * Filters out duplicate tracks and lofi / slowed / reverb / 8D clone spam
 * so "Up Next" and Reels stay fresh and true to the original track's vibe.
 */
object SmartVibeQueue {
    private val cloneRegex = Regex(
        """\b(lofi|lo-fi|slowed|reverb|sped up|nightcore|8d|karaoke|instrumental|mashup|type beat|free beat|snippet|teaser|demo)\b""",
        RegexOption.IGNORE_CASE
    )

    fun normalizeCore(title: String): String =
        title.lowercase()
            .replace(Regex("""\(.*?\)|\[.*?\]"""), "")
            .replace(Regex("""[^a-z0-9]"""), "")
            .trim()

    fun buildUpNext(pool: List<TrackItem>, current: TrackItem): List<TrackItem> {
        val currentCore = normalizeCore(current.title)
        val allowRemixes = cloneRegex.containsMatchIn(current.title)
        val seen = mutableSetOf(currentCore)

        return pool.filter { candidate ->
            if (candidate.id == current.id) return@filter false
            val core = normalizeCore(candidate.title)
            if (core.isEmpty() || !seen.add(core)) return@filter false
            if (!allowRemixes && cloneRegex.containsMatchIn(candidate.title)) return@filter false
            true
        }
    }

    fun filterYtTracks(tracks: List<YtTrack>, current: YtTrack? = null): List<YtTrack> {
        val seen = mutableSetOf<String>()
        val allowRemixes = current != null && cloneRegex.containsMatchIn(current.title)
        if (current != null) seen.add(normalizeCore(current.title))

        return tracks.filter { candidate ->
            if (current != null && candidate.videoId == current.videoId) return@filter false
            val core = normalizeCore(candidate.title)
            if (core.isEmpty() || !seen.add(core)) return@filter false
            if (!allowRemixes && cloneRegex.containsMatchIn(candidate.title)) return@filter false
            true
        }
    }
}
