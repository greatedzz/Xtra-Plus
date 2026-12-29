package com.github.andreyasadchy.xtra.ui.chat

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.EffectOptionBinding
import com.github.andreyasadchy.xtra.ui.view.EffectPreview
import com.github.andreyasadchy.xtra.util.chat.Effect
import com.github.andreyasadchy.xtra.util.chat.EffectPainter

internal class EffectOptions(
    private val source: EffectPreview,
    private val animate: Boolean,
    private val onChoice: (String) -> Unit,
) : RecyclerView.Adapter<EffectOptions.Holder>() {
    private val labels = source.resources.getStringArray(R.array.effect_names)
    private val example = requireNotNull(source.context.getDrawable(R.drawable.effect_sample)).apply {
        setBounds(0, 0, intrinsicWidth, intrinsicHeight)
    }
    private fun group(code: String) = when {
        code.endsWith("!") -> "BetterTTV"
        code.startsWith("ffz") -> "FrankerFaceZ"
        else -> source.context.getString(R.string.effect_plus_group)
    }

    val codes = Effect.codes.keys.sortedBy { when {
        it.endsWith("!") -> 0
        it.startsWith("ffz") -> 1
        else -> 2
    } }
    private var active = emptyList<String>()

    fun select(next: List<String>) {
        if (next == active) return
        val before = active
        active = next
        codes.forEachIndexed { index, code ->
            if ((code in before) != (code in next)) notifyItemChanged(index)
        }
    }

    class Holder(val ui: EffectOptionBinding) : RecyclerView.ViewHolder(ui.root)

    override fun getItemCount() = codes.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ui = EffectOptionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        ui.sample.source = source
        ui.sample.example = example
        ViewCompat.setAccessibilityHeading(ui.groupTitle, true)
        return Holder(ui)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.ui) {
        val token = codes[position]
        val effect = Effect.codes.getValue(token)
        groupTitle.isVisible = position == 0 || group(codes[position - 1]) != group(token)
        if (groupTitle.isVisible) groupTitle.text = group(token)
        sample.tight = effect == Effect.TIGHT
        sample.painter = EffectPainter(listOf(token), animate)
        sample.invalidate()
        choice.isSelected = token in active
        label.text = labels[effect.ordinal]
        code.text = if (choice.isSelected) "✓ $token" else token
        code.setTextColor(if (choice.isSelected) Color.rgb(226, 205, 255) else Color.rgb(172, 168, 184))
        choice.setOnClickListener { onChoice(token) }
    }
}
