package com.uk.tube.v2.core

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import java.io.File

@OptIn(UnstableApi::class)
object UkPlayerEngine {
    private const val MAX_CACHE_BYTES = 200L * 1024L * 1024L // 200 MB LRU cache

    private var appContext: Context? = null
    private var cache: SimpleCache? = null
    private var dataSourceFactory: CacheDataSource.Factory? = null
    private var _player: ExoPlayer? = null

    private val handler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null
    var sleepEndOfVideo: Boolean = false
    var sleepTargetAtMs: Long = 0L

    var currentStream: ResolvedStream? = null
        private set
    var currentQualityLabel: String = "Auto Crisp"
        private set
    var isAudioOnly: Boolean = false
        private set

    fun init(context: Context): ExoPlayer {
        val ctx = context.applicationContext
        appContext = ctx
        _player?.let { return it }

        val cacheDir = File(ctx.cacheDir, "uk_media_cache")
        val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
        val dbProvider = StandaloneDatabaseProvider(ctx)
        val simpleCache = SimpleCache(cacheDir, evictor, dbProvider)
        cache = simpleCache

        val okHttpFactory = OkHttpDataSource.Factory(OkHttpProvider.client)
            .setUserAgent("Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36")

        val cacheFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(okHttpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        dataSourceFactory = cacheFactory

        // 5G Instant-Start + Zero-Rebuffer buffer tuning:
        // - Start playback after just 400ms buffered (instant tap-to-play!)
        // - Resume fast after 1200ms if signal dips briefly
        // - Keep 45s to 120s buffered ahead so 5G video never pauses
        // - Keep 30s back buffer for instant zero-network rewind
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 45_000,
                /* maxBufferMs = */ 120_000,
                /* bufferForPlaybackMs = */ 400,
                /* bufferForPlaybackAfterRebufferMs = */ 1_200
            )
            .setBackBuffer(30_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val trackSelector = DefaultTrackSelector(ctx).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(2560, 1440)
                    .setAllowVideoMixedMimeTypeAdaptiveness(true)
                    .setAllowAudioMixedMimeTypeAdaptiveness(true)
                    .setPreferredAudioLanguage("hi")
            )
        }

        val renderersFactory = DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        val audioAttrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val player = ExoPlayer.Builder(ctx, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && sleepEndOfVideo) {
                    sleepEndOfVideo = false
                    player.pause()
                }
            }
        })

        _player = player
        return player
    }

    fun player(): ExoPlayer? = _player

    /**
     * Picks crisp native quality (prefers 1080p–1440p matching phone/tablet display,
     * falling back gracefully to highest available).
     */
    fun pickCrispTrack(stream: ResolvedStream, maxHeight: Int = 1080): VideoTrackChoice? {
        if (stream.videoOnlyOptions.isEmpty()) return null
        val displayMax = appContext?.resources?.displayMetrics?.let { dm ->
            minOf(dm.widthPixels, dm.heightPixels)
        } ?: 1080
        val target = if (maxHeight > 0) maxHeight else minOf(maxOf(displayMax, 1080), 1440)

        val exactOrBelow = stream.videoOnlyOptions.filter { it.height <= target }
        return exactOrBelow.firstOrNull() ?: stream.videoOnlyOptions.lastOrNull()
    }

    fun playResolved(
        stream: ResolvedStream,
        qualityHeight: Int = 0, // 0 = Auto Crisp, -1 = Audio Only
        resumePositionMs: Long = 0L
    ) {
        val p = _player ?: return
        val ds = dataSourceFactory ?: return

        currentStream = stream
        isAudioOnly = (qualityHeight == -1)

        val meta = MediaMetadata.Builder()
            .setTitle(stream.title)
            .setArtist(stream.channel)
            .setArtworkUri(Uri.parse(stream.thumbnailUrl))
            .build()

        val mediaSource: MediaSource = buildMediaSource(ds, stream, qualityHeight, meta)
            ?: return

        p.setMediaSource(mediaSource)
        if (resumePositionMs > 0L) {
            p.seekTo(resumePositionMs)
        }
        p.prepare()
        p.playWhenReady = true
    }

    private fun buildMediaSource(
        ds: CacheDataSource.Factory,
        stream: ResolvedStream,
        qualityHeight: Int,
        meta: MediaMetadata
    ): MediaSource? {
        val audioUrl = stream.bestAudioUrl

        // Audio-only mode: zero video bandwidth, instant lock-screen / screen-off playback!
        if (qualityHeight == -1 && !audioUrl.isNullOrBlank()) {
            currentQualityLabel = "Audio Only"
            val item = MediaItem.Builder().setUri(audioUrl).setMediaMetadata(meta).build()
            return ProgressiveMediaSource.Factory(ds).createMediaSource(item)
        }

        // Preferred path: crisp direct video-only + best audio merged in real-time (instant high-res!)
        val track = pickCrispTrack(stream, qualityHeight)
        if (track != null && !audioUrl.isNullOrBlank()) {
            currentQualityLabel = if (qualityHeight == 0) "Auto ${track.label}" else track.label
            val vItem = MediaItem.Builder().setUri(track.url).setMediaMetadata(meta).build()
            val aItem = MediaItem.Builder().setUri(audioUrl).build()
            val vSource = ProgressiveMediaSource.Factory(ds).createMediaSource(vItem)
            val aSource = ProgressiveMediaSource.Factory(ds).createMediaSource(aItem)
            return MergingMediaSource(true, vSource, aSource)
        }

        // Adaptive DASH fallback
        stream.dashManifestUrl?.let { dash ->
            currentQualityLabel = "DASH Crisp"
            val item = MediaItem.Builder().setUri(dash).setMediaMetadata(meta).build()
            return DefaultMediaSourceFactory(ds).createMediaSource(item)
        }

        // Progressive fallback
        stream.progressiveUrl?.let { prog ->
            currentQualityLabel = "Auto"
            val item = MediaItem.Builder().setUri(prog).setMediaMetadata(meta).build()
            return ProgressiveMediaSource.Factory(ds).createMediaSource(item)
        }

        // HLS fallback
        stream.hlsUrl?.let { hls ->
            currentQualityLabel = "HLS"
            val item = MediaItem.Builder().setUri(hls).setMediaMetadata(meta).build()
            return DefaultMediaSourceFactory(ds).createMediaSource(item)
        }

        return null
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 10.0f)
        _player?.playbackParameters = PlaybackParameters(clamped)
    }

    fun seekBy(deltaMs: Long) {
        val p = _player ?: return
        val dur = if (p.duration > 0) p.duration else Long.MAX_VALUE
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0L, dur))
    }

    fun setSleepMinutes(minutes: Int) {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        sleepRunnable = null
        sleepEndOfVideo = false
        sleepTargetAtMs = 0L

        if (minutes == -1) {
            sleepEndOfVideo = true
            return
        }
        if (minutes > 0) {
            val ms = minutes * 60_000L
            sleepTargetAtMs = System.currentTimeMillis() + ms
            val r = Runnable {
                sleepTargetAtMs = 0L
                _player?.pause()
            }
            sleepRunnable = r
            handler.postDelayed(r, ms)
        }
    }

    fun release() {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        _player?.release()
        _player = null
        cache?.release()
        cache = null
    }
}
