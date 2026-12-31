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
    private var lastSbSkipKey: String = ""
    private var currentSpeed: Float = 1.0f
    private var isFullscreen: Boolean = false
    private var currentTab: Int = TAB_HOME
    private var activeChipLabel: String = "All"
    private var lastFeedItems: List<VideoCard> = emptyList()

    private var searchJob: Job? = null
    private var openJob: Job? = null
    private var shimmerAnim: ObjectAnimator? = null
    private var audioBreathAnim: ObjectAnimator? = null

    private val neoMessages = mutableListOf<AiChatMessage>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastProgressSaveMs = 0L

    private val ticker = object : Runnable {
        override fun run() {
            val p = UkPlayerEngine.player()
            val s = activeStream
            if (p != null && p.isPlaying && s != null) {
                val pos = p.currentPosition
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
                val now = System.currentTimeMillis()
                if (now - lastProgressSaveMs >= 5000L) {
                    lastProgressSaveMs = now
                    val dur = if (p.duration > 0) p.duration / 1000L else s.durationSec
                    LocalStore.updateHistoryProgress(this@MainActivity, s.videoId, pos / 1000L, dur)
                }
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val categoryChips = listOf(
        "All" to "class 12 physics chemistry maths ncert one shot",
        "Physics" to "class 12 physics one shot ncert",
        "Chemistry" to "class 12 chemistry one shot ncert",
        "Maths" to "class 12 maths ncert solutions",
        "English" to "class 12 english grammar rbse",
        "Hindi" to "class 12 hindi vyakaran rbse",
        "JEE PYQ" to "jee main physics numericals pyq",
        "Saved" to "__SAVED__"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyInsets()
        applyPremiumGradient()
        refreshAccountBadge()
        setupAdapters()
        setupChips()
        setupPlayer()
        setupGestures()
        setupClicks()
        setupBackNavigation()

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            mediaController = try { future.get() } catch (_: Exception) { null }
        }, mainExecutor)

        handleIncomingIntent(intent)
        uiHandler.post(ticker)

        if (intent?.action != Intent.ACTION_VIEW && intent?.action != Intent.ACTION_SEND) {
            selectChip("All", triggerSearch = true)
        }
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(b.rootLayout) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topHeader.setPadding(0, sys.top, 0, 0)
            b.bottomNav.setPadding(0, 0, 0, sys.bottom)
            b.playerFrameWrap.setPadding(0, if (isFullscreen) 0 else sys.top, 0, 0)
            insets
        }
    }

    private fun applyPremiumGradient() {
        b.brandPremium.post {
            val w = b.brandPremium.paint.measureText(b.brandPremium.text.toString()).coerceAtLeast(1f)
            b.brandPremium.paint.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(
                    Color.parseColor("#FFD60A"),
                    Color.parseColor("#FF9F0A"),
                    Color.parseColor("#FF375F")
                ),
                null,
                Shader.TileMode.CLAMP
            )
            b.brandPremium.invalidate()
        }
    }

    private fun refreshAccountBadge() {
        val profile = LocalStore.getProfile(this)
        if (profile != null) {
            val initial = (profile.first.ifEmpty { profile.second }).firstOrNull()?.uppercaseChar() ?: 'U'
            b.accountIcon.visibility = View.GONE
            b.accountInitial.visibility = View.VISIBLE
            b.accountInitial.text = initial.toString()
        } else {
            b.accountIcon.visibility = View.VISIBLE
            b.accountInitial.visibility = View.GONE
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
                refreshHistory()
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

    private fun setupChips() {
        b.chipsRow.removeAllViews()
        for ((label, query) in categoryChips) {
            val chip = TextView(this).apply {
                text = label
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                tag = label
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(32)
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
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
        val query = categoryChips.firstOrNull { it.first == label }?.second ?: return
        if (query != "__SAVED__" && triggerSearch) {
            runSearch(query, closeSearchBar = false)
        }
    }

    private fun updateChipStyles() {
        for (i in 0 until b.chipsRow.childCount) {
            val tv = b.chipsRow.getChildAt(i) as? TextView ?: continue
            val sel = tv.tag == activeChipLabel
            tv.setBackgroundResource(if (sel) R.drawable.yt_chip_selected else R.drawable.yt_chip_idle)
            tv.setTextColor(if (sel) Color.parseColor("#0F0F0F") else Color.parseColor("#F1F1F1"))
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
                toast("Reconnecting…")
                openVideoByUrl(s.url, forceRefresh = true)
            }
        })
    }

    private fun setupGestures() {
        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var startY = 0f
        var dragging = false
        var leftSide = true
        var startVol = 0
        var startBright = 0.5f

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (b.playerView.isControllerFullyVisible) b.playerView.hideController()
                else b.playerView.showController()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val forward = e.x > b.gestureLayer.width.coerceAtLeast(1) * 0.5f
                UkPlayerEngine.seekBy(if (forward) 10_000L else -10_000L)
                b.gestureLayer.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                showSeekBadge(if (forward) "+10 sec" else "−10 sec")
                return true
            }
        })

        b.gestureLayer.setOnTouchListener { v, ev ->
            detector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = ev.y
                    dragging = false
                    leftSide = ev.x < v.width * 0.5f
                    startVol = audioMgr?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                    startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = startY - ev.y
                    if (!dragging && abs(dy) > dp(22)) dragging = true
                    if (dragging) {
                        val ratio = dy / (v.height.coerceAtLeast(1) * 0.85f)
                        if (leftSide) {
                            val next = (startBright + ratio).coerceIn(0.03f, 1.0f)
                            window.attributes = window.attributes.apply { screenBrightness = next }
                            showHud("Brightness ${(next * 100).toInt()}%")
                        } else if (audioMgr != null) {
                            val maxV = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val next = (startVol + (ratio * maxV)).toInt().coerceIn(0, maxV)
                            audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                            showHud("Volume ${(next * 100) / maxV}%")
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        b.gestureHud.animate().alpha(0f).setStartDelay(280L).setDuration(220L)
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
        b.seekBadge.scaleX = 0.85f
        b.seekBadge.scaleY = 0.85f
        b.seekBadge.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120L)
            .withEndAction {
                b.seekBadge.animate().alpha(0f).setStartDelay(320L).setDuration(200L)
                    .withEndAction { b.seekBadge.visibility = View.GONE }.start()
            }.start()
    }

    private fun showHud(text: String) {
        b.gestureHud.animate().cancel()
        b.gestureHud.text = text
        b.gestureHud.visibility = View.VISIBLE
        b.gestureHud.alpha = 1f
    }

    private fun openSearchBar() {
        b.brandBar.visibility = View.GONE
        b.searchBar.visibility = View.VISIBLE
        b.searchBar.alpha = 0f
        b.searchBar.animate().alpha(1f).setDuration(160L).start()
        b.searchInput.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(b.searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSearchBar() {
        hideKeyboard()
        b.searchBar.visibility = View.GONE
        b.brandBar.visibility = View.VISIBLE
    }

    private fun setupClicks() {
        b.btnOpenSearch.setOnClickListener { openSearchBar() }
        b.btnSearchBack.setOnClickListener { closeSearchBar() }
        b.btnAccount.setOnClickListener { showLoginSheet() }
        b.btnTopNeo.setOnClickListener { bounce(it); showNeoSheet() }

        b.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                b.btnSearchClear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        b.btnSearchClear.setOnClickListener { b.searchInput.setText("") }
        b.searchInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                runSearch(b.searchInput.text?.toString()?.trim().orEmpty(), closeSearchBar = false)
                true
            } else false
        }
        b.btnSearchGo.setOnClickListener {
            runSearch(b.searchInput.text?.toString()?.trim().orEmpty(), closeSearchBar = false)
        }
        b.btnEmptyAction.setOnClickListener {
            switchTab(TAB_HOME)
            selectChip("Physics", triggerSearch = true)
        }

        // Watch Page actions
        b.btnAskNeo.setOnClickListener { bounce(it); showNeoSheet() }
        b.btnAudio.setOnClickListener { bounce(it); toggleAudioOnly() }
        b.btnPip.setOnClickListener { bounce(it); enterPipMode() }
        b.btnQuality.setOnClickListener { bounce(it); showQualitySheet() }
        b.btnSpeed.setOnClickListener { bounce(it); showSpeedSheet() }
        b.btnSleep.setOnClickListener { bounce(it); showSleepSheet() }
        b.btnQuickSave.setOnClickListener { bounce(it); toggleCurrentHeart() }
        b.btnFullscreen.setOnClickListener { toggleFullscreen() }
        b.btnClosePlayer.setOnClickListener { closePlayerAnimated() }

        // 2-Tab YouTube Bottom Nav (Home + History ONLY)
        b.tabHome.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            switchTab(TAB_HOME)
        }
        b.tabHistory.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            switchTab(TAB_HISTORY)
        }

        b.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear watch history?")
                .setMessage("Your local watch history will be cleared.")
                .setPositiveButton("Clear") { _, _ ->
                    LocalStore.clearHistory(this)
                    refreshHistory()
                    toast("Watch history cleared")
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
                    b.searchBar.visibility == View.VISIBLE -> closeSearchBar()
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
        b.tabHomeIcon.setImageResource(if (isHome) R.drawable.ic_home_filled else R.drawable.ic_home_outline)
        b.tabHomeIcon.alpha = if (isHome) 1f else 0.65f
        b.tabHomeText.alpha = if (isHome) 1f else 0.65f
        b.tabHistoryIcon.alpha = if (isHome) 0.65f else 1f
        b.tabHistoryText.alpha = if (isHome) 0.65f else 1f

        b.chipsScroll.visibility = if (isHome) View.VISIBLE else View.GONE
        b.historyHeader.visibility = if (isHome) View.GONE else View.VISIBLE
        if (!isHome) closeSearchBar()

        mainAdapter.showHistoryControls = !isHome
        if (isHome) {
            hideShimmer()
            if (activeChipLabel == "Saved") showSavedFeed()
            else {
                mainAdapter.submit(lastFeedItems)
                b.emptyState.visibility = if (lastFeedItems.isEmpty()) View.VISIBLE else View.GONE
                b.emptyIcon.setImageResource(R.drawable.ic_search)
                b.emptyTitle.text = "Try searching to get started"
                b.emptySub.text = "Watch crisp, ad-free lectures instantly."
                b.btnEmptyAction.visibility = View.VISIBLE
            }
        } else {
            refreshHistory()
        }
    }

    private fun refreshHistory() {
        hideShimmer()
        val hist = LocalStore.getHistory(this)
        b.historyTitle.text = if (hist.isEmpty()) "History" else "History (${hist.size})"
        b.btnClearHistory.visibility = if (hist.isEmpty()) View.GONE else View.VISIBLE
        mainAdapter.submit(hist)
        b.emptyState.visibility = if (hist.isEmpty()) View.VISIBLE else View.GONE
        b.emptyIcon.setImageResource(R.drawable.ic_history)
        b.emptyTitle.text = "No watch history yet"
        b.emptySub.text = "Videos you watch stay privately right on this device."
        b.btnEmptyAction.visibility = View.GONE
    }

    private fun showSavedFeed() {
        hideShimmer()
        val saved = LocalStore.getHearts(this)
        mainAdapter.showHistoryControls = false
        mainAdapter.submit(saved)
        b.emptyState.visibility = if (saved.isEmpty()) View.VISIBLE else View.GONE
        b.emptyIcon.setImageResource(R.drawable.ic_bookmark_outline)
        b.emptyTitle.text = "No saved videos yet"
        b.emptySub.text = "Tap Save on any video to bookmark it here."
        b.btnEmptyAction.visibility = View.GONE
    }

    private fun startShimmer() {
        b.emptyState.visibility = View.GONE
        b.videoList.visibility = View.GONE
        b.shimmerContainer.visibility = View.VISIBLE
        shimmerAnim?.cancel()
        shimmerAnim = ObjectAnimator.ofFloat(b.shimmerContainer, "alpha", 0.45f, 0.95f).apply {
            duration = 650L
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

    private fun runSearch(query: String, closeSearchBar: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        hideKeyboard()
        if (closeSearchBar) closeSearchBar()
        if (currentTab != TAB_HOME) switchTab(TAB_HOME)

        val check = RustCore.classify(q)
        if (!check.isAllowedStudy) {
            lastFeedItems = emptyList()
            hideShimmer()
            mainAdapter.submit(emptyList())
            b.emptyState.visibility = View.VISIBLE
            b.emptyIcon.setImageResource(R.drawable.ic_search)
            b.emptyTitle.text = "Blocked query"
            b.emptySub.text = "Try searching Physics, Chemistry, Maths, English, Hindi or NCERT."
            b.btnEmptyAction.visibility = View.VISIBLE
            toast("Filtered: ${check.word.ifEmpty { "study topic required" }}")
            return
        }

        searchJob?.cancel()
        startShimmer()
        searchJob = lifecycleScope.launch {
            try {
                val (_, cards) = UkTubeExtractor.searchStudy(q)
                hideShimmer()
                lastFeedItems = cards
                if (currentTab == TAB_HOME) {
                    mainAdapter.submit(cards)
                    if (cards.isEmpty()) {
                        b.emptyState.visibility = View.VISIBLE
                        b.emptyTitle.text = "No results found"
                        b.emptySub.text = "Try a chapter name like Electrostatics or Calculus."
                        b.btnEmptyAction.visibility = View.VISIBLE
                    }
                }
            } catch (e: Exception) {
                hideShimmer()
                b.emptyState.visibility = View.VISIBLE
                b.emptyTitle.text = "Connection error"
                b.emptySub.text = e.message ?: "Check your internet and try again."
                b.btnEmptyAction.visibility = View.VISIBLE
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
            toast("Shorts are blocked")
            return
        }
        UkTubeExtractor.extractVideoId(raw)?.let { openVideoByUrl(UkTubeExtractor.watchUrl(it)) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun openVideoCard(card: VideoCard) {
        val check = RustCore.classify("${card.title} ${card.channel}")
        if (!check.isAllowedStudy) {
            toast("Blocked video")
            return
        }
        val resumeMs = if (currentTab == TAB_HISTORY && card.lastPositionSec > 5L && card.durationSec > 10L &&
            card.lastPositionSec < card.durationSec - 10L
        ) card.lastPositionSec * 1000L else 0L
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
        b.nowTitle.text = "Loading…"
        b.nowStats.text = ""
        b.nowChannelName.text = ""
        b.likeCount.text = "Like"
        b.dislikeCount.text = ""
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
                    toast("Blocked by study filter")
                    return@launch
                }

                activeStream = stream
                lastSbSkipKey = ""
                activeSegments = emptyList()

                UkPlayerEngine.playResolved(stream, qualityHeight = 0, resumePositionMs = resumeMs)
                UkPlayerEngine.setSpeed(currentSpeed)
                stopAudioBreath()
                b.audioOnlyOverlay.visibility = View.GONE
                b.playerView.visibility = View.VISIBLE

                b.nowTitle.text = stream.title
                b.nowChannelName.text = stream.channel
                b.nowChannelAvatar.text = (stream.channel.trim().firstOrNull()?.uppercaseChar() ?: 'U').toString()
                b.nowChannelAvatar.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(VideoAdapter.avatarColor(stream.channel))
                }
                b.nowStats.text = buildString {
                    if (stream.viewCount > 0) append("${VideoAdapter.formatCount(stream.viewCount)} views")
                    if (stream.durationSec > 0) {
                        if (isNotEmpty()) append(" • ")
                        append(VideoAdapter.formatDuration(stream.durationSec))
                    }
                }
                b.likeCount.text = if (stream.likeCount > 0) VideoAdapter.formatCount(stream.likeCount) else "Like"
                b.qualityLabel.text = UkPlayerEngine.currentQualityLabel.replace("Auto ", "")
                updateSaveUi(stream.videoId)

                if (resumeMs > 0L) toast("Resumed at ${VideoAdapter.formatDuration(resumeMs / 1000L)}")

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

                launch { activeSegments = UkTubeExtractor.fetchSponsorSegments(stream.videoId) }
                launch {
                    val d = UkTubeExtractor.fetchDislikes(stream.videoId)
                    if (activeStream?.videoId == stream.videoId && d != null) {
                        b.dislikeCount.text = VideoAdapter.formatCount(d)
                    }
                }
            } catch (e: Exception) {
                b.playerLoading.visibility = View.GONE
                b.nowTitle.text = "Unable to load video"
                b.nowStats.text = e.message ?: "Retry in a moment."
            }
        }
    }

    private fun openPlayerAnimated() {
        hideKeyboard()
        if (b.playerContainer.visibility == View.VISIBLE) return
        val h = b.rootLayout.height.takeIf { it > 0 }?.toFloat() ?: 1200f
        b.playerContainer.visibility = View.VISIBLE
        b.playerContainer.translationY = h * 0.18f
        b.playerContainer.alpha = 0f
        b.playerContainer.animate().translationY(0f).alpha(1f).setDuration(250L)
            .setInterpolator(DecelerateInterpolator(2.2f)).start()
    }

    private fun closePlayerAnimated() {
        if (isFullscreen) toggleFullscreen()
        val p = UkPlayerEngine.player()
        val s = activeStream
        if (p != null && s != null) {
            val dur = if (p.duration > 0) p.duration / 1000L else s.durationSec
            LocalStore.updateHistoryProgress(this, s.videoId, p.currentPosition / 1000L, dur)
        }
        p?.pause()
        stopAudioBreath()
        b.playerContainer.animate().translationY(dp(160).toFloat()).alpha(0f).setDuration(200L)
            .withEndAction {
                b.playerContainer.visibility = View.GONE
                b.playerContainer.translationY = 0f
                b.playerContainer.alpha = 1f
            }.start()
        if (currentTab == TAB_HISTORY) refreshHistory()
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        val controller = WindowInsetsControllerCompat(window, b.rootLayout)
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            b.playerMetaSection.visibility = View.GONE
            b.relatedList.visibility = View.GONE
            b.playerFrameWrap.setPadding(0, 0, 0, 0)
            b.playerFrameWrap.layoutParams = (b.playerFrameWrap.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            b.playerFrame.layoutParams = b.playerFrame.layoutParams.apply { height = ViewGroup.LayoutParams.MATCH_PARENT }
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
            b.playerMetaSection.visibility = View.VISIBLE
            b.relatedList.visibility = View.VISIBLE
            b.playerFrameWrap.layoutParams = (b.playerFrameWrap.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            b.playerFrame.layoutParams = b.playerFrame.layoutParams.apply { height = 0 }
            ViewCompat.requestApplyInsets(b.rootLayout)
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
            b.qualityLabel.text = UkPlayerEngine.currentQualityLabel.replace("Auto ", "")
        } else {
            UkPlayerEngine.playResolved(s, qualityHeight = -1, resumePositionMs = pos)
            b.qualityLabel.text = "Audio"
            showAudioCover(s)
        }
    }

    private fun showAudioCover(s: ResolvedStream) {
        b.audioOnlyOverlay.visibility = View.VISIBLE
        b.audioThumb.load(s.thumbnailUrl)
        b.audioBgTint.load(s.thumbnailUrl)
        startAudioBreath()
        toast("Audio plays with screen off")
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
        val added = LocalStore.toggleHeart(
            this,
            VideoCard(s.videoId, s.url, s.title, s.channel, s.durationSec, s.viewCount, s.thumbnailUrl)
        )
        updateSaveUi(s.videoId)
        toast(if (added) "Saved" else "Removed from Saved")
    }

    private fun updateSaveUi(videoId: String) {
        b.btnQuickSave.text = if (LocalStore.isHearted(this, videoId)) "Saved" else "Save"
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeStream != null) {
            try {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            } catch (_: Exception) {
                toast("PiP unavailable")
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val vis = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        b.playerMetaSection.visibility = vis
        b.relatedList.visibility = vis
        b.playerView.useController = !isInPictureInPictureMode
    }

    // ==================== PICKER BOTTOM SHEETS ====================

    private fun showOptionSheet(title: String, options: List<Pair<String, String>>, active: String, onPick: (Int) -> Unit) {
        val dialog = BottomSheetDialog(this, R.style.Theme_UKTube_Sheet)
        val v = layoutInflater.inflate(R.layout.sheet_picker, null)
        v.findViewById<TextView>(R.id.sheetTitle).text = title
        val box = v.findViewById<LinearLayout>(R.id.sheetOptions)

        options.forEachIndexed { idx, (label, sub) ->
            val sel = label == active || active.contains(label)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (sel) R.drawable.yt_neo_pill_bg else R.drawable.yt_pill_bg)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    onPick(idx)
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = label
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#F1F1F1"))
            })
            if (sub.isNotBlank()) {
                col.addView(TextView(this).apply {
                    text = sub
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#AAAAAA"))
                })
            }
            row.addView(col)
            if (sel) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#4285F4"))
                })
            }
            box.addView(row)
        }
        dialog.setContentView(v)
        dialog.show()
    }

    private fun showQualitySheet() {
        val s = activeStream ?: return
        val items = mutableListOf(Triple("Auto Crisp", "1080p / 1440p instant start", 0))
        s.videoOnlyOptions.map { it.height }.distinct().sortedDescending().forEach { h ->
            items.add(Triple("${h}p", if (h >= 1080) "HD Crisp" else "", h))
        }
        items.add(Triple("Audio Only", "Screen-off background play", -1))

        showOptionSheet("Quality", items.map { it.first to it.second }, UkPlayerEngine.currentQualityLabel) { idx ->
            val h = items[idx].third
            val pos = UkPlayerEngine.player()?.currentPosition ?: 0L
            UkPlayerEngine.playResolved(s, qualityHeight = h, resumePositionMs = pos)
            b.qualityLabel.text = UkPlayerEngine.currentQualityLabel.replace("Auto ", "")
            if (h == -1) showAudioCover(s)
            else {
                stopAudioBreath()
                b.audioOnlyOverlay.visibility = View.GONE
                b.playerView.visibility = View.VISIBLE
            }
        }
    }

    private fun showSpeedSheet() {
        val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f, 10.0f)
        showOptionSheet("Playback speed", speeds.map { "${it}×" to if (it == 1.0f) "Normal" else "" }, "${currentSpeed}×") { idx ->
            currentSpeed = speeds[idx]
            UkPlayerEngine.setSpeed(currentSpeed)
            b.speedLabel.text = "${currentSpeed}×"
        }
    }

    private fun showSleepSheet() {
        val opts = listOf(
            Triple("Off", "", 0),
            Triple("15 min", "", 15),
            Triple("30 min", "", 30),
            Triple("45 min", "", 45),
            Triple("60 min", "", 60),
            Triple("End of video", "", -1)
        )
        showOptionSheet("Sleep timer", opts.map { it.first to it.second }, b.sleepLabel.text.toString()) { idx ->
            val (label, _, mins) = opts[idx]
            UkPlayerEngine.setSleepMinutes(mins)
            b.sleepLabel.text = if (mins == 0) "Sleep" else label
            toast("Sleep timer: $label")
        }
    }

    // ==================== GOOGLE-STYLE LOGIN SHEET ====================

    private fun showLoginSheet() {
        val dialog = BottomSheetDialog(this, R.style.Theme_UKTube_Sheet)
        val v = layoutInflater.inflate(R.layout.sheet_login, null)
        val formGroup = v.findViewById<View>(R.id.loginFormGroup)
        val signedGroup = v.findViewById<View>(R.id.loginSignedInGroup)
        val nameIn = v.findViewById<EditText>(R.id.loginNameInput)
        val emailIn = v.findViewById<EditText>(R.id.loginEmailInput)
        val submitBtn = v.findViewById<View>(R.id.btnLoginSubmit)
        val signOutBtn = v.findViewById<View>(R.id.btnSignOut)
        val heading = v.findViewById<TextView>(R.id.loginHeading)
        val sub = v.findViewById<TextView>(R.id.loginSub)

        val existing = LocalStore.getProfile(this)
        if (existing != null) {
            formGroup.visibility = View.GONE
            signedGroup.visibility = View.VISIBLE
            heading.text = "Your UK AI Account"
            sub.text = "Signed in locally on this device"
            val displayName = existing.first.ifEmpty { "Student" }
            v.findViewById<TextView>(R.id.signedInName).text = displayName
            v.findViewById<TextView>(R.id.signedInEmail).text = existing.second
            v.findViewById<TextView>(R.id.signedInAvatar).text = displayName.first().uppercaseChar().toString()
        } else {
            formGroup.visibility = View.VISIBLE
            signedGroup.visibility = View.GONE
        }

        submitBtn.setOnClickListener {
            val name = nameIn.text.toString().trim()
            val email = emailIn.text.toString().trim()
            if (name.isEmpty() && email.isEmpty()) {
                toast("Enter your name or email")
                return@setOnClickListener
            }
            LocalStore.saveProfile(this, name.ifEmpty { email.substringBefore("@") }, email)
            refreshAccountBadge()
            dialog.dismiss()
            toast("Welcome to UK AI, ${name.ifEmpty { email.substringBefore("@") }}")
        }

        signOutBtn.setOnClickListener {
            LocalStore.clearProfile(this)
            refreshAccountBadge()
            dialog.dismiss()
            toast("Signed out")
        }

        dialog.setContentView(v)
        dialog.show()
    }

    // ==================== UK AI (NEO) WITH GEMINI SPARKLE ====================

    private fun showNeoSheet() {
        val dialog = BottomSheetDialog(this, R.style.Theme_UKTube_Sheet)
        val v = layoutInflater.inflate(R.layout.sheet_neo, null)
        val msgsBox = v.findViewById<LinearLayout>(R.id.neoMessages)
        val scroll = v.findViewById<ScrollView>(R.id.neoScroll)
        val input = v.findViewById<EditText>(R.id.neoInput)
        val sendBtn = v.findViewById<View>(R.id.btnNeoSend)
        val clearBtn = v.findViewById<View>(R.id.btnNeoClear)
        val badgeTap = v.findViewById<View>(R.id.neoBadgeTap)
        val qpRow = v.findViewById<LinearLayout>(R.id.neoPrompts)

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

        fun render(thinking: Boolean = false) {
            msgsBox.removeAllViews()
            if (neoMessages.isEmpty() && !thinking) {
                msgsBox.addView(TextView(this).apply {
                    text = if (activeStream != null) {
                        "Ask UK AI Neo about “${activeStream!!.title.take(70)}”"
                    } else {
                        "Ask UK AI Neo anything about your studies."
                    }
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#AAAAAA"))
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(40), dp(20), dp(20))
                })
                return
            }
            for (m in neoMessages) {
                val isUser = m.role == "user"
                val wrap = LinearLayout(this).apply {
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
                    setTextColor(if (m.isError) Color.parseColor("#FF9999") else Color.parseColor("#F1F1F1"))
                    setBackgroundResource(if (isUser) R.drawable.yt_bubble_user else R.drawable.yt_bubble_neo)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    maxWidth = dp(295)
                    setOnLongClickListener {
                        (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                            ?.setPrimaryClip(ClipData.newPlainText("UK AI Neo", m.text))
                        toast("Copied")
                        true
                    }
                }
                wrap.addView(bubble)
                msgsBox.addView(wrap)
            }
            if (thinking) {
                msgsBox.addView(TextView(this).apply {
                    text = "UK AI Neo is thinking…"
                    textSize = 13f
                    setTextColor(Color.parseColor("#9B72CB"))
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                })
            }
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        fun send(text: String) {
            val q = text.trim()
            if (q.isEmpty()) return
            input.setText("")
            neoMessages.add(AiChatMessage("user", q))
            render(thinking = true)
            val s = activeStream
            val ctx = if (s != null) "Video: \"${s.title}\" by ${s.channel}\n${s.description.take(1200)}" else ""
            lifecycleScope.launch {
                val res = UkAiClient.ask(this@MainActivity, neoMessages.toList(), s?.url, ctx)
                res.onSuccess { ans -> neoMessages.add(AiChatMessage("model", ans)) }
                    .onFailure { err -> neoMessages.add(AiChatMessage("model", err.message ?: "Error", true)) }
                render(thinking = false)
            }
        }

        val prompts = if (activeStream != null) listOf(
            "Summarize" to "Summarize this video in clear, exam-focused points.",
            "Key formulas" to "List every key point, definition and formula from this video.",
            "10 MCQs" to "Make 10 board-level MCQs from this video with answers.",
            "Short notes" to "Write concise revision notes for this video topic."
        ) else listOf(
            "Explain concept" to "Explain this concept simply with an example: ",
            "Solve numerical" to "Solve this numerical step by step: ",
            "Board questions" to "Give the most important RBSE Class 12 board questions for: ",
            "Quick revision" to "Give a one-page quick revision of: "
        )
        prompts.forEach { (label, prompt) ->
            qpRow.addView(TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#F1F1F1"))
                setBackgroundResource(R.drawable.yt_pill_bg)
                setPadding(dp(13), dp(7), dp(13), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    if (prompt.endsWith(": ")) {
                        input.setText(prompt)
                        input.setSelection(prompt.length)
                        input.requestFocus()
                    } else send(prompt)
                }
            })
        }

        clearBtn.setOnClickListener { neoMessages.clear(); render() }
        sendBtn.setOnClickListener { send(input.text.toString()) }

        render()
        dialog.setContentView(v)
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
                if (RustCore.nativeAiVerifyOrSetPass(pw)) showKeyManagerKeysDialog(pw)
                else toast("Wrong password (min 4 chars)")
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

    private fun bounce(v: View) {
        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(70L).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(130L)
                .setInterpolator(OvershootInterpolator(2f)).start()
        }.start()
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(b.searchInput.windowToken, 0)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        uiHandler.removeCallbacks(ticker)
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
