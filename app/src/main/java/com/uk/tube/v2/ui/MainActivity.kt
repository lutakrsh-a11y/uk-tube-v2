package com.uk.tube.v2.ui

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Rational
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.uk.tube.v2.core.AiChatMessage
import com.uk.tube.v2.core.LocalStore
import com.uk.tube.v2.core.PlaybackService
import com.uk.tube.v2.core.ResolvedStream
import com.uk.tube.v2.core.RustCore
import com.uk.tube.v2.core.SponsorSegment
import com.uk.tube.v2.core.UkAiClient
import com.uk.tube.v2.core.UkPlayerEngine
import com.uk.tube.v2.core.UkTubeExtractor
import com.uk.tube.v2.core.VideoCard
import com.uk.tube.v2.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var adapter: VideoAdapter
    private var mediaController: MediaController? = null

    private var activeStream: ResolvedStream? = null
    private var activeSegments: List<SponsorSegment> = emptyList()
    private var lastDislikes: Long? = null
    private var lastSbSkipKey: String = ""
    private var currentSpeed: Float = 1.0f
    private var currentQualityHeight: Int = 0 // 0 = Auto Crisp, -1 = Audio Only
    private var searchJob: Job? = null
    private var openJob: Job? = null

    private val aiMessages = mutableListOf<AiChatMessage>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val sbTicker = object : Runnable {
        override fun run() {
            val p = UkPlayerEngine.player()
            if (p != null && p.isPlaying && activeSegments.isNotEmpty()) {
                val pos = p.currentPosition
                for ((idx, seg) in activeSegments.withIndex()) {
                    if (pos in seg.startMs until (seg.endMs - 400L)) {
                        val key = "${activeStream?.videoId}:$idx"
                        if (key != lastSbSkipKey) {
                            lastSbSkipKey = key
                            p.seekTo(seg.endMs)
                            toast("Skipped ${seg.category}")
                        }
                        break
                    }
                }
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        val player = UkPlayerEngine.init(this)
        b.playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                b.playerLoading.visibility =
                    if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            }

            override fun onPlayerError(error: PlaybackException) {
                val s = activeStream ?: return
                toast("Retrying stream…")
                openVideoByUrl(s.url, forceRefresh = true)
            }
        })

        // Connect MediaSessionService so audio keeps playing screen-off with lockscreen controls
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            mediaController = try { future.get() } catch (_: Exception) { null }
        }, mainExecutor)

        adapter = VideoAdapter(
            onClick = { card -> openVideoCard(card) },
            onPrefetch = { card ->
                lifecycleScope.launch {
                    try { UkTubeExtractor.resolveStream(card.url) } catch (_: Exception) {}
                }
            }
        )
        b.videoList.layoutManager = LinearLayoutManager(this)
        b.videoList.adapter = adapter

        setupClicks()
        handleIncomingIntent(intent)
        uiHandler.post(sbTicker)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val raw = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        if (raw.contains("/shorts/")) {
            toast("Shorts are permanently blocked in UK Tube")
            return
        }
        val vid = UkTubeExtractor.extractVideoId(raw)
        if (vid != null) {
            openVideoByUrl(UkTubeExtractor.watchUrl(vid))
        }
    }

    private fun setupClicks() {
        b.searchInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                runSearch()
                true
            } else false
        }
        b.btnSearch.setOnClickListener { runSearch() }
        b.btnTopAi.setOnClickListener { showAiDialog() }
        b.btnAskAi.setOnClickListener { showAiDialog() }

        b.btnQuality.setOnClickListener { showQualityPicker() }
        b.btnSpeed.setOnClickListener { showSpeedPicker() }
        b.btnAudio.setOnClickListener { toggleAudioOnly() }
        b.btnPip.setOnClickListener { enterPipMode() }
        b.btnSleep.setOnClickListener { showSleepPicker() }
        b.btnHeart.setOnClickListener { toggleCurrentHeart() }
        b.btnClosePlayer.setOnClickListener {
            UkPlayerEngine.player()?.pause()
            b.playerContainer.visibility = View.GONE
            b.audioOnlyOverlay.visibility = View.GONE
        }

        b.tabSearch.setOnClickListener {
            b.statusBanner.visibility = if (adapter.itemCount == 0) View.VISIBLE else View.GONE
            b.emptyTitle.text = "Strict Study-Only Mode"
            b.emptySub.text = "Zero ads • Zero Shorts • Zero buffering. Search a study topic."
        }
        b.tabHearts.setOnClickListener {
            val hearts = LocalStore.getHearts(this)
            adapter.submit(hearts)
            b.statusBanner.visibility = if (hearts.isEmpty()) View.VISIBLE else View.GONE
            b.emptyTitle.text = "Saved Hearts"
            b.emptySub.text = "Tap Heart on any study video to save it here."
        }
        b.tabHistory.setOnClickListener {
            val hist = LocalStore.getHistory(this)
            adapter.submit(hist)
            b.statusBanner.visibility = if (hist.isEmpty()) View.VISIBLE else View.GONE
            b.emptyTitle.text = "Watch History"
            b.emptySub.text = "Your study videos will appear here."
        }
        b.tabStrict.setOnClickListener { showLockedInfoDialog() }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(b.searchInput.windowToken, 0)
    }

    private fun runSearch() {
        val q = b.searchInput.text?.toString()?.trim().orEmpty()
        if (q.isEmpty()) return
        hideKeyboard()

        val qCheck = RustCore.classify(q)
        if (!qCheck.isAllowedStudy) {
            adapter.submit(emptyList())
            b.statusBanner.visibility = View.VISIBLE
            b.emptyTitle.text = "Blocked by Study-Only Mode"
            b.emptySub.text = when (qCheck.kind) {
                "hard" -> "Always blocked keyword: ${qCheck.word}"
                "soft" -> "Blocked distraction (${qCheck.category}): ${qCheck.word}"
                else -> "Search must include a study subject/topic (e.g. Physics, Maths, Chemistry, NCERT, RBSE, CBSE)."
            }
            toast("Search blocked")
            return
        }

        searchJob?.cancel()
        b.listLoading.visibility = View.VISIBLE
        b.statusBanner.visibility = View.GONE
        searchJob = lifecycleScope.launch {
            try {
                val (_, cards) = UkTubeExtractor.searchStudy(q)
                b.listLoading.visibility = View.GONE
                adapter.submit(cards)
                if (cards.isEmpty()) {
                    b.statusBanner.visibility = View.VISIBLE
                    b.emptyTitle.text = "No verified study results"
                    b.emptySub.text = "Try adding a subject word like Physics, Maths, NCERT, or Class 12."
                }
            } catch (e: Exception) {
                b.listLoading.visibility = View.GONE
                b.statusBanner.visibility = View.VISIBLE
                b.emptyTitle.text = "Network error"
                b.emptySub.text = e.message ?: "Could not search YouTube right now."
            }
        }
    }

    private fun openVideoCard(card: VideoCard) {
        val check = RustCore.classify("${card.title} ${card.channel}")
        if (!check.isAllowedStudy) {
            toast("Blocked: ${check.word.ifEmpty { "non-study video" }}")
            return
        }
        openVideoByUrl(card.url)
    }

    private fun openVideoByUrl(url: String, forceRefresh: Boolean = false) {
        if (url.contains("/shorts/")) {
            toast("Shorts are permanently blocked")
            return
        }
        openJob?.cancel()
        b.playerContainer.visibility = View.VISIBLE
        b.playerLoading.visibility = View.VISIBLE
        b.nowTitle.text = "Loading crisp stream…"
        b.nowMeta.text = "Connecting via HTTP/2…"

        openJob = lifecycleScope.launch {
            try {
                val stream = UkTubeExtractor.resolveStream(url, forceRefresh)
                if (stream.isShort) {
                    b.playerLoading.visibility = View.GONE
                    b.playerContainer.visibility = View.GONE
                    toast("Shorts are permanently blocked")
                    return@launch
                }

                // STRICT fail-closed Rust gate BEFORE opening video socket!
                val gate = RustCore.classify("${stream.title} ${stream.channel}", stream.category)
                if (!gate.isAllowedStudy) {
                    b.playerLoading.visibility = View.GONE
                    b.playerContainer.visibility = View.GONE
                    toast("Blocked (${gate.kind}): ${gate.word.ifEmpty { "not a study video" }}")
                    return@launch
                }

                activeStream = stream
                lastSbSkipKey = ""
                activeSegments = emptyList()
                lastDislikes = null

                currentQualityHeight = 0
                UkPlayerEngine.playResolved(stream, qualityHeight = 0)
                UkPlayerEngine.setSpeed(currentSpeed)
                b.audioOnlyOverlay.visibility = View.GONE
                b.playerView.visibility = View.VISIBLE
                b.nowTitle.text = stream.title
                b.btnQuality.text = UkPlayerEngine.currentQualityLabel
                updateHeartBtn(stream.videoId)
                updateMetaLine(stream, null)

                val card = VideoCard(
                    videoId = stream.videoId,
                    url = stream.url,
                    title = stream.title,
                    channel = stream.channel,
                    durationSec = stream.durationSec,
                    views = stream.viewCount,
                    thumbnailUrl = stream.thumbnailUrl
                )
                LocalStore.addHistory(this@MainActivity, card)

                if (stream.relatedVideos.isNotEmpty()) {
                    adapter.submit(stream.relatedVideos)
                    b.statusBanner.visibility = View.GONE
                }

                // Load SponsorBlock & Dislikes asynchronously (never blocks playback start!)
                launch {
                    activeSegments = UkTubeExtractor.fetchSponsorSegments(stream.videoId)
                }
                launch {
                    val d = UkTubeExtractor.fetchDislikes(stream.videoId)
                    if (activeStream?.videoId == stream.videoId) {
                        lastDislikes = d
                        updateMetaLine(stream, d)
                    }
                }
            } catch (e: Exception) {
                b.playerLoading.visibility = View.GONE
                b.nowTitle.text = "Could not load video"
                b.nowMeta.text = e.message ?: "Retry in a moment."
            }
        }
    }

    private fun updateMetaLine(s: ResolvedStream, dislikes: Long?) {
        b.nowMeta.text = buildString {
            append(s.channel)
            if (s.viewCount > 0) append(" • ${VideoAdapter.formatCount(s.viewCount)} views")
            if (s.likeCount > 0) append(" • 👍 ${VideoAdapter.formatCount(s.likeCount)}")
            if (dislikes != null) append(" • 👎 ${VideoAdapter.formatCount(dislikes)}")
        }
    }

    private fun showQualityPicker() {
        val s = activeStream ?: return
        val choices = mutableListOf("Auto Crisp (1080p/1440p)" to 0)
        val heights = s.videoOnlyOptions.map { it.height }.distinct().sortedDescending()
        for (h in heights) {
            choices.add("${h}p" to h)
        }
        choices.add("Audio Only (Screen-off)" to -1)

        val labels = choices.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Crisp Quality")
            .setItems(labels) { _, idx ->
                val (_, h) = choices[idx]
                val pos = UkPlayerEngine.player()?.currentPosition ?: 0L
                currentQualityHeight = h
                UkPlayerEngine.playResolved(s, qualityHeight = h, resumePositionMs = pos)
                b.btnQuality.text = UkPlayerEngine.currentQualityLabel
                if (h == -1) {
                    showAudioCover(s)
                } else {
                    b.audioOnlyOverlay.visibility = View.GONE
                    b.playerView.visibility = View.VISIBLE
                }
            }
            .show()
    }

    private fun showSpeedPicker() {
        val speeds = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f, 10.0f)
        val labels = speeds.map { "${it}×" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Playback Speed")
            .setItems(labels) { _, idx ->
                currentSpeed = speeds[idx]
                UkPlayerEngine.setSpeed(currentSpeed)
                b.btnSpeed.text = "${currentSpeed}×"
            }
            .show()
    }

    private fun toggleAudioOnly() {
        val s = activeStream ?: return
        val pos = UkPlayerEngine.player()?.currentPosition ?: 0L
        if (UkPlayerEngine.isAudioOnly) {
            currentQualityHeight = 0
            UkPlayerEngine.playResolved(s, qualityHeight = 0, resumePositionMs = pos)
            b.audioOnlyOverlay.visibility = View.GONE
            b.playerView.visibility = View.VISIBLE
            b.btnQuality.text = UkPlayerEngine.currentQualityLabel
        } else {
            currentQualityHeight = -1
            UkPlayerEngine.playResolved(s, qualityHeight = -1, resumePositionMs = pos)
            b.btnQuality.text = "Audio Only"
            showAudioCover(s)
        }
    }

    private fun showAudioCover(s: ResolvedStream) {
        b.audioOnlyOverlay.visibility = View.VISIBLE
        b.audioThumb.load(s.thumbnailUrl)
        b.audioStatusText.text = "Audio-Only Mode • ${s.title.take(40)}"
        toast("Audio keeps playing with screen off")
    }

    private fun showSleepPicker() {
        val opts = listOf(
            "Off" to 0,
            "15 minutes" to 15,
            "30 minutes" to 30,
            "45 minutes" to 45,
            "60 minutes" to 60,
            "End of video" to -1
        )
        AlertDialog.Builder(this)
            .setTitle("Sleep Timer")
            .setItems(opts.map { it.first }.toTypedArray()) { _, i ->
                val (label, mins) = opts[i]
                UkPlayerEngine.setSleepMinutes(mins)
                b.btnSleep.text = if (mins == 0) "Sleep" else label
                toast("Sleep timer: $label")
            }
            .show()
    }

    private fun toggleCurrentHeart() {
        val s = activeStream ?: return
        val card = VideoCard(
            s.videoId, s.url, s.title, s.channel, s.durationSec, s.viewCount, s.thumbnailUrl
        )
        val added = LocalStore.toggleHeart(this, card)
        updateHeartBtn(s.videoId)
        toast(if (added) "Saved to Hearts" else "Removed from Hearts")
    }

    private fun updateHeartBtn(videoId: String) {
        val on = LocalStore.isHearted(this, videoId)
        b.btnHeart.text = if (on) "Saved ♥" else "Heart"
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeStream != null) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                toast("PiP unavailable right now")
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val hide = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        b.topBar.visibility = hide
        b.bottomTabs.visibility = hide
        b.videoList.visibility = hide
        b.playerView.useController = !isInPictureInPictureMode
    }

    private fun showLockedInfoDialog() {
        val catsText = try {
            val arr = JSONArray(RustCore.nativeAllCatsJson())
            buildString {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    append("🔒 ${o.optString("name")}\n")
                }
            }
        } catch (_: Exception) {
            "All 10 distraction categories locked."
        }
        AlertDialog.Builder(this)
            .setTitle("Strict Study-Only Mode")
            .setMessage(
                "Engine: Native Kotlin + Media3 ExoPlayer + Rust Core (JNI)\n" +
                    "Cache: 200 MB LRU • Start buffer: 400 ms • Look-ahead: 45–120 s\n" +
                    "Free time bypass: 00:00 (permanently disabled)\n" +
                    "Downloads: Disabled\n" +
                    "Shorts & Phonk: Permanently blocked\n\n" +
                    "Locked categories:\n$catsText"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    // MARK: - UK-AI 1.2 Neon (with 7-tap hidden password-locked Key Manager)

    private fun showAiDialog() {
        var taps = 0
        var lastTap = 0L

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 28, 40, 12)
        }
        val badge = TextView(this).apply {
            text = "UK-AI 1.2 Neon  •  RBSE Class 12 Study Assistant"
            textSize = 13f
            setPadding(0, 0, 0, 18)
            setOnClickListener {
                val now = System.currentTimeMillis()
                taps = if (now - lastTap < 700L) taps + 1 else 1
                lastTap = now
                if (taps >= 7) {
                    taps = 0
                    showKeyManagerPasswordDialog()
                }
            }
        }
        val logText = TextView(this).apply {
            textSize = 14f
            text = renderAiHistory()
        }
        val scroll = ScrollView(this).apply {
            addView(logText)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 520)
        }
        val input = EditText(this).apply {
            hint = "Ask a doubt, formula, or summarize this video…"
        }
        root.addView(badge)
        root.addView(scroll)
        root.addView(input)

        val dialog = AlertDialog.Builder(this)
            .setTitle("UK-AI")
            .setView(root)
            .setPositiveButton("Send", null)
            .setNeutralButton("Clear") { _, _ ->
                aiMessages.clear()
                logText.text = renderAiHistory()
            }
            .setNegativeButton("Close", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isEmpty()) return@setOnClickListener
                input.setText("")
                aiMessages.add(AiChatMessage("user", q))
                logText.text = renderAiHistory() + "\n\nThinking…"
                val s = activeStream
                val ctx = if (s != null) {
                    "Video: \"${s.title}\" by ${s.channel}\n${s.description.take(1200)}"
                } else ""
                lifecycleScope.launch {
                    val res = UkAiClient.ask(this@MainActivity, aiMessages.toList(), s?.url, ctx)
                    res.onSuccess { ans -> aiMessages.add(AiChatMessage("model", ans)) }
                        .onFailure { err -> aiMessages.add(AiChatMessage("model", err.message ?: "Error", true)) }
                    logText.text = renderAiHistory()
                    scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
            }
        }
        dialog.show()
    }

    private fun renderAiHistory(): String {
        if (aiMessages.isEmpty()) {
            return if (activeStream != null) {
                "Watching: ${activeStream!!.title}\nAsk me to summarize, list formulas, or make 10 MCQs."
            } else {
                "Ask any RBSE Class 12 Physics, Chemistry, Maths, English, or Hindi question."
            }
        }
        return aiMessages.joinToString("\n\n") { m ->
            if (m.role == "user") "You: ${m.text}" else "UK-AI: ${m.text}"
        }
    }

    private fun showKeyManagerPasswordDialog() {
        val first = !RustCore.nativeAiHasPass()
        val input = EditText(this).apply {
            hint = "Password (min 4 chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle(if (first) "Create Key Manager Password" else "Unlock Key Manager")
            .setView(input)
            .setPositiveButton("Continue") { _, _ ->
                val pw = input.text.toString()
                if (RustCore.nativeAiVerifyOrSetPass(pw)) {
                    showKeyManagerKeysDialog(pw)
                } else {
                    toast("Wrong password (min 4 chars)")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showKeyManagerKeysDialog(pass: String) {
        val count = UkAiClient.getKeys(this).size
        val input = EditText(this).apply {
            hint = "Paste API keys (one per line)"
            minLines = 4
        }
        AlertDialog.Builder(this)
            .setTitle("Encrypted API Keys ($count active)")
            .setView(input)
            .setPositiveButton("Add Keys") { _, _ ->
                val added = UkAiClient.addKeys(this, pass, input.text.toString(), replace = false)
                toast(if (added < 0) "Wrong password" else "$added keys saved securely")
            }
            .setNeutralButton("Replace") { _, _ ->
                val total = UkAiClient.addKeys(this, pass, input.text.toString(), replace = true)
                toast(if (total < 0) "Wrong password" else "$total keys saved")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(sbTicker)
        mediaController?.release()
        mediaController = null
        super.onDestroy()
    }
}
