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
    val thumbnailUrl: String,
    val lastPositionSec: Long = 0L,
    val watchedAtMs: Long = 0L
) {
    val progressPercent: Int
        get() = if (durationSec > 0 && lastPositionSec > 0) {
            ((lastPositionSec * 100L) / durationSec).toInt().coerceIn(3, 100)
        } else 0
}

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
            current.add(0, card.copy(watchedAtMs = System.currentTimeMillis()))
            true
        }
        writeList(context, KEY_HEARTS, current.take(200))
        return added
    }

    fun addHistory(context: Context, card: VideoCard) {
        val current = getHistory(context).toMutableList()
        val prev = current.firstOrNull { it.videoId == card.videoId }
        current.removeAll { it.videoId == card.videoId }
        current.add(
            0,
            card.copy(
                lastPositionSec = maxOf(card.lastPositionSec, prev?.lastPositionSec ?: 0L),
                watchedAtMs = System.currentTimeMillis()
            )
        )
        writeList(context, KEY_HISTORY, current.take(150))
    }

    fun updateHistoryProgress(context: Context, videoId: String, positionSec: Long, durationSec: Long) {
        if (videoId.isBlank() || positionSec < 2) return
        val current = getHistory(context).toMutableList()
        val idx = current.indexOfFirst { it.videoId == videoId }
        if (idx >= 0) {
            val item = current[idx]
            val finalDur = if (durationSec > 0) durationSec else item.durationSec
            current[idx] = item.copy(
                durationSec = finalDur,
                lastPositionSec = positionSec.coerceAtMost(if (finalDur > 0) finalDur else positionSec)
            )
            writeList(context, KEY_HISTORY, current)
        }
    }

    fun removeHistoryItem(context: Context, videoId: String) {
        val current = getHistory(context).toMutableList()
        current.removeAll { it.videoId == videoId }
        writeList(context, KEY_HISTORY, current)
    }

    fun clearHistory(context: Context) {
        writeList(context, KEY_HISTORY, emptyList())
    }

    fun getProfile(context: Context): Pair<String, String>? {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val name = sp.getString("profile_name", "")?.trim().orEmpty()
        val email = sp.getString("profile_email", "")?.trim().orEmpty()
        return if (name.isNotEmpty() || email.isNotEmpty()) name to email else null
    }

    fun saveProfile(context: Context, name: String, email: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("profile_name", name.trim())
            .putString("profile_email", email.trim())
            .apply()
    }

    fun clearProfile(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove("profile_name")
            .remove("profile_email")
            .apply()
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
                            thumbnailUrl = o.optString("thumb"),
                            lastPositionSec = o.optLong("pos", 0L),
                            watchedAtMs = o.optLong("ts", 0L)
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
                    .put("pos", c.lastPositionSec)
                    .put("ts", c.watchedAtMs)
            )
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(key, arr.toString()).apply()
    }
}
