/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.view.View
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.horizontalPadding

class PreeditComponent : UniqueComponent<PreeditComponent>(), Dependent, InputBroadcastReceiver,
    ManagedHandler by managedHandler() {

    private val context by manager.context()
    private val theme by manager.theme()
    private val service by manager.inputMethodService()

    private var lastPanel = FcitxEvent.InputPanelEvent.Data()
    private var lastClient = FormattedText.Empty

    val ui by lazy {
        val keyBorder = ThemeManager.prefs.keyBorder.getValue()
        val bkgColor =
            if (!keyBorder && theme is Theme.Builtin) theme.barColor else theme.backgroundColor
        PreeditUi(context, theme, setupTextView = {
            backgroundColor = bkgColor
            horizontalPadding = dp(8)
        }).apply {
            // TODO make it customizable
            root.alpha = 0.8f
            root.visibility = View.INVISIBLE
        }
    }

    private fun refresh() {
        ui.update(lastPanel, lastClient, service.t9ConfirmedPinyin)
        ui.root.visibility = if (ui.visible) View.VISIBLE else View.INVISIBLE
    }

    /** Keep 拼音栏 stable while 选音 reinjects (reset would otherwise flash empty). */
    fun showT9PickOptimistic(text: String, confirmed: String = "") {
        if (confirmed.isNotEmpty()) {
            service.t9ConfirmedPinyin = confirmed
        }
        // Mirror to floating CandidatesView + hold optimistic buffer.
        service.publishT9LocalPreedit(text)
        if (text.isEmpty()) {
            lastClient = FormattedText.Empty
            lastPanel = FcitxEvent.InputPanelEvent.Data()
            refresh()
            return
        }
        // Keep raw text; refresh() applies underline from t9ConfirmedPinyin once.
        lastClient = FormattedText(arrayOf(text), intArrayOf(0), text.length)
        lastPanel = FcitxEvent.InputPanelEvent.Data()
        refresh()
    }

    override fun onClientPreeditUpdate(data: FormattedText) {
        if (service.isT9SyllablePickUiHold()) {
            val opt = service.t9SyllablePickUiOptimistic()
            if (opt.isNotEmpty()) {
                lastClient = opt
                refresh()
            }
            return
        }
        // Local digit BS already painted the shorter hint — don't let stale engine
        // preedit bring deleted keys (e.g. `u`) back.
        if (service.t9HoldPreeditToLocalDigits) return
        lastClient = data
        refresh()
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        if (service.isT9SyllablePickUiHold()) {
            val opt = service.t9SyllablePickUiOptimistic()
            if (opt.isNotEmpty()) {
                lastClient = opt
                lastPanel = FcitxEvent.InputPanelEvent.Data()
                refresh()
            }
            return
        }
        if (service.t9HoldPreeditToLocalDigits) return
        lastPanel = data
        refresh()
    }
}
