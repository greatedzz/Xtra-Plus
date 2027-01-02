package com.github.andreyasadchy.xtra.ui.following

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.DialogRteBinding
import com.github.andreyasadchy.xtra.databinding.RteHeaderBinding
import com.github.andreyasadchy.xtra.ui.main.MainActivity
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.chat.RteBadges
import com.github.andreyasadchy.xtra.util.getAlertDialogBuilder
import com.github.andreyasadchy.xtra.util.tokenPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RteDialog : DialogFragment() {
    private var reload: (() -> Unit)? = null
    private var pendingId: String? = null
    private var syncJob: Job? = null

    override fun onResume() {
        super.onResume()
        reload?.invoke()
    }

    override fun onPause() {
        syncJob?.cancel()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingId", pendingId)
    }

    override fun onDestroyView() {
        syncJob?.cancel()
        reload = null
        super.onDestroyView()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val scroll = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            itemAnimator = null
        }
        val header = RteHeaderBinding.inflate(layoutInflater, scroll, false)
        val ui = DialogRteBinding.inflate(layoutInflater, scroll, false)
        val badges = RteBadges.shared
        val account = RteAccount(context, badges)
        val id = account.id
        var opening = false
        val friends = RteFriendsAdapter { stream ->
            val main = activity as? MainActivity
            if (main != null && isResumed && !isStateSaved && !opening && id != null && account.linked(id)) {
                opening = true
                dismiss()
                main.startStream(stream)
            }
        }
        scroll.adapter = ConcatAdapter(RteSection(header.root), friends, RteSection(ui.root))
        val name = context.tokenPrefs().getString(C.USERNAME, null) ?: id.orEmpty()
        pendingId = savedInstanceState?.getString("pendingId")?.takeIf { it == id }
        header.account.text = if (id == null) getString(R.string.rte_login) else "@$name"

        // ACTION_VIEW reuses the browser's own session. A return is not proof of identity.
        ui.friends.setOnClickListener {
            if (open("https://ext.rte.net.ru/friends") && id != null && !account.linked(id)) pendingId = id
        }

        fun updateFriends(confirm: Boolean = false) {
            syncJob?.cancel()
            if (id == null || !account.linked(id)) friends.submitList(null)
            if (id == null || account.id != id) {
                ui.friends.isVisible = false
                ui.connect.isVisible = false
                ui.unlink.isVisible = false
                header.friendStatus.setText(R.string.rte_need_login)
                return
            }
            val linked = account.linked(id)
            ui.friends.isVisible = true
            ui.friends.setText(if (linked) R.string.rte_manage else R.string.rte_sign_in)
            ui.unlink.isVisible = linked
            ui.connect.isVisible = !linked && pendingId == id
            ui.connect.isEnabled = true
            ui.connect.text = getString(R.string.rte_connect, name)
            if (!linked && !confirm) {
                header.friendStatus.text = getString(R.string.rte_explain, name)
                return
            }
            if (friends.currentList.isEmpty()) header.friendStatus.setText(R.string.loading)
            ui.connect.isEnabled = false
            syncJob = lifecycleScope.launch {
                var authorize = confirm
                while (true) {
                    val list = account.sync(id, authorize)
                    if (!isAdded) return@launch
                    if (account.id != id) {
                        friends.submitList(null)
                        dismissAllowingStateLoss()
                        return@launch
                    }
                    ui.connect.isEnabled = true
                    if (list == null) {
                        header.friendStatus.setText(R.string.connection_error)
                        if (!account.linked(id)) return@launch
                    } else {
                        pendingId = null
                        ui.friends.setText(R.string.rte_manage)
                        ui.unlink.isVisible = true
                        ui.connect.isVisible = false
                        header.friendStatus.text = buildString {
                            append(getString(R.string.rte_count, list.entries.size))
                            list.pending?.let { append(" · ").append(getString(R.string.rte_requests, it)) }
                        }
                        friends.submitList(list.entries)
                    }
                    // Refresh only while visible. A refresh never grants consent.
                    authorize = false
                    delay(60_000)
                    if (!account.linked(id)) {
                        friends.submitList(null)
                        dismissAllowingStateLoss()
                        return@launch
                    }
                }
            }
        }
        reload = { updateFriends() }
        ui.connect.setOnClickListener { if (pendingId != null && pendingId == id) updateFriends(confirm = true) }
        ui.unlink.setOnClickListener {
            pendingId = null
            account.unlink()
            updateFriends()
        }

        fun renderPublication() {
            ui.publish.isVisible = id != null && id == account.id && id !in badges.roster.value.users
            ui.publish.isEnabled = true
            ui.publish.setText(R.string.rte_publish)
            ui.notice.isVisible = false
        }
        if (id != null) lifecycleScope.launch {
            badges.refresh()
            if (isAdded) renderPublication()
        }
        ui.publish.setOnClickListener {
            if (id == null || id != account.id) {
                dismiss()
                return@setOnClickListener
            }
            if (!ui.notice.isVisible) {
                ui.notice.isVisible = true
                ui.publish.setText(R.string.rte_confirm)
                return@setOnClickListener
            }
            ui.publish.isEnabled = false
            ui.publish.setText(R.string.loading)
            lifecycleScope.launch {
                if (badges.publish(id)) {
                    if (!isAdded) return@launch
                    ui.publish.isVisible = false
                    ui.notice.isVisible = false
                    Toast.makeText(context, R.string.rte_pending, Toast.LENGTH_SHORT).show()
                    delay(5_000)
                    badges.refresh(force = true)
                } else if (isAdded) {
                    renderPublication()
                    Toast.makeText(context, R.string.rte_publish_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
        return context.getAlertDialogBuilder().setTitle(R.string.rte_friends).setView(scroll)
            .setNegativeButton(android.R.string.cancel, null).create()
    }

    private fun open(url: String): Boolean {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.no_browser_found, Toast.LENGTH_LONG).show()
            return false
        }
    }
}
