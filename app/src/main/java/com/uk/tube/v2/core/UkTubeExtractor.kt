package com.uk.tube.v2.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object UkTubeExtractor {
    private val streamCache = ConcurrentHashMap<String, Pair<Long, ResolvedStream>>()
    private val sbCache = ConcurrentHashMap<String, List<SponsorSegment>>()
    private val rydCache = ConcurrentHashMap<String, Long>()

    private const val STREAM_CACHE_TTL_MS = 10 * 60 * 1000L

    fun extractVideoId(input: String): String? {
        val s = input.trim()
        val watchRegex = Regex("""(?:youtube\.com/(?:watch\?.*v=|shorts/|embed/|live/)|youtu\.be/)([A-Za-z0-9_-]{11})""")
        watchRegex.find(s)?.groupValues?.getOrNull(1)?.let { return it }
        if (Regex("""^[A-Za-z0-9_-]{11}$""").matches(s)) return s
        return null
    }

    fun watchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"

    /**
     * Searches YouTube and strictly filters EVERY result through the fail-closed Rust core.
     * Non-study videos never appear in the UI.
     */
    suspend fun searchStudy(query: String): Pair<ClassifyResult, List<VideoCard>> = withContext(Dispatchers.IO) {
        val qCheck = RustCore.classify(query)
        if (!qCheck.isAllowedStudy) {
            return@withContext qCheck to emptyList()
        }

        val extractor = ServiceList.YouTube.getSearchExtractor(query)
        extractor.fetchPage()
        val items = extractor.initialPage.items
        val cards = ArrayList<VideoCard>()
        for (item in items) {
            if (item !is StreamInfoItem) continue
            if (item.url.contains("/shorts/")) continue
            val vid = extractVideoId(item.url) ?: continue
            val combined = "${item.name} ${item.uploaderName ?: ""}"
            if (!RustCore.classify(combined).isAllowedStudy) continue

            val thumb = item.thumbnails.maxByOrNull { it.width }?.url
                ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
            cards.add(
                VideoCard(
                    videoId = vid,
                    url = watchUrl(vid),
                    title = item.name,
                    channel = item.uploaderName ?: "",
                    durationSec = item.duration,
                    views = item.viewCount,
                    thumbnailUrl = thumb
                )
            )
        }
        qCheck to cards
    }

    /** Prefetches StreamInfo in the background on card press so playback starts immediately. */
    suspend fun resolveStream(urlOrId: String, forceRefresh: Boolean = false): ResolvedStream = withContext(Dispatchers.IO) {
        val vid = extractVideoId(urlOrId)
        val url = if (vid != null) watchUrl(vid) else urlOrId
        if (!forceRefresh && vid != null) {
            streamCache[vid]?.let { (ts, cached) ->
                if (System.currentTimeMillis() - ts < STREAM_CACHE_TTL_MS) return@withContext cached
            }
        }

        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val resolvedId = extractVideoId(info.url) ?: vid ?: info.id ?: ""
        val isShort = info.url.contains("/shorts/") || info.originalUrl.contains("/shorts/")

        // Pick best audio (prefer M4A/AAC or Opus highest bitrate)
        val bestAudio = info.audioStreams
            .filter { !it.content.isNullOrBlank() }
            .maxByOrNull { it.averageBitrate }

        val videoOnlyOptions = info.videoOnlyStreams
            .filter { !it.content.isNullOrBlank() && it.height > 0 }
            .map { s ->
                VideoTrackChoice(
                    url = s.content,
                    height = s.height,
                    width = s.width,
                    fps = if (s.fps > 0) s.fps else 30,
                    bitrate = s.bitrate,
                    codec = s.codec ?: "",
                    mime = s.format?.mimeType ?: "video/mp4"
                )
            }
            .sortedWith(
                compareByDescending<VideoTrackChoice> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.codec.contains("vp9", true) || it.codec.contains("vp09", true) }
                    .thenByDescending { it.bitrate }
            )

        val progressive = info.videoStreams
            .filter { !it.content.isNullOrBlank() }
            .maxByOrNull { it.height }

        val related = info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter { !it.url.contains("/shorts/") }
            .mapNotNull { item ->
                val id = extractVideoId(item.url) ?: return@mapNotNull null
                if (!RustCore.classify("${item.name} ${item.uploaderName ?: ""}").isAllowedStudy) {
                    return@mapNotNull null
                }
                VideoCard(
                    videoId = id,
                    url = watchUrl(id),
                    title = item.name,
                    channel = item.uploaderName ?: "",
                    durationSec = item.duration,
                    views = item.viewCount,
                    thumbnailUrl = item.thumbnails.maxByOrNull { it.width }?.url
                        ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                )
            }

        val resolved = ResolvedStream(
            videoId = resolvedId,
            url = watchUrl(resolvedId.ifEmpty { info.id }),
            title = info.name ?: "",
            channel = info.uploaderName ?: "",
            category = info.category ?: "",
            description = info.description?.content ?: "",
            durationSec = info.duration,
            viewCount = info.viewCount,
            likeCount = info.likeCount,
            thumbnailUrl = info.thumbnails.maxByOrNull { it.width }?.url
                ?: "https://i.ytimg.com/vi/$resolvedId/hqdefault.jpg",
            bestAudioUrl = bestAudio?.content,
            audioMime = bestAudio?.format?.mimeType,
            videoOnlyOptions = videoOnlyOptions,
            progressiveUrl = progressive?.content,
            dashManifestUrl = info.dashMpdUrl?.takeIf { it.isNotBlank() },
            hlsUrl = info.hlsUrl?.takeIf { it.isNotBlank() },
            relatedVideos = related,
            isShort = isShort
        )
        if (resolvedId.isNotEmpty()) {
            streamCache[resolvedId] = System.currentTimeMillis() to resolved
        }
        resolved
    }

    suspend fun fetchSponsorSegments(videoId: String): List<SponsorSegment> = withContext(Dispatchers.IO) {
        sbCache[videoId]?.let { return@withContext it }
        val cats = URLEncoder.encode("""["sponsor","selfpromo","interaction"]""", "UTF-8")
        val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=$cats"
        try {
            val req = Request.Builder().url(url).build()
            OkHttpProvider.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    sbCache[videoId] = emptyList()
                    return@withContext emptyList()
                }
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val seg = o.optJSONArray("segment") ?: continue
                        if (seg.length() >= 2) {
                            add(
                                SponsorSegment(
                                    startMs = (seg.optDouble(0) * 1000).toLong(),
                                    endMs = (seg.optDouble(1) * 1000).toLong(),
                                    category = o.optString("category", "sponsor")
                                )
                            )
                        }
                    }
                }
                sbCache[videoId] = list
                list
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchDislikes(videoId: String): Long? = withContext(Dispatchers.IO) {
        rydCache[videoId]?.let { return@withContext it }
        try {
            val req = Request.Builder()
                .url("https://returnyoutubedislikeapi.com/votes?videoId=$videoId")
                .build()
            OkHttpProvider.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val o = JSONObject(resp.body?.string() ?: "{}")
                if (o.has("dislikes")) {
                    val d = o.optLong("dislikes", -1L)
                    if (d >= 0) {
                        rydCache[videoId] = d
                        return@withContext d
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
