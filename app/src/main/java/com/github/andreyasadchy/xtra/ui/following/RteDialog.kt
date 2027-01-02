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
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.DialogRteBinding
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
        val ui = DialogRteBinding.inflate(layoutInflater)
        val badges = RteBadges.shared
        val account = RteAccount(context, badges)
        val id = account.id
        val name = context.tokenPrefs().getString(C.USERNAME, null) ?: id.orEmpty()
        pendingId = savedInstanceState?.getString("pendingId")?.takeIf { it == id }
        ui.account.text = if (id == null) getString(R.string.rte_login) else "@$name"

        // ACTION_VIEW reuses the browser's own session. A return is not proof of identity.
        ui.profile.setOnClickListener { open("https://ext.rte.net.ru/account") }
        ui.friends.setOnClickListener {
            if (open("https://ext.rte.net.ru/friends") && id != null && !account.linked(id)) pendingId = id
        }

        fun updateFriends(confirm: Boolean = false) {
            syncJob?.cancel()
            ui.roster.text = ""
            if (id == null || account.id != id) {
                ui.friends.isVisible = false
                ui.connect.isVisible = false
                ui.unlink.isVisible = false
                ui.friendStatus.setText(R.string.rte_need_login)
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
                ui.friendStatus.text = getString(R.string.rte_explain, name)
                return
            }
            ui.friendStatus.setText(R.string.loading)
            ui.connect.isEnabled = false
            syncJob = lifecycleScope.launch {
                val list = account.sync(id, confirm)
                if (!isAdded || id != account.id) return@launch
                ui.connect.isEnabled = true
                if (list == null) {
                    ui.friendStatus.setText(R.string.connection_error)
                    return@launch
                }
                pendingId = null
                ui.friends.setText(R.string.rte_manage)
                ui.unlink.isVisible = true
                ui.connect.isVisible = false
                ui.friendStatus.text = buildString {
                    append(getString(R.string.rte_friends)).append(" · ").append(list.online.size + list.offline.size)
                    list.pending?.let { append(" · ").append(getString(R.string.rte_requests, it)) }
                }
                ui.roster.text = buildList {
                    if (list.online.isNotEmpty()) add(getString(R.string.online) + "\n" + list.online.joinToString("\n") { "●  $it" })
                    if (list.offline.isNotEmpty()) add(getString(R.string.offline) + "\n" + list.offline.joinToString("\n") { "○  $it" })
                }.joinToString("\n\n")
            }
        }
        reload = { updateFriends() }
        ui.connect.setOnClickListener { if (pendingId != null && pendingId == id) updateFriends(confirm = true) }
        ui.unlink.setOnClickListener {
            pendingId = null
            account.unlink()
            updateFriends()
        }

        fun render(accepted: Boolean = false) {
            val roster = badges.roster.value
            val listed = id != null && id in roster.users
            val count = if (roster.users.isEmpty()) getString(R.string.rte_unavailable)
                else getString(R.string.rte_counts, roster.users.size, roster.staff.size)
            ui.status.text = when {
                listed -> count + "\n" + getString(R.string.rte_listed)
                accepted -> getString(R.string.rte_pending)
                else -> count
            }
            ui.publish.isVisible = id != null && !listed && !accepted
            ui.publish.isEnabled = true
            ui.publish.setText(R.string.rte_publish)
            ui.notice.isVisible = false
        }
        lifecycleScope.launch {
            badges.refresh()
            if (isAdded) render()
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
                    render(accepted = true)
                    delay(5_000)
                    badges.refresh(force = true)
                    if (isAdded) render(accepted = true)
                } else if (isAdded) {
                    render()
                    ui.status.setText(R.string.rte_publish_error)
                }
            }
        }
        return context.getAlertDialogBuilder().setTitle(R.string.rte_friends).setView(ui.root)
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
