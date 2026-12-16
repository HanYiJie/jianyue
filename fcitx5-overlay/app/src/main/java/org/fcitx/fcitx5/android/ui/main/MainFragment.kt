/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.MenuProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.navigateWithAnim

class MainFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_main_home, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(
            AboutMenuProvider(), viewLifecycleOwner, Lifecycle.State.STARTED
        )

        val scroll = view.findViewById<NestedScrollView>(R.id.scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.updatePadding(bottom = bars.bottom)
            insets
        }

        val moon = ContextCompat.getColor(requireContext(), R.color.jianyue_moon)
        val engine = view.findViewById<LinearLayout>(R.id.engine_rows)
        val androidRows = view.findViewById<LinearLayout>(R.id.android_rows)

        engine.addRow(R.string.global_options, R.drawable.ic_baseline_tune_24, moon) {
            navigateWithAnim(SettingsRoute.GlobalConfig)
        }
        engine.addRow(R.string.input_methods, R.drawable.ic_baseline_language_24, moon) {
            navigateWithAnim(SettingsRoute.InputMethodList)
        }
        engine.addRow(R.string.addons, R.drawable.ic_baseline_extension_24, moon) {
            navigateWithAnim(SettingsRoute.AddonList)
        }

        androidRows.addRow(R.string.theme, R.drawable.ic_baseline_palette_24, moon) {
            navigateWithAnim(SettingsRoute.Theme)
        }
        androidRows.addRow(R.string.virtual_keyboard, R.drawable.ic_baseline_keyboard_24, moon) {
            navigateWithAnim(SettingsRoute.VirtualKeyboard)
        }
        androidRows.addRow(R.string.candidates_window, R.drawable.ic_baseline_list_alt_24, moon) {
            navigateWithAnim(SettingsRoute.CandidatesWindow)
        }
        androidRows.addRow(R.string.clipboard, R.drawable.ic_clipboard, moon) {
            navigateWithAnim(SettingsRoute.Clipboard)
        }
        androidRows.addRow(R.string.emoji_and_symbols, R.drawable.ic_baseline_emoji_symbols_24, moon) {
            navigateWithAnim(SettingsRoute.Symbol)
        }
        androidRows.addRow(R.string.plugins, R.drawable.ic_baseline_android_24, moon) {
            navigateWithAnim(SettingsRoute.Plugin)
        }
        androidRows.addRow(R.string.advanced, R.drawable.ic_baseline_more_horiz_24, moon) {
            navigateWithAnim(SettingsRoute.Advanced)
        }
    }

    private fun LinearLayout.addRow(
        @StringRes title: Int,
        @DrawableRes icon: Int,
        tint: Int,
        onClick: () -> Unit
    ) {
        val row = layoutInflater.inflate(R.layout.item_jianyue_home_row, this, false)
        row.findViewById<TextView>(R.id.title).setText(title)
        val image = row.findViewById<ImageView>(R.id.icon)
        val drawable = ContextCompat.getDrawable(context, icon)?.mutate()
        if (drawable != null) {
            DrawableCompat.setTint(drawable, tint)
            image.setImageDrawable(drawable)
        }
        row.setOnClickListener { onClick() }
        addView(row)
    }

    private inner class AboutMenuProvider : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menu.item(R.string.faq) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.faqUrl)))
            }
            menu.item(R.string.developer) {
                navigateWithAnim(SettingsRoute.Developer)
            }
            menu.item(R.string.about) {
                navigateWithAnim(SettingsRoute.About)
            }
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
    }
}
