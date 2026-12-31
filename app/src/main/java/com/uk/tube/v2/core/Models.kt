package com.uk.tube.v2.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class VideoCard(
    val videoId: String,
    val url: String,
    val title: String,
    val channel: String,
    val durationSec: Long,
    val views: Long,
    val thumbnailUrl: String
)

data class QualityOption(
    val label: String,
    val height: Int,       // 0 = Auto Crisp, -1 = Audio Only
    val videoUrl: String? = null,
    val isH264: Boolean = false,
    val fps: Int = 30
)

data class SponsorSegment(
    val startMs: Long,
    val endMs: Long,
    val category: String
)

data class ResolvedStream(
    val videoId: String,
    val url: String,
    val title: String,
    val channel: String,
    val category: String,
    val description: String,
    val durationSec: Long,
    val viewCount: Long,
    val likeCount: Long,
    val thumbnailUrl: String,
    val bestAudioUrl: String?,
    val audioMime: String?,
    val videoOnlyOptions: List<VideoTrackChoice>,
    val progressiveUrl: String?,
    val dashManifestUrl: String?,
    val hlsUrl: String?,
    val relatedVideos: List<VideoCard>,
    val isShort: Boolean
)

data class VideoTrackChoice(
    val url: String,
    val height: Int,
    val width: Int,
    val fps: Int,
    val bitrate: Int,
    val codec: String,
    val mime: String
) {
    val label: String
        get() = buildString {
            append("${height}p")
            if (fps > 30) append(fps)
            if (codec.contains("av01", true)) append(" AV1")
            else if (codec.contains("vp9", true) || codec.contains("vp09", true)) append(" VP9")
        }
}

data class AiChatMessage(
    val role: String,
    val text: String,
    val isError: Boolean = false
)

object LocalStore {
    private const val PREF = "uk_tube_v2_store"
    private const val KEY_HEARTS = "hearts"
    private const val KEY_HISTORY = "history"

    fun getHearts(context: Context): List<VideoCard> = readList(context, KEY_HEARTS)
    fun getHistory(context: Context): List<VideoCard> = readList(context, KEY_HISTORY)

    fun isHearted(context: Context, videoId: String): Boolean {
        return getHearts(context).any { it.videoId == videoId }
    }

    fun toggleHeart(context: Context, card: VideoCard): Boolean {
        val current = getHearts(context).toMutableList()
        val idx = current.indexOfFirst { it.videoId == card.videoId }
        val added = if (idx >= 0) {
            current.removeAt(idx)
            false
        } else {
            current.add(0, card)
            true
        }
        writeList(context, KEY_HEARTS, current.take(200))
        return added
    }

    fun addHistory(context: Context, card: VideoCard) {
        val current = getHistory(context).toMutableList()
        current.removeAll { it.videoId == card.videoId }
        current.add(0, card)
        writeList(context, KEY_HISTORY, current.take(100))
    }

    private fun readList(context: Context, key: String): List<VideoCard> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(key, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        VideoCard(
                            videoId = o.optString("id"),
                            url = o.optString("url"),
                            title = o.optString("title"),
                            channel = o.optString("channel"),
                            durationSec = o.optLong("dur"),
                            views = o.optLong("views"),
                            thumbnailUrl = o.optString("thumb")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeList(context: Context, key: String, list: List<VideoCard>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject()
                    .put("id", c.videoId)
                    .put("url", c.url)
                    .put("title", c.title)
                    .put("channel", c.channel)
                    .put("dur", c.durationSec)
                    .put("views", c.views)
                    .put("thumb", c.thumbnailUrl)
            )
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(key, arr.toString()).apply()
    }
}
