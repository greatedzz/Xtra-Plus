package com.github.andreyasadchy.xtra.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.github.andreyasadchy.xtra.BuildConfig
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.DialogStreamProxyEditBinding
import com.github.andreyasadchy.xtra.util.Diagnostics
import com.github.andreyasadchy.xtra.util.EmoteProfiles
import com.github.andreyasadchy.xtra.util.EmoteProxy
import com.github.andreyasadchy.xtra.util.getAlertDialogBuilder

internal fun PreferenceFragmentCompat.setupPlusSettings() {
    val context = requireContext()
    findPreference<SwitchPreferenceCompat>(Diagnostics.KEY)?.setOnPreferenceChangeListener { _, value ->
        Diagnostics.configure(value == true)
        true
    }
    findPreference<Preference>("plus_copy_log")?.setOnPreferenceClickListener {
        val header = "Xtra+ ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}"
        val text = header + "\n" + Diagnostics.snapshot()
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Xtra+", text))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.plus_copied, Toast.LENGTH_SHORT).show()
        true
    }

    val preference = findPreference<Preference>("plus_emote_proxy") ?: return
    val profiles = EmoteProfiles(context)
    fun summary() {
        preference.summary = getString(R.string.plus_proxy_summary, profiles.selected?.label ?: getString(R.string.disabled))
    }
    summary()
    preference.setOnPreferenceClickListener {
        val items = listOf(getString(R.string.disabled)) + profiles.profiles.map { it.label }
        var choice = profiles.index
        val dialog = context.getAlertDialogBuilder()
            .setTitle(R.string.plus_proxy_title)
            .setSingleChoiceItems(items.toTypedArray(), choice + 1) { d, which ->
                choice = which - 1
                (d as AlertDialog).getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = choice >= 0
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                profiles.select(choice)
                summary()
            }
            .setNegativeButton(R.string.add_proxy) { _, _ ->
                editEmoteProxy(profiles, profiles.profiles.size, ::summary)
            }
            .setNeutralButton(R.string.plus_edit) { _, _ -> editEmoteProxy(profiles, choice, ::summary) }
            .show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = choice >= 0
        true
    }
}

private fun PreferenceFragmentCompat.editEmoteProxy(profiles: EmoteProfiles, index: Int, updated: () -> Unit) {
    val context = requireContext()
    val binding = DialogStreamProxyEditBinding.inflate(layoutInflater)
    val profile = profiles.profiles.getOrNull(index)
    binding.proxyMediaPlaylistCheckBox.visibility = View.GONE
    binding.proxyMultivariantPlaylistCheckBox.visibility = View.GONE
    binding.proxyPlaybackAccessTokenCheckBox.visibility = View.GONE
    binding.hostInput.editText?.setText(profile?.host)
    binding.portInput.editText?.setText(profile?.port?.toString())
    binding.userInput.editText?.setText(profile?.user)
    binding.passwordInput.editText?.setText(profile?.password)
    val dialog = context.getAlertDialogBuilder()
        .setTitle(R.string.plus_proxy_http)
        .setView(binding.root)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.plus_save_enable, null)
        .apply {
            if (profile != null) setNeutralButton(R.string.delete) { _, _ ->
                context.getAlertDialogBuilder().setMessage(R.string.delete_proxy_message)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        profiles.delete(index)
                        updated()
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val parsed = EmoteProxy.parse(binding.hostInput.editText?.text.toString(), binding.portInput.editText?.text.toString(),
            binding.userInput.editText?.text.toString(), binding.passwordInput.editText?.text.toString())
        if (parsed == null) {
            binding.hostInput.error = getString(R.string.plus_invalid_proxy)
        } else {
            profiles.save(index, parsed)
            updated()
            dialog.dismiss()
        }
    }
}
