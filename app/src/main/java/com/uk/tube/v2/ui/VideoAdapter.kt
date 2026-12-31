package com.uk.tube.v2.ui

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.uk.tube.v2.core.VideoCard
import com.uk.tube.v2.databinding.ItemVideoBinding

class VideoAdapter(
    private val onClick: (VideoCard) -> Unit,
    private val onPrefetch: (VideoCard) -> Unit
) : RecyclerView.Adapter<VideoAdapter.VH>() {

    private var items: List<VideoCard> = emptyList()

    fun submit(newItems: List<VideoCard>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.bind(item)
    }

    override fun getItemCount(): Int = items.size

    inner class VH(private val b: ItemVideoBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: VideoCard) {
            b.title.text = item.title
            b.subtitle.text = buildString {
                if (item.channel.isNotBlank()) append(item.channel)
                if (item.views > 0) {
                    if (isNotEmpty()) append(" • ")
                    append(formatCount(item.views)).append(" views")
                }
            }
            b.duration.text = formatDuration(item.durationSec)
            b.duration.visibility = if (item.durationSec > 0) android.view.View.VISIBLE else android.view.View.GONE
            b.thumb.load(item.thumbnailUrl) {
                crossfade(false)
            }
            // Prefetch stream manifest on finger DOWN so playback starts faster on finger UP!
            b.root.setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN) {
                    onPrefetch(item)
                }
                false
            }
            b.root.setOnClickListener { onClick(item) }
        }
    }

    companion object {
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
    }
}
