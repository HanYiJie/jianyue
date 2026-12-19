/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import splitties.dimensions.dp

/**
 * Left column: idle punctuation / T9 选音.
 * Each row uses a fixed slot height of viewport/4 — never stretch when fewer than 4 items.
 * Rows are recycled across updates (no removeAllViews on every key).
 */
@SuppressLint("ViewConstructor")
class T9SyllableBar(
    context: Context,
    private val theme: Theme,
    private val onSyllable: (String) -> Unit,
    private val onSymbol: (String) -> Unit,
) : ScrollView(context) {

    companion object {
        /** How many rows are visible in the bar viewport. */
        const val VisibleSlots = 4

        /** Default idle punctuation — exactly one screenful. */
        val IdleSymbols = listOf("，", "。", "？", "！")
    }

    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private var showingSyllables = false
    private var pendingItems: List<String> = IdleSymbols
    private var pendingClick: (String) -> Unit = onSymbol
    /** When false, taps are ignored (选音 inject in flight / short debounce). */
    var interactionsEnabled: Boolean = true

    private val barRadius: Float =
        dp(ThemeManager.prefs.keyRadius.getValue()).toFloat()

    init {
        // Do not stretch short lists to fill the viewport.
        isFillViewport = false
        background = GradientDrawable().apply {
            setColor(theme.altKeyBackgroundColor)
            cornerRadius = barRadius
        }
        setPadding(dp(1), dp(2), dp(1), dp(2))
        clipToOutline = true
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        isSmoothScrollingEnabled = true
        addView(
            list,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )
        showSymbols()
    }

    fun update(syllables: List<String>) {
        if (syllables.isEmpty()) {
            showSymbols()
        } else {
            showSyllables(syllables)
        }
    }

    fun clear() = showSymbols()

    private fun showSymbols() {
        showingSyllables = false
        bindItems(IdleSymbols, onSymbol)
    }

    private fun showSyllables(syllables: List<String>) {
        showingSyllables = true
        bindItems(syllables, onSyllable)
    }

    private fun bindItems(items: List<String>, onClick: (String) -> Unit) {
        // Skip no-op rebuilds (same list + same mode) — hot path on every digit.
        if (items == pendingItems && onClick === pendingClick && list.childCount == items.size) {
            return
        }
        pendingItems = items
        pendingClick = onClick
        val textSize = if (showingSyllables) 15f else 17f
        list.layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
        )
        val slot = slotHeight()
        // Recycle existing TextViews; only create/remove the delta.
        while (list.childCount > items.size) {
            list.removeViewAt(list.childCount - 1)
        }
        for (i in items.indices) {
            val item = items[i]
            val tv = if (i < list.childCount) {
                list.getChildAt(i) as TextView
            } else {
                TextView(context).also { created ->
                    created.gravity = Gravity.CENTER
                    created.typeface = Typeface.DEFAULT
                    created.setTextColor(theme.keyTextColor)
                    created.setBackgroundColor(Color.TRANSPARENT)
                    created.isClickable = true
                    created.isFocusable = true
                    list.addView(
                        created,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            slot,
                        ),
                    )
                }
            }
            if (tv.text?.toString() != item) {
                tv.text = item
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize)
            val lp = tv.layoutParams as LinearLayout.LayoutParams
            if (lp.height != slot) {
                lp.height = slot
                tv.layoutParams = lp
            }
            tv.setOnClickListener {
                if (interactionsEnabled) onClick(item)
            }
        }
        post { scrollTo(0, 0) }
    }

    private fun slotHeight(): Int {
        val inner = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        return if (inner > 0) {
            inner / VisibleSlots
        } else {
            dp(44)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h > 0 && h != oldh && list.childCount > 0) {
            val slot = slotHeight()
            for (i in 0 until list.childCount) {
                list.getChildAt(i).layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, slot)
            }
            list.requestLayout()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && list.childCount == 0) {
            bindItems(pendingItems, pendingClick)
        }
    }
}
