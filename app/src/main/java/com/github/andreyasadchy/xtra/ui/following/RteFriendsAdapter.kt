package com.github.andreyasadchy.xtra.ui.following

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.target
import coil3.request.transformations
import coil3.transform.CircleCropTransformation
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.RteFriendBinding
import com.github.andreyasadchy.xtra.util.chat.RteFriend
import com.github.andreyasadchy.xtra.model.ui.Stream

/** A single scroll surface for the account header, recycled friends and account actions. */
internal class RteSection(private val view: View) : RecyclerView.Adapter<RteSection.Holder>() {
    class Holder(view: View) : RecyclerView.ViewHolder(view)
    override fun getItemCount() = 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(view)
    override fun onBindViewHolder(holder: Holder, position: Int) = Unit
}

internal class RteFriendsAdapter(private val openStream: (Stream) -> Unit) : ListAdapter<RteFriend, RteFriendsAdapter.Holder>(
    object : DiffUtil.ItemCallback<RteFriend>() {
        override fun areItemsTheSame(oldItem: RteFriend, newItem: RteFriend) =
            oldItem.login.equals(newItem.login, ignoreCase = true)
        override fun areContentsTheSame(oldItem: RteFriend, newItem: RteFriend) = oldItem == newItem
    }
) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(RteFriendBinding.inflate(LayoutInflater.from(parent.context), parent, false), openStream)

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))
    override fun onViewRecycled(holder: Holder) = holder.clear()

    class Holder(private val ui: RteFriendBinding, private val openStream: (Stream) -> Unit) : RecyclerView.ViewHolder(ui.root) {
        private var request: Disposable? = null

        fun clear() {
            request?.dispose()
            request = null
            ui.avatar.setImageDrawable(null)
            ui.channelList.removeAllViews()
        }

        fun bind(friend: RteFriend) {
            clear()
            val context = itemView.context
            ui.initial.text = friend.name.take(friend.name.offsetByCodePoints(0, 1)).uppercase()
            ui.name.text = friend.name
            ui.name.contentDescription = if (friend.name.equals(friend.login, true)) friend.name
                else "${friend.name} (@${friend.login})"
            ui.presence.isActivated = friend.online
            val watching = friend.online && friend.channels.isNotEmpty()
            ui.activityLabel.isVisible = !watching
            ui.activityLabel.setText(if (friend.online) R.string.online else R.string.rte_offline)
            if (watching) for (channel in friend.channels) {
                val button = LayoutInflater.from(context)
                    .inflate(R.layout.rte_channel, ui.channelList, false) as TextView
                button.text = channel.name
                button.contentDescription = context.getString(R.string.watch_live) + " · " + channel.name
                button.setOnClickListener {
                    openStream(Stream(channelLogin = channel.login, channelName = channel.name))
                }
                ui.channelList.addView(button)
            }
            if (friend.avatar != null) {
                request = context.imageLoader.enqueue(
                    ImageRequest.Builder(context).data(friend.avatar)
                        .listener(onSuccess = { _, _ -> ui.initial.text = "" })
                        .transformations(CircleCropTransformation()).target(ui.avatar).build()
                )
            }
        }
    }
}
