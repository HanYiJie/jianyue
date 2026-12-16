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

    private val barRadius: Float =
        dp(ThemeManager.prefs.keyRadius.getValue().toFloat()).toFloat()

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
        pendingItems = items
        pendingClick = onClick
        list.removeAllViews()
        val textSize = if (showingSyllables) 15f else 17f
        // Always fixed 1/4 viewport height per row — 3 项也不拉高铺满.
        list.layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
        )
        val slot = slotHeight()
        for (item in items) {
            val tv = TextView(context).apply {
                text = item
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize)
                typeface = Typeface.DEFAULT
                setTextColor(theme.keyTextColor)
                setBackgroundColor(Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick(item) }
            }
            list.addView(
                tv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    slot,
                ),
            )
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
