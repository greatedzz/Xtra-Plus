package com.github.andreyasadchy.xtra.ui.chat

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.TextView
import android.widget.MultiAutoCompleteTextView
import android.text.TextWatcher
import com.github.andreyasadchy.xtra.util.chat.Effect
import com.github.andreyasadchy.xtra.util.chat.EffectPainter
import com.github.andreyasadchy.xtra.model.chat.Emote
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.FragmentEmotesBinding
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import com.github.andreyasadchy.xtra.ui.chat.ChatViewModel.Companion.ChatViewModelFactory
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog.Row
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog.Section
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class EmotesFragment : Fragment(R.layout.fragment_emotes) {
    private var effects: EffectMenu? = null
    private val viewModel by viewModels<ChatViewModel>(ownerProducer = { requireParentFragment() }, factoryProducer = { ChatViewModelFactory })

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val chat = requireParentFragment() as ChatFragment
        val prefs = requireContext().prefs()
        val adapter = EmotesAdapter(this, arguments?.getString(CHANNEL).orEmpty(),
            prefs.getString(C.CHAT_IMAGE_QUALITY, "4") ?: "4", prefs.getString(C.CHAT_IMAGE_LIBRARY, "0")) {
            closeSearch()
            chat.appendEmote(it)
        }
        val binding = FragmentEmotesBinding.bind(view)
        val menu = EmoteMenu(binding, adapter, chat::deleteLastToken)
        effects = EffectMenu(binding, adapter, chat.messageInput, { viewModel.menuCatalog.value }, ::closeSearch)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.menuCatalog, viewModel.recentEmotes) { catalog, recent -> catalog to recent }
                    .collect { (catalog, recent) ->
                        menu.update(catalog, recent)
                        effects?.refresh()
                    }
            }
        }
    }

    fun hideMenu() {
        closeSearch()
        effects?.hide()
    }

    private fun closeSearch() {
        val search = view?.findViewById<View>(R.id.menuSearch) ?: return
        if (search.hasFocus()) {
            (search.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(search.windowToken, 0)
            search.clearFocus()
        }
    }

    override fun onDestroyView() {
        effects?.release()
        effects = null
        view?.findViewById<RecyclerView>(R.id.menuGrid)?.adapter = null
        super.onDestroyView()
    }

    companion object {
        private const val CHANNEL = "channel"
        fun newInstance(name: String?) = EmotesFragment().apply { arguments = Bundle().apply { putString(CHANNEL, name) } }
    }
}

internal class EmoteMenu(
    private val ui: FragmentEmotesBinding,
    private val adapter: EmotesAdapter,
    delete: () -> Unit,
) {
    private var catalog = EmoteCatalog(emptyList(), emptyList())
    private var recent = emptyList<RecentEmote>()
    private val grid = GridLayoutManager(ui.root.context, 7)
    private var jump: Section? = null

    init {
        with(ui) {
            menuTitle.isSelected = true
            menuTitle.setOnClickListener { go(Section.RECENT) }
            menuDelete.setOnClickListener { delete() }
            menuClear.setOnClickListener { menuSearch.text.clear() }
            menuRecent.setOnClickListener { go(Section.RECENT) }
            menuChannel.setOnClickListener { go(Section.SEVEN_TV) }
            menuTwitch.setOnClickListener { go(Section.TWITCH) }
            menuGrid.itemAnimator = null
            menuGrid.adapter = this@EmoteMenu.adapter
            menuGrid.layoutManager = grid
            grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) =
                    if (adapter.currentList.getOrNull(position) is Row.Cell) 1 else grid.spanCount
            }
            menuGrid.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                grid.spanCount = ((right - left) / (48f * root.resources.displayMetrics.density)).toInt().coerceIn(1, 7)
                highlight()
            }
            root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                val height = (bottom - top) / root.resources.displayMetrics.density
                menuTop.isVisible = height >= 200 || effectPanel.isVisible
                menuBottom.isVisible = height >= 150 && !effectPanel.isVisible
            }
            menuGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = highlight()
            })
            menuSearch.doAfterTextChanged {
                menuClear.isVisible = !it.isNullOrEmpty()
                render(reset = true)
            }
        }
    }

    fun update(catalog: EmoteCatalog, recent: List<RecentEmote>) {
        this.catalog = catalog
        this.recent = recent
        render(reset = false)
    }

    private fun go(section: Section) {
        ui.menuGrid.stopScroll()
        if (ui.menuSearch.text.isNotEmpty()) {
            jump = section
            ui.menuSearch.text.clear()
        } else {
            // No filtering change: navigate the committed list without waiting for a diff.
            val position = adapter.currentList.indexOf(Row.Header(section))
            if (position >= 0) {
                jump = null
                grid.scrollToPositionWithOffset(position, 0)
            } else {
                jump = section
            }
        }
    }

    private fun render(reset: Boolean) {
        adapter.submitList(catalog.rows(recent, ui.menuSearch.text.toString())) {
            val target = jump
            if (target != null || reset) {
                val position = if (target == null) 0 else adapter.currentList.indexOf(Row.Header(target))
                grid.scrollToPositionWithOffset(position.coerceAtLeast(0), 0)
                jump = null
            }
            highlight()
        }
    }

    private fun highlight() {
        val items = adapter.currentList
        val first = grid.findFirstVisibleItemPosition().coerceAtMost(items.lastIndex)
        val current = if (ui.menuSearch.text.isNotEmpty()) null
            else if (!ui.menuGrid.canScrollVertically(1) && ui.menuGrid.canScrollVertically(-1)) Section.TWITCH
            else (first downTo 0).firstNotNullOfOrNull { (items[it] as? Row.Header)?.section }
        ui.menuRecent.isSelected = current == Section.RECENT
        ui.menuChannel.isSelected = current == Section.SEVEN_TV || current == Section.BETTER_TTV
        ui.menuTwitch.isSelected = current == Section.TWITCH
    }
}

internal class EffectMenu(
    private val ui: FragmentEmotesBinding,
    private val adapter: EmotesAdapter,
    private val input: MultiAutoCompleteTextView,
    private val catalog: () -> EmoteCatalog,
    private val closeSearch: () -> Unit,
) {
    private val buttons = linkedMapOf<String, TextView>()
    private val animate = ui.root.context.prefs().getBoolean(C.ANIMATED_EMOTES, true)
    private var current: Emote? = null
    private val watcher: TextWatcher = input.doAfterTextChanged { refresh() }

    init {
        ui.menuEffects.setOnClickListener {
            closeSearch()
            if (buttons.isEmpty()) buildChoices()
            show(true)
        }
        ui.menuTitle.setOnClickListener {
            if (ui.effectPanel.isVisible) show(false) else ui.menuRecent.performClick()
        }
        ui.effectReset.setOnClickListener { toggle(null) }
    }

    fun hide() {
        if (ui.effectPanel.isVisible) show(false)
    }

    private fun show(effects: Boolean) = with(ui) {
        menuEffects.isSelected = effects
        menuTitle.isSelected = !effects
        effectPanel.isVisible = effects
        menuGrid.isVisible = !effects
        menuSearchBar.isVisible = !effects
        menuBottom.isVisible = !effects
        if (effects) refresh() else clearPreview()
    }

    private fun buildChoices() {
        val context = ui.root.context
        val names = context.resources.getStringArray(R.array.effect_names)
        val padding = (12 * context.resources.displayMetrics.density).toInt()
        Effect.codes.entries.sortedBy { (code, _) -> when {
            code.endsWith("!") -> 0
            code.startsWith("ffz") -> 1
            else -> 2
        } }.forEach { (code, effect) ->
            val button = TextView(context).apply {
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.emote_menu_pad)
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(padding, 0, padding, 0)
                minHeight = padding * 4
                isFocusable = true
                tag = names[effect.ordinal] + "   " + code
                setOnClickListener { toggle(code) }
            }
            buttons[code] = button
            ui.effectChoices.addView(button)
        }
    }

    private fun target(): Effect.Chain? {
        val available = catalog()
        val end = input.selectionEnd.takeIf { it >= 0 } ?: input.length()
        return Effect.target(input.text.toString(), end) { available[it] != null }
    }

    private fun toggle(code: String?) {
        val chain = target() ?: return
        val next = chain.toggle(code)
        input.text.replace(chain.start, chain.end, next)
        input.setSelection(chain.start + next.length)
        input.dismissDropDown()
        refresh()
    }

    fun refresh() {
        if (!ui.effectPanel.isVisible) return
        val chain = target()
        val item = chain?.let { catalog()[it.name] }
        val active = chain?.active.orEmpty()
        if (current !== item) {
            adapter.showPreview(ui.effectPreview, item)
            current = item
        }
        ui.effectPreview.isVisible = item != null
        ui.effectPreview.painter = if (active.isEmpty()) null else EffectPainter(active, animate)
        ui.effectStatus.text = if (item == null) ui.root.context.getString(R.string.effect_select)
            else ui.root.context.getString(R.string.effect_status, item.name, active.size)
        ui.effectReset.isVisible = active.isNotEmpty()
        for ((code, button) in buttons) {
            button.isEnabled = item != null
            button.alpha = if (item == null) 0.55f else 1f
            button.isSelected = code in active
            button.text = (if (button.isSelected) "✓  " else "") + button.tag
        }
    }

    private fun clearPreview() {
        current = null
        ui.effectPreview.painter = null
        adapter.showPreview(ui.effectPreview, null)
    }

    fun release() {
        input.removeTextChangedListener(watcher)
        clearPreview()
    }
}
