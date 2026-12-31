package com.uk.tube.v2.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Rational
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.uk.tube.v2.R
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
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var mainAdapter: VideoAdapter
    private lateinit var relatedAdapter: VideoAdapter
    private var mediaController: MediaController? = null

    private var activeStream: ResolvedStream? = null
    private var activeSegments: List<SponsorSegment> = emptyList()
    private var lastDislikes: Long? = null
    private var lastSbSkipKey: String = ""
    private var currentSpeed: Float = 1.0f
    private var isFullscreen: Boolean = false
    private var currentTab: Int = TAB_HOME
    private var activeChipLabel: String = "Physics"
    private var lastSearchResults: List<VideoCard> = emptyList()

    private var searchJob: Job? = null
    private var openJob: Job? = null
    private var shimmerAnim: ObjectAnimator? = null
    private var audioBreathAnim: ObjectAnimator? = null

    private val aiMessages = mutableListOf<AiChatMessage>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastProgressSaveMs = 0L

    private val periodicTicker = object : Runnable {
        override fun run() {
            val p = UkPlayerEngine.player()
            val s = activeStream
            if (p != null && p.isPlaying && s != null) {
                val pos = p.currentPosition
                // SponsorBlock auto-skip
                if (activeSegments.isNotEmpty()) {
                    for ((idx, seg) in activeSegments.withIndex()) {
                        if (pos in seg.startMs until (seg.endMs - 400L)) {
                            val key = "${s.videoId}:$idx"
                            if (key != lastSbSkipKey) {
                                lastSbSkipKey = key
                                p.seekTo(seg.endMs)
                                toast("Skipped ${seg.category}")
                            }
                            break
                        }
                    }
                }
                // Save native local resume position every 5s
                val now = System.currentTimeMillis()
                if (now - lastProgressSaveMs >= 5000L) {
                    lastProgressSaveMs = now
                    val durSec = if (p.duration > 0) p.duration / 1000L else s.durationSec
                    LocalStore.updateHistoryProgress(this@MainActivity, s.videoId, pos / 1000L, durSec)
                }
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val subjectChips = listOf(
        "Physics" to "class 12 physics one shot ncert",
        "Chemistry" to "class 12 chemistry one shot ncert",
        "Maths" to "class 12 maths ncert solutions",
        "English" to "class 12 english grammar rbse",
        "Hindi" to "class 12 hindi vyakaran rbse",
        "JEE PYQ" to "jee main physics numericals pyq",
        "Saved ♥" to "__SAVED__"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyEdgeToEdgeInsets()
        styleBrandGradient()
        setupAdapters()
        setupSubjectChips()
        setupPlayer()
        setupGestures()
        setupClicks()
        setupBackNavigation()

        // Connect MediaSessionService for background screen-off audio
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            mediaController = try { future.get() } catch (_: Exception) { null }
        }, mainExecutor)

        handleIncomingIntent(intent)
        uiHandler.post(periodicTicker)

        // Show subtle initial Physics study feed immediately on first launch if no intent
        if (intent?.action != Intent.ACTION_VIEW && intent?.action != Intent.ACTION_SEND) {
            selectChip("Physics", triggerSearch = true)
        }
    }

    private fun applyEdgeToEdgeInsets() {
        val baseDockMargin = dp(18)
        ViewCompat.setOnApplyWindowInsetsListener(b.rootLayout) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topHeader.setPadding(0, sys.top + dp(4), 0, 0)
            b.playerFrameWrap.setPadding(0, if (isFullscreen) 0 else sys.top, 0, 0)
            (b.floatingDock.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.bottomMargin = sys.bottom + baseDockMargin
                b.floatingDock.layoutParams = lp
            }
            b.videoList.setPadding(0, dp(12), 0, sys.bottom + dp(104))
            insets
        }
    }

    private fun styleBrandGradient() {
        // Color-graded PREMIUM micro-label (gold -> amber -> rose pink)
        b.brandSub.post {
            val w = b.brandSub.paint.measureText(b.brandSub.text.toString()).coerceAtLeast(1f)
            b.brandSub.paint.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(
                    Color.parseColor("#FFD60A"),
                    Color.parseColor("#FF9F0A"),
                    Color.parseColor("#FF375F")
                ),
                null,
                Shader.TileMode.CLAMP
            )
            b.brandSub.invalidate()
        }
    }

    private fun setupAdapters() {
        mainAdapter = VideoAdapter(
            onClick = { card -> openVideoCard(card) },
            onPrefetch = { card ->
                lifecycleScope.launch {
                    try { UkTubeExtractor.resolveStream(card.url) } catch (_: Exception) {}
                }
            },
            onRemove = { card ->
                LocalStore.removeHistoryItem(this, card.videoId)
                refreshHistoryList()
                toast("Removed from history")
            }
        )
        b.videoList.layoutManager = LinearLayoutManager(this)
        b.videoList.adapter = mainAdapter

        relatedAdapter = VideoAdapter(
            onClick = { card -> openVideoCard(card) },
            onPrefetch = { card ->
                lifecycleScope.launch {
                    try { UkTubeExtractor.resolveStream(card.url) } catch (_: Exception) {}
                }
            }
        )
        b.relatedList.layoutManager = LinearLayoutManager(this)
        b.relatedList.adapter = relatedAdapter
    }

    private fun setupSubjectChips() {
        b.chipsRow.removeAllViews()
        for ((label, query) in subjectChips) {
            val chip = TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                tag = label
                setPadding(dp(16), dp(0), dp(16), dp(0))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply { marginEnd = dp(8) }
                layoutParams = lp
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    bounceView(it)
                    if (query == "__SAVED__") {
                        activeChipLabel = label
                        updateChipStyles()
                        showSavedFeed()
                    } else {
                        selectChip(label, triggerSearch = true)
                    }
                }
            }
            b.chipsRow.addView(chip)
        }
        updateChipStyles()
    }

    private fun selectChip(label: String, triggerSearch: Boolean) {
        activeChipLabel = label
        updateChipStyles()
        val query = subjectChips.firstOrNull { it.first == label }?.second ?: return
        if (query != "__SAVED__" && triggerSearch) {
            runSearch(query, showInBox = false)
        }
    }

    private fun updateChipStyles() {
        for (i in 0 until b.chipsRow.childCount) {
            val tv = b.chipsRow.getChildAt(i) as? TextView ?: continue
            val selected = tv.tag == activeChipLabel
            tv.setBackgroundResource(if (selected) R.drawable.bg_subject_chip_selected else R.drawable.bg_subject_chip)
            tv.setTextColor(if (selected) Color.parseColor("#0A0A10") else Color.parseColor("#E6E6F2"))
        }
    }

    private fun setupPlayer() {
        val player = UkPlayerEngine.init(this)
        b.playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                b.playerLoading.visibility =
                    if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            }

            override fun onPlayerError(error: PlaybackException) {
                val s = activeStream ?: return
                toast("Reconnecting stream…")
                openVideoByUrl(s.url, forceRefresh = true)
            }
        })
    }

    private fun setupGestures() {
        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var gestureStartY = 0f
        var isVerticalDrag = false
        var dragSideLeft = true
        var startVol = 0
        var startBright = 0.5f

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (b.playerView.isControllerFullyVisible) {
                    b.playerView.hideController()
                } else {
                    b.playerView.showController()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = b.gestureLayer.width.coerceAtLeast(1)
                val forward = e.x > w * 0.5f
                UkPlayerEngine.seekBy(if (forward) 10_000L else -10_000L)
                b.gestureLayer.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                showSeekBadge(if (forward) "+10s ⏩" else "⏪ −10s")
                return true
            }
        })

        b.gestureLayer.setOnTouchListener { v, ev ->
            detector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gestureStartY = ev.y
                    isVerticalDrag = false
                    dragSideLeft = ev.x < v.width * 0.5f
                    startVol = audioMgr?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                    startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = gestureStartY - ev.y
                    if (!isVerticalDrag && abs(dy) > dp(22)) {
                        isVerticalDrag = true
                    }
                    if (isVerticalDrag) {
                        val deltaRatio = dy / (v.height.coerceAtLeast(1) * 0.85f)
                        if (dragSideLeft) {
                            val next = (startBright + deltaRatio).coerceIn(0.03f, 1.0f)
                            val lp = window.attributes
                            lp.screenBrightness = next
                            window.attributes = lp
                            showGestureHud("☀ Brightness ${(next * 100).toInt()}%")
                        } else if (audioMgr != null) {
                            val maxVol = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val next = (startVol + (deltaRatio * maxVol)).toInt().coerceIn(0, maxVol)
                            audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                            showGestureHud("🔊 Volume ${(next * 100) / maxVol}%")
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isVerticalDrag) {
                        b.gestureHud.animate().alpha(0f).setStartDelay(300L).setDuration(260L)
                            .withEndAction { b.gestureHud.visibility = View.GONE }.start()
                    }
                }
            }
            true
        }
    }

    private fun showSeekBadge(text: String) {
        b.seekBadge.animate().cancel()
        b.seekBadge.text = text
        b.seekBadge.visibility = View.VISIBLE
        b.seekBadge.alpha = 0f
        b.seekBadge.scaleX = 0.82f
        b.seekBadge.scaleY = 0.82f
        b.seekBadge.animate()
            .alpha(1f).scaleX(1.04f).scaleY(1.04f).setDuration(130L)
            .setInterpolator(OvershootInterpolator(2f))
            .withEndAction {
                b.seekBadge.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f)
                    .setStartDelay(360L).setDuration(220L)
                    .withEndAction { b.seekBadge.visibility = View.GONE }.start()
            }.start()
    }

    private fun showGestureHud(text: String) {
        b.gestureHud.animate().cancel()
        b.gestureHud.text = text
        b.gestureHud.visibility = View.VISIBLE
        b.gestureHud.alpha = 1f
    }

    private fun setupClicks() {
        b.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                b.btnSearchClear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        b.btnSearchClear.setOnClickListener {
            b.searchInput.setText("")
            selectChip("Physics", triggerSearch = true)
        }
        b.searchInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                runSearch(b.searchInput.text?.toString()?.trim().orEmpty(), showInBox = true)
                true
            } else false
        }
        b.btnSearch.setOnClickListener {
            bounceView(it)
            runSearch(b.searchInput.text?.toString()?.trim().orEmpty(), showInBox = true)
        }
        b.btnEmptyRetry.setOnClickListener {
            bounceView(it)
            switchTab(TAB_HOME)
            selectChip("Physics", triggerSearch = true)
        }

        b.btnTopAi.setOnClickListener {
            bounceView(it)
            showAiBottomSheet()
        }
        b.btnAskAi.setOnClickListener {
            bounceView(it)
            showAiBottomSheet()
        }

        // Player action pills
        b.btnQuality.setOnClickListener { bounceView(it); showQualitySheet() }
        b.btnSpeed.setOnClickListener { bounceView(it); showSpeedSheet() }
        b.btnAudio.setOnClickListener { bounceView(it); toggleAudioOnly() }
        b.btnPip.setOnClickListener { bounceView(it); enterPipMode() }
        b.btnSleep.setOnClickListener { bounceView(it); showSleepSheet() }
        b.btnHeart.setOnClickListener { bounceView(it); toggleCurrentHeart() }
        b.btnFullscreen.setOnClickListener { bounceView(it); toggleFullscreen() }
        b.btnClosePlayer.setOnClickListener {
            bounceView(it)
            closePlayerAnimated()
        }

        // 2-Tab Floating Pill Dock (Home + History ONLY)
        b.tabHome.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            switchTab(TAB_HOME)
        }
        b.tabHistory.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            switchTab(TAB_HISTORY)
        }

        b.btnClearHistory.setOnClickListener {
            bounceView(it)
            AlertDialog.Builder(this)
                .setTitle("Clear watch history?")
                .setMessage("All local watch history on this device will be removed.")
                .setPositiveButton("Clear") { _, _ ->
                    LocalStore.clearHistory(this)
                    refreshHistoryList()
                    toast("History cleared")
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isFullscreen -> toggleFullscreen()
                    b.playerContainer.visibility == View.VISIBLE -> closePlayerAnimated()
                    currentTab != TAB_HOME -> switchTab(TAB_HOME)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun switchTab(tab: Int) {
        currentTab = tab
        val isHome = (tab == TAB_HOME)

        // Spring-sliding active pill highlight inside floating dock
        val targetX = if (isHome) 0f else b.dockActivePill.width.toFloat()
        b.dockActivePill.animate()
            .translationX(targetX)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(1.15f))
            .start()

        b.tabHomeIcon.animate().alpha(if (isHome) 1f else 0.55f).setDuration(180L).start()
        b.tabHomeText.animate().alpha(if (isHome) 1f else 0.55f).setDuration(180L).start()
        b.tabHistoryIcon.animate().alpha(if (isHome) 0.55f else 1f).setDuration(180L).start()
        b.tabHistoryText.animate().alpha(if (isHome) 0.55f else 1f).setDuration(180L).start()

        b.searchRow.visibility = if (isHome) View.VISIBLE else View.GONE
        b.chipsScroll.visibility = if (isHome) View.VISIBLE else View.GONE
        b.historyHeader.visibility = if (isHome) View.GONE else View.VISIBLE

        mainAdapter.showHistoryControls = !isHome
        if (isHome) {
            hideShimmer()
            if (activeChipLabel == "Saved ♥") {
                showSavedFeed()
            } else {
                mainAdapter.submit(lastSearchResults)
                b.statusBanner.visibility = if (lastSearchResults.isEmpty()) View.VISIBLE else View.GONE
                b.emptyIcon.setImageResource(R.drawable.ic_sparkle)
                b.emptyTitle.text = getString(R.string.empty_home_title)
                b.emptySub.text = getString(R.string.empty_home_sub)
                b.btnEmptyRetry.visibility = View.VISIBLE
            }
        } else {
            refreshHistoryList()
        }
    }

    private fun refreshHistoryList() {
        hideShimmer()
        val hist = LocalStore.getHistory(this)
        b.historyHeaderTitle.text = if (hist.isEmpty()) "Watch History" else "Watch History (${hist.size})"
        b.btnClearHistory.visibility = if (hist.isEmpty()) View.GONE else View.VISIBLE
        mainAdapter.submit(hist)
        b.statusBanner.visibility = if (hist.isEmpty()) View.VISIBLE else View.GONE
        b.emptyIcon.setImageResource(R.drawable.ic_nav_history)
        b.emptyTitle.text = getString(R.string.empty_history_title)
        b.emptySub.text = getString(R.string.empty_history_sub)
        b.btnEmptyRetry.visibility = View.GONE
    }

    private fun showSavedFeed() {
        hideShimmer()
        val saved = LocalStore.getHearts(this)
        mainAdapter.showHistoryControls = false
        mainAdapter.submit(saved)
        b.statusBanner.visibility = if (saved.isEmpty()) View.VISIBLE else View.GONE
        b.emptyIcon.setImageResource(R.drawable.ic_heart_filled)
        b.emptyTitle.text = getString(R.string.empty_saved_title)
        b.emptySub.text = getString(R.string.empty_saved_sub)
        b.btnEmptyRetry.visibility = View.GONE
    }

    private fun startShimmer() {
        b.statusBanner.visibility = View.GONE
        b.videoList.visibility = View.GONE
        b.shimmerContainer.visibility = View.VISIBLE
        shimmerAnim?.cancel()
        shimmerAnim = ObjectAnimator.ofFloat(b.shimmerContainer, "alpha", 0.42f, 0.96f).apply {
            duration = 680L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun hideShimmer() {
        shimmerAnim?.cancel()
        shimmerAnim = null
        b.shimmerContainer.alpha = 1f
        b.shimmerContainer.visibility = View.GONE
        b.videoList.visibility = View.VISIBLE
    }

    private fun runSearch(query: String, showInBox: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (showInBox) {
            hideKeyboard()
            if (currentTab != TAB_HOME) switchTab(TAB_HOME)
        }

        val check = RustCore.classify(q)
        if (!check.isAllowedStudy) {
            lastSearchResults = emptyList()
            hideShimmer()
            mainAdapter.submit(emptyList())
            b.statusBanner.visibility = View.VISIBLE
            b.emptyIcon.setImageResource(R.drawable.ic_sparkle)
            b.emptyTitle.text = "Study Topics Only"
            b.emptySub.text = "Search any Physics, Chemistry, Maths, English, Hindi, NCERT or JEE topic."
            b.btnEmptyRetry.visibility = View.VISIBLE
            toast("Filtered: ${check.word.ifEmpty { "study topic required" }}")
            return
        }

        searchJob?.cancel()
        startShimmer()
        searchJob = lifecycleScope.launch {
            try {
                val (_, cards) = UkTubeExtractor.searchStudy(q)
                hideShimmer()
                lastSearchResults = cards
                if (currentTab == TAB_HOME) {
                    mainAdapter.submit(cards)
                    if (cards.isEmpty()) {
                        b.statusBanner.visibility = View.VISIBLE
                        b.emptyTitle.text = "No matching study videos"
                        b.emptySub.text = "Try a chapter name like Electrostatics, Integration, or Organic Chemistry."
                        b.btnEmptyRetry.visibility = View.VISIBLE
                    }
                }
            } catch (e: Exception) {
                hideShimmer()
                b.statusBanner.visibility = View.VISIBLE
                b.emptyTitle.text = "Connection Error"
                b.emptySub.text = e.message ?: "Check your internet and tap below to retry."
                b.btnEmptyRetry.visibility = View.VISIBLE
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val raw = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        if (raw.contains("/shorts/")) {
            toast("Shorts are blocked in UK Tube")
            return
        }
        val vid = UkTubeExtractor.extractVideoId(raw)
        if (vid != null) {
            openVideoByUrl(UkTubeExtractor.watchUrl(vid))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun openVideoCard(card: VideoCard) {
        val check = RustCore.classify("${card.title} ${card.channel}")
        if (!check.isAllowedStudy) {
            toast("Blocked: ${check.word.ifEmpty { "non-study video" }}")
            return
        }
        val resumeMs = if (currentTab == TAB_HISTORY && card.lastPositionSec > 5L && card.durationSec > 10L &&
            card.lastPositionSec < card.durationSec - 10L
        ) {
            card.lastPositionSec * 1000L
        } else 0L
        openVideoByUrl(card.url, resumeMs = resumeMs)
    }

    private fun openVideoByUrl(url: String, forceRefresh: Boolean = false, resumeMs: Long = 0L) {
        if (url.contains("/shorts/")) {
            toast("Shorts are blocked")
            return
        }
        openJob?.cancel()
        openPlayerAnimated()
        b.playerLoading.visibility = View.VISIBLE
        b.nowTitle.text = "Loading crisp stream…"
        b.nowMeta.text = "Connecting over HTTP/2"
        relatedAdapter.submit(emptyList())

        openJob = lifecycleScope.launch {
            try {
                val stream = UkTubeExtractor.resolveStream(url, forceRefresh)
                if (stream.isShort) {
                    closePlayerAnimated()
                    toast("Shorts are blocked")
                    return@launch
                }

                val gate = RustCore.classify("${stream.title} ${stream.channel}", stream.category)
                if (!gate.isAllowedStudy) {
                    closePlayerAnimated()
                    toast("Study-only filter blocked this video")
                    return@launch
                }

                activeStream = stream
                lastSbSkipKey = ""
                activeSegments = emptyList()
                lastDislikes = null

                UkPlayerEngine.playResolved(stream, qualityHeight = 0, resumePositionMs = resumeMs)
                UkPlayerEngine.setSpeed(currentSpeed)
                stopAudioBreath()
                b.audioOnlyOverlay.visibility = View.GONE
                b.playerView.visibility = View.VISIBLE
                b.nowTitle.text = stream.title
                b.nowChannelAvatar.text = (stream.channel.trim().firstOrNull()?.uppercaseChar() ?: 'U').toString()
                b.nowChannelAvatar.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(VideoAdapter.avatarColor(stream.channel))
                }
                b.qualityLabel.text = UkPlayerEngine.currentQualityLabel
                updateHeartUi(stream.videoId)
                updateMetaLine(stream, null)

                if (resumeMs > 0L) {
                    toast("Resumed from ${VideoAdapter.formatDuration(resumeMs / 1000L)}")
                }

                LocalStore.addHistory(
                    this@MainActivity,
                    VideoCard(
                        videoId = stream.videoId,
                        url = stream.url,
                        title = stream.title,
                        channel = stream.channel,
                        durationSec = stream.durationSec,
                        views = stream.viewCount,
                        thumbnailUrl = stream.thumbnailUrl,
                        lastPositionSec = resumeMs / 1000L
                    )
                )

                relatedAdapter.submit(stream.relatedVideos)
                b.upNextLabel.visibility = if (stream.relatedVideos.isEmpty()) View.GONE else View.VISIBLE

                launch { activeSegments = UkTubeExtractor.fetchSponsorSegments(stream.videoId) }
                launch {
                    val d = UkTubeExtractor.fetchDislikes(stream.videoId)
                    if (activeStream?.videoId == stream.videoId) {
                        lastDislikes = d
                        updateMetaLine(stream, d)
                    }
                }
            } catch (e: Exception) {
                b.playerLoading.visibility = View.GONE
                b.nowTitle.text = "Unable to load stream"
                b.nowMeta.text = e.message ?: "Tap back and try again."
            }
        }
    }

    private fun openPlayerAnimated() {
        hideKeyboard()
        if (b.playerContainer.visibility == View.VISIBLE) return
        val h = b.rootLayout.height.takeIf { it > 0 }?.toFloat() ?: 1400f
        b.playerContainer.visibility = View.VISIBLE
        b.playerContainer.translationY = h * 0.22f
        b.playerContainer.alpha = 0f
        b.playerContainer.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(290L)
            .setInterpolator(DecelerateInterpolator(2.3f))
            .start()
        b.floatingDock.animate().translationY(dp(110).toFloat()).alpha(0f).setDuration(200L).start()
    }

    private fun closePlayerAnimated() {
        if (isFullscreen) toggleFullscreen()
        val p = UkPlayerEngine.player()
        val s = activeStream
        if (p != null && s != null) {
            val durSec = if (p.duration > 0) p.duration / 1000L else s.durationSec
            LocalStore.updateHistoryProgress(this, s.videoId, p.currentPosition / 1000L, durSec)
        }
        p?.pause()
        stopAudioBreath()
        b.playerContainer.animate()
            .translationY(dp(180).toFloat())
            .alpha(0f)
            .setDuration(220L)
            .withEndAction {
                b.playerContainer.visibility = View.GONE
                b.playerContainer.translationY = 0f
                b.playerContainer.alpha = 1f
            }.start()
        b.floatingDock.animate().translationY(0f).alpha(1f).setDuration(240L)
            .setInterpolator(OvershootInterpolator(1.1f)).start()
        if (currentTab == TAB_HISTORY) {
            refreshHistoryList()
        }
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        val controller = WindowInsetsControllerCompat(window, b.rootLayout)
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            b.playerMetaSection.visibility = View.GONE
            b.upNextLabel.visibility = View.GONE
            b.relatedList.visibility = View.GONE
            b.playerFrameWrap.setPadding(0, 0, 0, 0)
            b.playerFrameWrap.layoutParams = (b.playerFrameWrap.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            b.playerFrame.layoutParams = b.playerFrame.layoutParams.apply {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
            b.playerMetaSection.visibility = View.VISIBLE
            b.upNextLabel.visibility = if (relatedAdapter.itemCount > 0) View.VISIBLE else View.GONE
            b.relatedList.visibility = View.VISIBLE
            b.playerFrameWrap.layoutParams = (b.playerFrameWrap.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            b.playerFrame.layoutParams = b.playerFrame.layoutParams.apply {
                height = 0
            }
            ViewCompat.requestApplyInsets(b.rootLayout)
        }
    }

    private fun updateMetaLine(s: ResolvedStream, dislikes: Long?) {
        b.nowMeta.text = buildString {
            append(s.channel)
            if (s.viewCount > 0) append(" • ${VideoAdapter.formatCount(s.viewCount)}")
            if (s.likeCount > 0) append(" • 👍 ${VideoAdapter.formatCount(s.likeCount)}")
            if (dislikes != null) append(" • 👎 ${VideoAdapter.formatCount(dislikes)}")
        }
    }

    private fun toggleAudioOnly() {
        val s = activeStream ?: return
        val pos = UkPlayerEngine.player()?.currentPosition ?: 0L
        if (UkPlayerEngine.isAudioOnly) {
            UkPlayerEngine.playResolved(s, qualityHeight = 0, resumePositionMs = pos)
            stopAudioBreath()
            b.audioOnlyOverlay.visibility = View.GONE
            b.playerView.visibility = View.VISIBLE
            b.qualityLabel.text = UkPlayerEngine.currentQualityLabel
        } else {
            UkPlayerEngine.playResolved(s, qualityHeight = -1, resumePositionMs = pos)
            b.qualityLabel.text = "Audio Only"
            showAudioCover(s)
        }
    }

    private fun showAudioCover(s: ResolvedStream) {
        b.audioOnlyOverlay.visibility = View.VISIBLE
        b.audioThumb.load(s.thumbnailUrl)
        b.audioBgTint.load(s.thumbnailUrl)
        b.audioStatusText.text = "Audio-Only • Screen-off Ready"
        startAudioBreath()
        toast("Audio keeps playing with screen off")
    }

    private fun startAudioBreath() {
        audioBreathAnim?.cancel()
        audioBreathAnim = ObjectAnimator.ofFloat(b.audioArtCard, "scaleX", 0.96f, 1.04f).apply {
            duration = 2000L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { va -> b.audioArtCard.scaleY = va.animatedValue as Float }
            start()
        }
    }

    private fun stopAudioBreath() {
        audioBreathAnim?.cancel()
        audioBreathAnim = null
        b.audioArtCard.scaleX = 1f
        b.audioArtCard.scaleY = 1f
    }

    private fun toggleCurrentHeart() {
        val s = activeStream ?: return
        val card = VideoCard(
            s.videoId, s.url, s.title, s.channel, s.durationSec, s.viewCount, s.thumbnailUrl
        )
        val added = LocalStore.toggleHeart(this, card)
        updateHeartUi(s.videoId)
        bounceView(b.heartIcon)
        toast(if (added) "Saved to your library" else "Removed from saved")
    }

    private fun updateHeartUi(videoId: String) {
        val on = LocalStore.isHearted(this, videoId)
        b.heartIcon.setImageResource(if (on) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
        b.heartLabel.text = if (on) "Saved" else "Save"
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeStream != null) {
            try {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
                )
            } catch (_: Exception) {
                toast("PiP unavailable right now")
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val vis = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        b.playerMetaSection.visibility = vis
        b.upNextLabel.visibility = vis
        b.relatedList.visibility = vis
        b.playerView.useController = !isInPictureInPictureMode
    }

    // ==================== SLEEK ROUNDED BOTTOM SHEET PICKERS ====================

    private fun showOptionSheet(title: String, options: List<Pair<String, String>>, selectedLabel: String, onPick: (Int) -> Unit) {
        val dialog = BottomSheetDialog(this, R.style.Theme_UKTube_BottomSheet)
        val view = layoutInflater.inflate(R.layout.sheet_picker, null)
        view.findViewById<TextView>(R.id.sheetTitle).text = title
        val container = view.findViewById<LinearLayout>(R.id.sheetOptions)

        options.forEachIndexed { idx, (label, sub) ->
            val isActive = label == selectedLabel || selectedLabel.contains(label)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isActive) R.drawable.bg_dock_active_pill else R.drawable.bg_action_pill)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    dialog.dismiss()
                    onPick(idx)
                }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = label
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#F7F7FA"))
            })
            if (sub.isNotBlank()) {
                textCol.addView(TextView(this).apply {
                    text = sub
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#9E9EB0"))
                })
            }
            row.addView(textCol)
            if (isActive) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#00D4FF"))
                })
            }
            container.addView(row)
        }
        dialog.setContentView(view)
        dialog.show()
    }

    private fun showQualitySheet() {
        val s = activeStream ?: return
        val items = mutableListOf<Triple<String, String, Int>>()
        items.add(Triple("Auto Crisp", "Instant native 1080p / 1440p hardware decode", 0))
        s.videoOnlyOptions.map { it.height }.distinct().sortedDescending().forEach { h ->
            val sub = when {
                h >= 2160 -> "4K Ultra HD"
                h >= 1440 -> "QHD Crisp"
                h >= 1080 -> "Full HD"
                h >= 720 -> "HD"
                else -> "Data Saver"
            }
            items.add(Triple("${h}p", sub, h))
        }
        items.add(Triple("Audio Only", "Screen-off background listening", -1))

        showOptionSheet(
            "Video Quality",
            items.map { it.first to it.second },
            UkPlayerEngine.currentQualityLabel
        ) { idx ->
            val (_, _, h) = items[idx]
            val pos = UkPlayerEngine.player()?.currentPosition ?: 0L
            UkPlayerEngine.playResolved(s, qualityHeight = h, resumePositionMs = pos)
            b.qualityLabel.text = UkPlayerEngine.currentQualityLabel
            if (h == -1) {
                showAudioCover(s)
            } else {
                stopAudioBreath()
                b.audioOnlyOverlay.visibility = View.GONE
                b.playerView.visibility = View.VISIBLE
            }
        }
    }

    private fun showSpeedSheet() {
        val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f, 10.0f)
        showOptionSheet(
            "Playback Speed",
            speeds.map { "${it}×" to if (it == 1.0f) "Normal" else "" },
            "${currentSpeed}×"
        ) { idx ->
            currentSpeed = speeds[idx]
            UkPlayerEngine.setSpeed(currentSpeed)
            b.speedLabel.text = "${currentSpeed}×"
        }
    }

    private fun showSleepSheet() {
        val opts = listOf(
            Triple("Off", "Play continuously", 0),
            Triple("15 minutes", "Pause after 15 min", 15),
            Triple("30 minutes", "Pause after 30 min", 30),
            Triple("45 minutes", "Pause after 45 min", 45),
            Triple("60 minutes", "Pause after 1 hour", 60),
            Triple("End of video", "Pause when lecture ends", -1)
        )
        showOptionSheet("Sleep Timer", opts.map { it.first to it.second }, b.sleepLabel.text.toString()) { idx ->
            val (label, _, mins) = opts[idx]
            UkPlayerEngine.setSleepMinutes(mins)
            b.sleepLabel.text = if (mins == 0) "Sleep" else label.replace(" minutes", "m")
            toast("Sleep timer: $label")
        }
    }

    // ==================== UK-AI 1.2 NEON PREMIUM BOTTOM SHEET ====================

    private fun showAiBottomSheet() {
        val dialog = BottomSheetDialog(this, R.style.Theme_UKTube_BottomSheet)
        val view = layoutInflater.inflate(R.layout.sheet_ai, null)
        val msgsBox = view.findViewById<LinearLayout>(R.id.aiMessagesContainer)
        val scroll = view.findViewById<ScrollView>(R.id.aiScroll)
        val input = view.findViewById<EditText>(R.id.aiInput)
        val sendBtn = view.findViewById<View>(R.id.btnAiSend)
        val clearBtn = view.findViewById<View>(R.id.btnAiClear)
        val badgeTap = view.findViewById<View>(R.id.aiBadgeTap)
        val qpRow = view.findViewById<LinearLayout>(R.id.aiQuickPrompts)

        var taps = 0
        var lastTap = 0L
        badgeTap.setOnClickListener {
            val now = System.currentTimeMillis()
            taps = if (now - lastTap < 700L) taps + 1 else 1
            lastTap = now
            if (taps >= 7) {
                taps = 0
                showKeyManagerPasswordDialog()
            }
        }

        fun renderBubbles(thinking: Boolean = false) {
            msgsBox.removeAllViews()
            if (aiMessages.isEmpty() && !thinking) {
                msgsBox.addView(TextView(this).apply {
                    text = if (activeStream != null) {
                        "Ask anything about “${activeStream!!.title.take(70)}” — formulas, summary, MCQs or simple notes."
                    } else {
                        "Ask any Class 12 Physics, Chemistry, Maths, English or Hindi doubt."
                    }
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#9E9EB0"))
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(40), dp(20), dp(20))
                })
                return
            }

            for (m in aiMessages) {
                val isUser = m.role == "user"
                val wrapper = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = if (isUser) Gravity.END else Gravity.START
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                }
                val bubble = TextView(this).apply {
                    text = m.text
                    textSize = 14f
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextColor(if (m.isError) Color.parseColor("#FF9999") else Color.parseColor("#F5F5FA"))
                    setBackgroundResource(if (isUser) R.drawable.bg_ai_bubble_user else R.drawable.bg_ai_bubble_bot)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    maxWidth = dp(295)
                    setOnLongClickListener {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("UK-AI", m.text))
                        toast("Copied answer")
                        true
                    }
                }
                wrapper.addView(bubble)
                msgsBox.addView(wrapper)
            }

            if (thinking) {
                msgsBox.addView(TextView(this).apply {
                    text = "UK-AI is thinking…"
                    textSize = 13f
                    setTextColor(Color.parseColor("#00D4FF"))
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                })
            }
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        fun sendPrompt(text: String) {
            val q = text.trim()
            if (q.isEmpty()) return
            input.setText("")
            aiMessages.add(AiChatMessage("user", q))
            renderBubbles(thinking = true)
            val s = activeStream
            val ctx = if (s != null) {
                "Video: \"${s.title}\" by ${s.channel}\n${s.description.take(1200)}"
            } else ""
            lifecycleScope.launch {
                val res = UkAiClient.ask(this@MainActivity, aiMessages.toList(), s?.url, ctx)
                res.onSuccess { ans -> aiMessages.add(AiChatMessage("model", ans)) }
                    .onFailure { err -> aiMessages.add(AiChatMessage("model", err.message ?: "Error", true)) }
                renderBubbles(thinking = false)
            }
        }

        val prompts = if (activeStream != null) {
            listOf(
                "Summarize" to "Summarize this video in clear, exam-focused points.",
                "Formulas" to "List every key point, definition and formula from this video.",
                "10 MCQs" to "Make 10 board-level MCQs from this video with answers.",
                "Short Notes" to "Write concise revision notes for this video topic."
            )
        } else {
            listOf(
                "Explain Concept" to "Explain this concept simply with an example: ",
                "Solve Numerical" to "Solve this numerical step by step: ",
                "Board Questions" to "Give the most important RBSE Class 12 board questions for: ",
                "Quick Revision" to "Give a one-page quick revision of: "
            )
        }

        prompts.forEach { (label, prompt) ->
            qpRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E6E6F2"))
                setBackgroundResource(R.drawable.bg_subject_chip)
                setPadding(dp(13), dp(7), dp(13), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    bounceView(it)
                    if (prompt.endsWith(": ")) {
                        input.setText(prompt)
                        input.setSelection(prompt.length)
                        input.requestFocus()
                    } else {
                        sendPrompt(prompt)
                    }
                }
            })
        }

        clearBtn.setOnClickListener {
            aiMessages.clear()
            renderBubbles()
        }
        sendBtn.setOnClickListener {
            bounceView(it)
            sendPrompt(input.text.toString())
        }

        renderBubbles()
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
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

    private fun bounceView(v: View) {
        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(75L).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(150L)
                .setInterpolator(OvershootInterpolator(2.2f)).start()
        }.start()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(b.searchInput.windowToken, 0)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(periodicTicker)
        shimmerAnim?.cancel()
        audioBreathAnim?.cancel()
        mediaController?.release()
        mediaController = null
        super.onDestroy()
    }

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_HISTORY = 1
    }
}
