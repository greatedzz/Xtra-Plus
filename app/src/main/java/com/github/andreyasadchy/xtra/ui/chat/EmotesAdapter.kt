package com.github.andreyasadchy.xtra.ui.chat

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.imageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.target
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.github.andreyasadchy.xtra.BuildConfig
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.FragmentEmotesListItemBinding
import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog.Row
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog.Section
import kotlin.math.roundToInt

internal class EmotesAdapter(
    private val fragment: Fragment,
    private val channel: String,
    private val emoteQuality: String,
    private val imageLibrary: String?,
    private val clickListener: (Emote) -> Unit,
) : ListAdapter<Row, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Row>() {
    override fun areItemsTheSame(oldItem: Row, newItem: Row) = oldItem == newItem
    override fun areContentsTheSame(oldItem: Row, newItem: Row): Boolean {
        if (oldItem !is Row.Cell || newItem !is Row.Cell) return oldItem == newItem
        // Emote.equals only compares names. A replacement may keep the alias but change the image.
        val a = oldItem.emote
        val b = newItem.emote
        return a.name == b.name && a.source == b.source && a.localData == b.localData &&
                a.url1x == b.url1x && a.url2x == b.url2x && a.url3x == b.url3x && a.url4x == b.url4x &&
                a.format == b.format && a.isAnimated == b.isAnimated && a.isOverlayEmote == b.isOverlayEmote
    }
}) {
    override fun getItemViewType(position: Int) = if (getItem(position) is Row.Cell) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == 1) {
            val binding = FragmentEmotesListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return CellHolder(binding.root)
        }
        val text = TextView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val pad = (resources.displayMetrics.density * 8).roundToInt()
            setPadding(pad, pad, pad, pad)
            textSize = 13f
        }
        return object : RecyclerView.ViewHolder(text) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = getItem(position)
        if (row is Row.Cell) {
            (holder as CellHolder).bind(row.emote)
            return
        }
        with(holder.itemView as TextView) {
            ViewCompat.setAccessibilityHeading(this, row is Row.Header)
            setTextColor(Color.parseColor(if (row is Row.Header) "#D8BCFF" else "#BBB6C8"))
            text = when (row) {
                is Row.Header -> when (row.section) {
                    Section.RECENT -> context.getString(R.string.recent_emotes)
                    Section.SEVEN_TV -> context.getString(R.string.emote_menu_name, "7TV", channel).trim()
                    Section.BETTER_TTV -> context.getString(R.string.emote_menu_name, "BetterTTV", channel).trim()
                    Section.TWITCH -> context.getString(R.string.emote_menu_twitch)
                }
                is Row.Empty -> context.getString(when (row.section) {
                    null -> R.string.emote_menu_no_match
                    Section.RECENT -> R.string.emote_menu_recent_empty
                    else -> R.string.emote_menu_empty
                })
                else -> error("Expected a text row")
            }
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is CellHolder) holder.clear()
    }

    private var preview: CellHolder? = null

    fun showPreview(view: ImageView, item: Emote?) {
        preview?.clear()
        preview = if (item != null) CellHolder(view).also { it.bind(item) } else null
        view.setOnClickListener(null)
        view.isClickable = false
        view.contentDescription = item?.name
    }

    private inner class CellHolder(private val image: ImageView) : RecyclerView.ViewHolder(image) {
        private var request: Disposable? = null
        private var glide = false

        fun clear() {
            request?.dispose()
            request = null
            if (glide) Glide.with(image.context.applicationContext).clear(image)
            glide = false
            image.setImageDrawable(null)
        }

        fun bind(item: Emote) {
            clear()
            image.contentDescription = item.name
            image.setOnClickListener { clickListener(item) }
            val url = when (emoteQuality) {
                "4" -> item.url4x ?: item.url3x ?: item.url2x ?: item.url1x
                "3" -> item.url3x ?: item.url2x ?: item.url1x
                "2" -> item.url2x ?: item.url1x
                else -> item.url1x
            } ?: return
            val agent = "Xtra/" + BuildConfig.VERSION_NAME
            if (imageLibrary == "0" || (imageLibrary == "1" && !item.format.equals("webp", true))) {
                val builder = ImageRequest.Builder(image.context).data(url).target(image)
                if (item.thirdParty) builder.httpHeaders(NetworkHeaders.Builder().add("User-Agent", agent).build())
                request = image.context.imageLoader.enqueue(builder.build())
            } else {
                glide = true
                val model = if (item.thirdParty) GlideUrl(url) { mapOf("User-Agent" to agent) } else url
                Glide.with(fragment).load(model).diskCacheStrategy(DiskCacheStrategy.DATA).into(image)
            }
        }
    }
}
