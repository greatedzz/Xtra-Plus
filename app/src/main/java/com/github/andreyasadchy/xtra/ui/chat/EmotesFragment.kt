package com.github.andreyasadchy.xtra.ui.chat

import android.content.Context
import android.widget.MultiAutoCompleteTextView
import android.text.TextWatcher
import com.github.andreyasadchy.xtra.util.chat.Effect
import com.github.andreyasadchy.xtra.util.chat.EffectPainter
import com.github.andreyasadchy.xtra.model.chat.Emote
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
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
    private val animate = ui.root.context.prefs().getBoolean(C.ANIMATED_EMOTES, true)
    private val options = EffectOptions(ui.effectPreview, animate, ::toggle)
    private val overlay = ui.root.context.prefs().getBoolean(C.CHAT_ZERO_WIDTH, true)
    private var current = emptyList<Emote>()
    private var example: Emote? = null
    private var lastTarget = emptyList<String>()
    private var cursor = -1
    private val caretWatcher = ViewTreeObserver.OnPreDrawListener {
        if (input.selectionEnd != cursor) refresh()
        true
    }
    private val watcher: TextWatcher = input.doAfterTextChanged { refresh() }

    init {
        ui.effectChoices.itemAnimator = null
        ui.effectChoices.adapter = options
        ui.effectPreview.onFrame = {
            val rows = ui.effectChoices
            for (i in 0 until rows.childCount) {
                rows.getChildAt(i).findViewById<View>(R.id.sample)?.invalidate()
            }
        }
        ui.menuEffects.setOnClickListener {
            closeSearch()
            show(true)
        }
        ui.menuTitle.setOnClickListener {
            if (ui.effectPanel.isVisible) show(false) else ui.menuRecent.performClick()
        }
        ui.effectReset.setOnClickListener { toggle(null) }
        ui.effectOther.setOnClickListener {
            val next = catalog().randomChannel7tv(current.firstOrNull())
            if (next != null) {
                example = next
                refresh()
            }
        }
    }

    fun hide() {
        if (ui.effectPanel.isVisible) show(false)
    }

    private fun show(effects: Boolean) = with(ui) {
        if (effects != effectPanel.isVisible) {
            if (effects) input.viewTreeObserver.addOnPreDrawListener(caretWatcher)
            else input.viewTreeObserver.removeOnPreDrawListener(caretWatcher)
        }
        menuEffects.isSelected = effects
        menuTitle.isSelected = !effects
        effectPanel.isVisible = effects
        menuGrid.isVisible = !effects
        menuSearchBar.isVisible = !effects
        menuBottom.isVisible = !effects
        if (effects) refresh() else clearPreview()
    }

    private fun target(): Effect.Chain {
        val available = catalog()
        val end = input.selectionEnd.takeIf { it >= 0 } ?: input.length()
        val text = input.text.toString()
        return Effect.target(text, end, overlay = {
            overlay && available[it]?.isOverlayEmote == true
        }) { available[it] != null } ?: Effect.pending(text, end)
    }

    private fun toggle(code: String?) {
        val chain = target()
        var next = chain.toggle(code)
        if (chain.name.isEmpty() && next.isNotEmpty()) {
            if (chain.start > 0 && !input.text[chain.start - 1].isWhitespace()) next = " $next"
            if (chain.end < input.length() && !input.text[chain.end].isWhitespace()) next += " "
        }
        input.text.replace(chain.start, chain.end, next)
        input.setSelection(chain.start + next.length)
        input.dismissDropDown()
        refresh()
    }

    fun refresh() {
        if (!ui.effectPanel.isVisible) return
        cursor = input.selectionEnd
        val chain = target()
        val available = catalog()
        if (lastTarget != chain.names) example = null
        lastTarget = chain.names
        example = example?.name?.let { available[it] }?.takeIf { it.source == Emote.CHANNEL_STV }
        val items = example?.let { listOf(it) } ?: chain.names.mapNotNull { available[it] }
        val item = items.firstOrNull()
        val active = chain.active
        if (current.size != items.size || items.indices.any { current[it] !== items[it] }) {
            adapter.showPreview(ui.effectPreview, items)
            current = items
        }
        ui.effectPreview.isVisible = item != null
        ui.effectPreview.painter = if (active.isEmpty()) null else EffectPainter(active, animate)
        val context = ui.root.context
        ui.effectStatus.text = when {
            example != null -> context.getString(R.string.effect_example, example?.name)
            item != null -> chain.names.joinToString(" + ")
            else -> context.getString(R.string.effect_select)
        }
        ui.effectOther.isEnabled = available.hasAlternative7tv(item)
        ui.effectOther.alpha = if (ui.effectOther.isEnabled) 1f else .55f
        ui.effectStatus.isVisible = active.isEmpty()
        ui.effectReset.isVisible = active.isNotEmpty()
        if (active.isNotEmpty()) ui.effectReset.text = context.getString(R.string.effect_reset, active.size)
        options.select(active)
    }

    private fun clearPreview() {
        current = emptyList()
        example = null
        lastTarget = emptyList()
        ui.effectPreview.painter = null
        adapter.showPreview(ui.effectPreview, emptyList())
    }

    fun release() {
        input.viewTreeObserver.removeOnPreDrawListener(caretWatcher)
        input.removeTextChangedListener(watcher)
        ui.effectChoices.adapter = null
        ui.effectPreview.onFrame = null
        clearPreview()
    }
}
