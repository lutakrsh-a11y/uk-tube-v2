package com.uk.tube.v2.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.uk.tube.v2.core.VideoCard
import com.uk.tube.v2.databinding.ItemVideoBinding
import kotlin.math.abs

class VideoAdapter(
    private val onClick: (VideoCard) -> Unit,
    private val onPrefetch: (VideoCard) -> Unit,
    private val onRemove: ((VideoCard) -> Unit)? = null
) : ListAdapter<VideoCard, VideoAdapter.VH>(DIFF) {

    var showHistoryControls: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    private var lastAnimatedPos = -1

    fun submit(newItems: List<VideoCard>, resetAnim: Boolean = true) {
        if (resetAnim) lastAnimatedPos = -1
        submitList(newItems.toList())
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.bind(item)

        if (position > lastAnimatedPos && position < 8) {
            holder.itemView.alpha = 0f
            holder.itemView.translationY = 26f
            holder.itemView.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setStartDelay((position * 28L).coerceAtMost(140L))
                .setInterpolator(DecelerateInterpolator(2f))
                .start()
            lastAnimatedPos = position
        } else {
            holder.itemView.alpha = 1f
            holder.itemView.translationY = 0f
        }
    }

    override fun onViewDetachedFromWindow(holder: VH) {
        holder.itemView.animate().cancel()
        super.onViewDetachedFromWindow(holder)
    }

    inner class VH(private val b: ItemVideoBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: VideoCard) {
            b.title.text = item.title
            b.subtitle.text = buildString {
                if (item.channel.isNotBlank()) append(item.channel)
                if (showHistoryControls && item.watchedAtMs > 0L) {
                    if (isNotEmpty()) append(" • ")
                    append(relativeTime(item.watchedAtMs))
                } else if (item.views > 0) {
                    if (isNotEmpty()) append(" • ")
                    append(formatCount(item.views)).append(" views")
                }
            }

            val initial = item.channel.trim().firstOrNull()?.uppercaseChar() ?: 'U'
            b.channelAvatar.text = initial.toString()
            b.channelAvatar.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(avatarColor(item.channel))
            }

            b.duration.text = formatDuration(item.durationSec)
            b.duration.visibility = if (item.durationSec > 0) View.VISIBLE else View.GONE

            val pct = item.progressPercent
            if (showHistoryControls && pct > 0) {
                b.watchProgress.visibility = View.VISIBLE
                b.watchProgress.progress = pct
            } else {
                b.watchProgress.visibility = View.GONE
            }

            if (showHistoryControls && onRemove != null) {
                b.btnRemoveItem.visibility = View.VISIBLE
                b.btnRemoveItem.setOnClickListener {
                    b.root.animate()
                        .alpha(0f)
                        .translationX(-70f)
                        .setDuration(170L)
                        .withEndAction { onRemove.invoke(item) }
                        .start()
                }
            } else {
                b.btnRemoveItem.visibility = View.GONE
                b.btnRemoveItem.setOnClickListener(null)
            }

            b.thumb.load(item.thumbnailUrl) {
                crossfade(160)
            }

            // Finger-down prefetch for instant crisp playback
            b.root.setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    onPrefetch(item)
                }
                false
            }
            b.root.setOnClickListener { onClick(item) }
        }
    }

    companion object {
        private val PALETTE = intArrayOf(
            Color.parseColor("#E53935"),
            Color.parseColor("#1E88E5"),
            Color.parseColor("#8E24AA"),
            Color.parseColor("#00897B"),
            Color.parseColor("#F4511E"),
            Color.parseColor("#3949AB"),
            Color.parseColor("#43A047")
        )

        fun avatarColor(name: String): Int = PALETTE[abs(name.hashCode()) % PALETTE.size]

        fun formatDuration(sec: Long): String {
            if (sec <= 0) return ""
            val h = sec / 3600
            val m = (sec % 3600) / 60
            val s = sec % 60
            return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
            else String.format("%d:%02d", m, s)
        }

        fun formatCount(n: Long): String = when {
            n >= 1_000_000_000L -> String.format("%.1fB", n / 1e9)
            n >= 1_000_000L -> String.format("%.1fM", n / 1e6)
            n >= 1_000L -> String.format("%.1fK", n / 1e3)
            else -> n.toString()
        }

        fun relativeTime(tsMs: Long): String {
            val d = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0L)
            return when {
                d < 60 -> "Just now"
                d < 3600 -> "${d / 60}m ago"
                d < 86400 -> "${d / 3600}h ago"
                d < 604800 -> "${d / 86400}d ago"
                else -> "${d / 604800}w ago"
            }
        }

        private val DIFF = object : DiffUtil.ItemCallback<VideoCard>() {
            override fun areItemsTheSame(a: VideoCard, b: VideoCard): Boolean = a.videoId == b.videoId
            override fun areContentsTheSame(a: VideoCard, b: VideoCard): Boolean = a == b
        }
    }
}
