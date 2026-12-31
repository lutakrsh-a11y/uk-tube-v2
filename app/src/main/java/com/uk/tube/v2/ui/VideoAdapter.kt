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

        // Silky staggered entrance animation on fresh cards
        if (position > lastAnimatedPos && position < 10) {
            holder.itemView.alpha = 0f
            holder.itemView.translationY = 44f
            holder.itemView.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(320L)
                .setStartDelay((position * 38L).coerceAtMost(220L))
                .setInterpolator(DecelerateInterpolator(2.2f))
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

            // Deterministic vibrant avatar badge per channel
            val initial = item.channel.trim().firstOrNull()?.uppercaseChar() ?: 'U'
            b.channelAvatar.text = initial.toString()
            b.channelAvatar.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(avatarColor(item.channel))
            }

            b.duration.text = formatDuration(item.durationSec)
            b.duration.visibility = if (item.durationSec > 0) View.VISIBLE else View.GONE

            // Resume progress bar for native watch history
            val pct = item.progressPercent
            if (showHistoryControls && pct > 0) {
                b.watchProgress.visibility = View.VISIBLE
                b.watchProgress.progress = pct
            } else {
                b.watchProgress.visibility = View.GONE
            }

            // Remove button shown on History tab
            if (showHistoryControls && onRemove != null) {
                b.btnRemoveItem.visibility = View.VISIBLE
                b.btnRemoveItem.setOnClickListener {
                    b.root.animate()
                        .alpha(0f)
                        .translationX(-80f)
                        .setDuration(180L)
                        .withEndAction { onRemove.invoke(item) }
                        .start()
                }
            } else {
                b.btnRemoveItem.visibility = View.GONE
                b.btnRemoveItem.setOnClickListener(null)
            }

            b.thumb.load(item.thumbnailUrl) {
                crossfade(180)
            }

            // Tactile spring press-to-scale + finger-down stream prefetch
            b.root.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        onPrefetch(item)
                        v.animate().scaleX(0.972f).scaleY(0.972f).setDuration(90L).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(160L)
                            .setInterpolator(DecelerateInterpolator()).start()
                    }
                }
                false
            }
            b.root.setOnClickListener { onClick(item) }
        }
    }

    companion object {
        private val AVATAR_PALETTE = intArrayOf(
            Color.parseColor("#635BFF"),
            Color.parseColor("#0A84FF"),
            Color.parseColor("#FF2D55"),
            Color.parseColor("#FF9F0A"),
            Color.parseColor("#30D158"),
            Color.parseColor("#BF5AF2"),
            Color.parseColor("#00C7BE")
        )

        fun avatarColor(name: String): Int {
            val h = abs(name.hashCode())
            return AVATAR_PALETTE[h % AVATAR_PALETTE.size]
        }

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
            val diffSec = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60 -> "Just now"
                diffSec < 3600 -> "${diffSec / 60}m ago"
                diffSec < 86400 -> "${diffSec / 3600}h ago"
                diffSec < 604800 -> "${diffSec / 86400}d ago"
                else -> "${diffSec / 604800}w ago"
            }
        }

        private val DIFF = object : DiffUtil.ItemCallback<VideoCard>() {
            override fun areItemsTheSame(oldItem: VideoCard, newItem: VideoCard): Boolean =
                oldItem.videoId == newItem.videoId

            override fun areContentsTheSame(oldItem: VideoCard, newItem: VideoCard): Boolean =
                oldItem == newItem
        }
    }
}
