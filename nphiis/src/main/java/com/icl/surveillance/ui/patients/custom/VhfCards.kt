package com.icl.surveillance.ui.patients.custom

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import androidx.appcompat.widget.SwitchCompat
import com.icl.surveillance.R
import com.icl.surveillance.databinding.ItemVhfActionCardBinding
import com.icl.surveillance.databinding.ItemVhfContactCardBinding
import com.icl.surveillance.databinding.ItemVhfStatTileBinding

/** Colour pairs (accent on a light tint) used by the VHF contact cards. */
enum class CardTone(@ColorRes val accent: Int, @ColorRes val tint: Int) {
    INFO(R.color.home_icon_tint, R.color.home_icon_container_background),
    ALERT(R.color.account_danger_action, R.color.card_tone_alert_tint),
    SUCCESS(R.color.selection_sheet_secondary_icon_tint, R.color.selection_sheet_secondary_icon_bg),
    WARNING(R.color.card_tone_warning_accent, R.color.card_tone_warning_tint),
    NEUTRAL(R.color.home_card_chevron_tint, R.color.home_surface_background),
}

/** Builds the cards used on the VHF Daily Follow Up and Contacts tabs. */
object VhfCards {

    /**
     * A next-step card: icon, title and a line of context, with at most one action button.
     * Without [actionText] it is an information card.
     */
    fun action(
        parent: ViewGroup,
        tone: CardTone,
        @DrawableRes icon: Int,
        title: String,
        message: String,
        actionText: String? = null,
        @DrawableRes actionIcon: Int? = null,
        onAction: (() -> Unit)? = null,
    ): View {
        val context = parent.context
        val accent = ContextCompat.getColor(context, tone.accent)
        val binding = ItemVhfActionCardBinding.inflate(LayoutInflater.from(context), parent, false)
        binding.actionCard.setCardBackgroundColor(ContextCompat.getColor(context, tone.tint))
        binding.actionCard.setStrokeColor(withAlpha(accent, 0x40))
        binding.actionIcon.setImageResource(icon)
        binding.actionIcon.imageTintList = ColorStateList.valueOf(accent)
        binding.actionTitle.text = title
        binding.actionTitle.setTextColor(accent)
        binding.actionMessage.text = message
        binding.actionMessage.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        if (actionText != null && onAction != null) {
            binding.actionButton.text = actionText
            binding.actionButton.backgroundTintList = ColorStateList.valueOf(accent)
            actionIcon?.let { binding.actionButton.setIconResource(it) }
            binding.actionButton.setOnClickListener { onAction() }
        } else {
            binding.actionButton.visibility = View.GONE
        }
        return binding.root
    }

    /** A row of summary figures: (label, value, tone). */
    fun stats(parent: ViewGroup, items: List<Triple<String, String, CardTone>>): View {
        val context = parent.context
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 4, 0, 4) }
        }
        items.forEach { (label, value, tone) ->
            val tile = ItemVhfStatTileBinding.inflate(LayoutInflater.from(context), row, false)
            tile.root.setCardBackgroundColor(ContextCompat.getColor(context, tone.tint))
            tile.statValue.text = value
            tile.statValue.setTextColor(ContextCompat.getColor(context, tone.accent))
            tile.statLabel.text = label
            row.addView(tile.root)
        }
        return row
    }

    /** A tappable contact card with initials, name, EPID and a status pill. */
    fun contact(
        parent: ViewGroup,
        name: String,
        epid: String,
        status: String,
        tone: CardTone,
        onClick: () -> Unit,
    ): View {
        val context = parent.context
        val accent = ContextCompat.getColor(context, tone.accent)
        val tint = ContextCompat.getColor(context, tone.tint)
        val binding = ItemVhfContactCardBinding.inflate(LayoutInflater.from(context), parent, false)
        binding.contactInitials.text = initials(name)
        binding.contactInitials.backgroundTintList = ColorStateList.valueOf(tint)
        binding.contactInitials.setTextColor(accent)
        binding.contactName.text = name
        binding.contactEpid.text = epid.ifBlank { "EPID pending" }
        binding.contactStatus.text = status
        binding.contactStatus.backgroundTintList = ColorStateList.valueOf(tint)
        binding.contactStatus.setTextColor(accent)
        binding.root.contentDescription = "$name, $status"
        binding.root.setOnClickListener { onClick() }
        return binding.root
    }

    /**
     * The open day in the follow-up schedule: a tinted row with the day and a "Record" button,
     * shown in its place in the day-by-day list.
     */
    fun scheduleAction(
        parent: ViewGroup,
        label: String,
        caption: String,
        actionText: String,
        onAction: () -> Unit,
    ): View {
        val context = parent.context
        val tone = CardTone.INFO
        val accent = ContextCompat.getColor(context, tone.accent)
        val density = context.resources.displayMetrics.density
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, (6 * density).toInt(), 0, (6 * density).toInt()) }
            setRadius(12 * density)
            cardElevation = 0f
            strokeWidth = (1 * density).toInt()
            setStrokeColor(withAlpha(accent, 0x55))
            setCardBackgroundColor(ContextCompat.getColor(context, tone.tint))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (12 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = label
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accent)
        })
        texts.addView(TextView(context).apply {
            text = caption
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.home_card_subtitle))
        })
        row.addView(texts)
        row.addView(MaterialButton(context).apply {
            text = actionText
            isAllCaps = false
            cornerRadius = (20 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(ContextCompat.getColor(context, R.color.home_card_background))
            setIconResource(R.drawable.ic_vhf_edit_calendar)
            iconTint = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.home_card_background))
            iconSize = (18 * density).toInt()
            iconPadding = (6 * density).toInt()
            setOnClickListener { onAction() }
        })
        card.addView(row)
        card.setOnClickListener { onAction() }
        return card
    }

    /** A settings-style switch card: title and subtitle with a switch, tinted amber when on. */
    fun toggle(
        parent: ViewGroup,
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): View {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        val tone = if (checked) CardTone.WARNING else CardTone.NEUTRAL
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins((4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt()) }
            setRadius(12 * density)
            cardElevation = 0f
            strokeWidth = (1 * density).toInt()
            setStrokeColor(ContextCompat.getColor(context, R.color.home_card_stroke))
            setCardBackgroundColor(ContextCompat.getColor(context, tone.tint))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (14 * density).toInt()
            setPadding(pad, (10 * density).toInt(), pad, (10 * density).toInt())
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, tone.accent))
        })
        texts.addView(TextView(context).apply {
            text = subtitle
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.home_card_subtitle))
        })
        row.addView(texts)
        row.addView(SwitchCompat(context).apply {
            isChecked = checked
            contentDescription = title
            setOnCheckedChangeListener { _, isOn -> onChange(isOn) }
        })
        card.addView(row)
        return card
    }

    /** A section title with an optional outlined button on the right (e.g. "Register contact"). */
    fun sectionHeader(
        parent: ViewGroup,
        title: String,
        actionText: String? = null,
        @DrawableRes actionIcon: Int? = null,
        onAction: (() -> Unit)? = null,
    ): View {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        val accent = ContextCompat.getColor(context, R.color.home_icon_tint)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins((4 * density).toInt(), (12 * density).toInt(), (4 * density).toInt(), (4 * density).toInt()) }
        }
        row.addView(TextView(context).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.home_card_title))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (actionText != null && onAction != null) {
            row.addView(
                MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = actionText
                    isAllCaps = false
                    cornerRadius = (20 * density).toInt()
                    setTextColor(accent)
                    setStrokeColor(ColorStateList.valueOf(accent))
                    actionIcon?.let {
                        setIconResource(it)
                        iconTint = ColorStateList.valueOf(accent)
                        iconSize = (18 * density).toInt()
                    }
                    setOnClickListener { onAction() }
                }
            )
        }
        return row
    }

    /** One test result on a specimen card. */
    data class SpecimenResult(
        val name: String,
        val value: String,
        /** "Final" or "Preliminary". */
        val stage: String,
        val isFinal: Boolean,
        val date: String?,
        /** ALERT positive, SUCCESS negative, NEUTRAL neither. */
        val tone: CardTone,
    )

    /**
     * A specimen collected for the case: a header (type, specimen ID and result pill), then
     * sections for its details, its test results (each with a Final / Preliminary chip) and the
     * collection notes. Empty sections are left out.
     */
    fun specimen(
        parent: ViewGroup,
        type: String,
        specimenId: String?,
        status: String,
        tone: CardTone,
        details: List<Pair<String, String>>,
        results: List<SpecimenResult>,
        /** Shown in the results section when there are no results (e.g. "Awaiting results"). */
        noResults: String,
        notes: List<Pair<String, String>>,
        /** Reason the lab rejected the specimen, shown as a warning; null when not rejected. */
        rejection: String? = null,
    ): View {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun color(@ColorRes id: Int) = ContextCompat.getColor(context, id)
        val accent = color(tone.accent)
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) }
            setRadius(14 * density)
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(color(R.color.home_card_stroke))
            setCardBackgroundColor(color(R.color.home_card_background))
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Header: a tinted band with the type, the specimen ID and the result pill.
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            setBackgroundColor(color(tone.tint))
        }
        val titles = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titles.addView(TextView(context).apply {
            text = type
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.home_card_title))
        })
        specimenId?.let { id ->
            titles.addView(TextView(context).apply {
                text = "Specimen ID  $id"
                textSize = 12f
                letterSpacing = 0.04f
                setTextColor(color(R.color.home_card_subtitle))
                setPadding(0, dp(2), 0, 0)
            })
        }
        header.addView(titles)
        header.addView(pill(context, status, accent, color(R.color.home_card_background), filled = true))
        column.addView(header)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(14))
        }

        if (details.isNotEmpty()) {
            body.addView(overline(context, "Details"))
            details.forEach { (label, value) -> body.addView(keyValue(context, label, value)) }
        }

        body.addView(overline(context, "Results"))
        if (rejection != null) {
            body.addView(TextView(context).apply {
                text = "Rejected by the lab: $rejection"
                textSize = 13f
                setTextColor(color(CardTone.WARNING.accent))
                setBackgroundResource(R.drawable.bg_vhf_pill)
                backgroundTintList = ColorStateList.valueOf(color(CardTone.WARNING.tint))
                setPadding(dp(10), dp(8), dp(10), dp(8))
            })
        }
        if (results.isEmpty()) {
            if (rejection == null) {
                body.addView(TextView(context).apply {
                    text = noResults
                    textSize = 13f
                    setTypeface(typeface, Typeface.ITALIC)
                    setTextColor(color(R.color.home_card_subtitle))
                    setPadding(0, dp(4), 0, dp(4))
                })
            }
        } else {
            results.forEachIndexed { index, result ->
                if (index > 0) body.addView(divider(context))
                body.addView(resultRow(context, result))
            }
        }

        if (notes.isNotEmpty()) {
            body.addView(overline(context, "Collection"))
            notes.forEach { (label, value) -> body.addView(keyValue(context, label, value)) }
        }
        column.addView(body)
        card.addView(column)
        card.contentDescription = "$type, $status"
        return card
    }

    private fun resultRow(context: android.content.Context, result: SpecimenResult): View {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun color(@ColorRes id: Int) = ContextCompat.getColor(context, id)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = result.name
            textSize = 12f
            setTextColor(color(R.color.home_card_subtitle))
        })
        texts.addView(TextView(context).apply {
            text = result.value
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(if (result.tone == CardTone.NEUTRAL) R.color.home_card_title else result.tone.accent))
            setPadding(0, dp(1), 0, 0)
        })
        result.date?.let { date ->
            texts.addView(TextView(context).apply {
                text = date
                textSize = 12f
                setTextColor(color(R.color.home_card_subtitle))
                setPadding(0, dp(1), 0, 0)
            })
        }
        row.addView(texts)
        val stageTone = if (result.isFinal) CardTone.INFO else CardTone.NEUTRAL
        row.addView(
            pill(context, result.stage, color(stageTone.accent), color(stageTone.tint), filled = false).apply {
                (layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(8)
            }
        )
        return row
    }

    /** A small rounded label: [filled] puts [textColor] on [background]; otherwise tinted. */
    private fun pill(
        context: android.content.Context,
        label: String,
        textColor: Int,
        background: Int,
        filled: Boolean,
    ): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = label
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_vhf_pill)
            backgroundTintList = ColorStateList.valueOf(if (filled) textColor else background)
            setTextColor(if (filled) background else textColor)
            setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    /** A small upper-case section label inside a card. */
    private fun overline(context: android.content.Context, label: String): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = label.uppercase()
            textSize = 11f
            letterSpacing = 0.08f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.home_icon_tint))
            setPadding(0, (14 * density).toInt(), 0, (4 * density).toInt())
        }
    }

    /** Label on the left, value on the right. */
    private fun keyValue(context: android.content.Context, label: String, value: String): View {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (5 * density).toInt(), 0, (5 * density).toInt())
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.home_card_subtitle))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.45f)
        })
        row.addView(TextView(context).apply {
            text = value
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.home_card_title))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.55f)
        })
        return row
    }

    private fun divider(context: android.content.Context): View =
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(ContextCompat.getColor(context, R.color.card_divider))
        }

    /**
     * A saved form record that folds open: [title] and [subtitle] with a chevron; tapped, it shows
     * the answers ([fields], label to value) and an Edit button. [onToggle] gets the new state so
     * the caller can keep it across reloads.
     */
    fun record(
        parent: ViewGroup,
        title: String,
        subtitle: String,
        fields: List<Pair<String, String>>,
        expanded: Boolean,
        onToggle: (Boolean) -> Unit,
        tone: CardTone = CardTone.NEUTRAL,
        onEdit: (() -> Unit)? = null,
    ): View {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt()) }
            setRadius(12 * density)
            cardElevation = 0f
            strokeWidth = (1 * density).toInt()
            setStrokeColor(ContextCompat.getColor(context, R.color.home_card_stroke))
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.home_card_background))
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val pad = (14 * density).toInt()
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            isClickable = true
            isFocusable = true
            val ripple = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = title
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(
                ContextCompat.getColor(context, if (tone == CardTone.NEUTRAL) R.color.home_card_title else tone.accent)
            )
        })
        if (subtitle.isNotBlank()) {
            texts.addView(TextView(context).apply {
                text = subtitle
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.home_card_subtitle))
                setPadding(0, (2 * density).toInt(), 0, 0)
            })
        }
        header.addView(texts)
        val chevron = android.widget.ImageView(context).apply {
            setImageResource(R.drawable.baseline_arrow_forward_ios_24)
            imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.home_card_chevron_tint))
            layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt())
                .apply { marginStart = (8 * density).toInt() }
        }
        header.addView(chevron)
        column.addView(header)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, pad)
        }
        if (fields.isEmpty()) {
            body.addView(SummaryRows.note(context, "No answers recorded."))
        } else {
            fields.forEach { (label, value) -> body.addView(SummaryRows.field(context, label, value)) }
        }
        if (onEdit != null) {
            val accent = ContextCompat.getColor(context, R.color.home_icon_tint)
            body.addView(
                MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Edit"
                    isAllCaps = false
                    cornerRadius = (20 * density).toInt()
                    setTextColor(accent)
                    setStrokeColor(ColorStateList.valueOf(accent))
                    setIconResource(R.drawable.ic_vhf_edit_calendar)
                    iconTint = ColorStateList.valueOf(accent)
                    iconSize = (18 * density).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { gravity = Gravity.END }
                    setOnClickListener { onEdit() }
                }
            )
        }
        column.addView(body)
        card.addView(column)

        fun show(open: Boolean) {
            body.visibility = if (open) View.VISIBLE else View.GONE
            chevron.rotation = if (open) 270f else 90f
            header.contentDescription = "$title, $subtitle, ${if (open) "expanded" else "collapsed"}"
        }
        show(expanded)
        header.setOnClickListener {
            val open = body.visibility != View.VISIBLE
            show(open)
            onToggle(open)
        }
        return card
    }

    private fun initials(name: String): String =
        name.split(" ").filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "?" }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)
}
