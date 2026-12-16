/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import splitties.dimensions.dp

/**
 * Matches preview `lang-switch-bf.html`:
 * large「中」/「英」slightly inset; small EN/CN pill at bottom-right.
 * Density-clamped so it stays readable on xxhdpi / xxxhdpi.
 */
class T9LangSwitchView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = false

    private var chineseActive = true
    @ColorInt private var activeColor: Int = 0xFF1C1C1E.toInt()
    @ColorInt private var muteColor: Int = 0xFF9A9AA0.toInt()
    @ColorInt private var badgeBg: Int = 0xEBFFFFFF.toInt()

    private val mainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.06f
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeRect = RectF()

    fun setColors(@ColorInt active: Int, @ColorInt inactive: Int) {
        activeColor = active
        muteColor = inactive
        badgeBg = ColorUtils.setAlphaComponent(0xFFFFFF, (0.92f * 255).toInt())
        invalidate()
    }

    fun setChineseActive(active: Boolean) {
        if (chineseActive == active) return
        chineseActive = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val main = if (chineseActive) "中" else "英"
        val badge = if (chineseActive) "EN" else "CN"

        // Match preview lang-switch-bf.html (72×60 key):
        // badge 9px / pad 6 / h15; main 23px with air around glyph.
        // Use slightly smaller ratios + lower clamps — device bold CJK reads heavier than web.
        badgePaint.color = muteColor
        badgePaint.textSize = (h * 0.13f).coerceIn(dp(7).toFloat(), dp(9).toFloat())
        val pad = (h * 0.10f).coerceIn(dp(5).toFloat(), dp(7).toFloat())
        val bw = badgePaint.measureText(badge) + dp(7).toFloat()
        val bh = (badgePaint.textSize + dp(4).toFloat()).coerceIn(dp(12).toFloat(), dp(15).toFloat())
        badgeRect.set(w - pad - bw, h - pad - bh, w - pad, h - pad)
        badgeBgPaint.color = badgeBg
        canvas.drawRoundRect(badgeRect, dp(3).toFloat(), dp(3).toFloat(), badgeBgPaint)
        val badgeTY =
            badgeRect.centerY() - (badgePaint.ascent() + badgePaint.descent()) / 2f
        canvas.drawText(badge, badgeRect.centerX(), badgeTY, badgePaint)

        // Main「中/英」居中；角标仍落在右下.
        mainPaint.color = activeColor
        mainPaint.textSize = (h * 0.32f).coerceIn(dp(14).toFloat(), dp(20).toFloat())
        val mainX = w * 0.5f
        val mainY = h * 0.5f - (mainPaint.ascent() + mainPaint.descent()) / 2f
        canvas.drawText(main, mainX, mainY, mainPaint)
    }
}
