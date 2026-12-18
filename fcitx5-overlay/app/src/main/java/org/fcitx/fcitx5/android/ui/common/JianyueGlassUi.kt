/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp

/** Soft Glass page chrome shared by preference lists and dynamic lists. */
object JianyueGlassUi {

    fun applyPageBackground(view: View) {
        view.setBackgroundResource(R.drawable.bg_jianyue_home)
    }

    fun applyCardSurface(
        view: View,
        horizontalDp: Int = 14,
        verticalDp: Int = 10,
        elevationDp: Int = 3,
    ) {
        val ctx = view.context
        view.background = ContextCompat.getDrawable(ctx, R.drawable.bg_jianyue_card)
        view.elevation = ctx.dp(elevationDp).toFloat()
        view.clipToOutline = true
        (view.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
            val h = ctx.dp(horizontalDp)
            val v = ctx.dp(verticalDp)
            leftMargin = h
            rightMargin = h
            topMargin = v
            bottomMargin = v
        }
    }
}
