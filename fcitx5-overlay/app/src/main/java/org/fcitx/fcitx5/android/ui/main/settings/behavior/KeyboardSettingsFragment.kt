/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.os.Bundle
import androidx.annotation.Keep
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.deployRime
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.rime.RimePinyinAutoCorrect
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.toast

class KeyboardSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().keyboard) {

    private val viewModel: MainViewModel by activityViewModels()

    @Keep
    private val pinyinAutoCorrectListener =
        ManagedPreference.OnChangeListener<Boolean> { _, enabled ->
            applyAutoCorrect(enabled, notify = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.getInstance().keyboard.pinyinAutoCorrect
            .registerOnChangeListener(pinyinAutoCorrectListener)
    }

    override fun onDestroy() {
        AppPrefs.getInstance().keyboard.pinyinAutoCorrect
            .unregisterOnChangeListener(pinyinAutoCorrectListener)
        super.onDestroy()
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        screen.addPreference(
            R.string.pinyin_auto_correct_rules,
            R.string.pinyin_auto_correct_rules_summary
        ) {
            navigateWithAnim(SettingsRoute.PinyinAutoCorrectRules)
        }
    }

    private fun applyAutoCorrect(enabled: Boolean, notify: Boolean) {
        lifecycleScope.withLoadingDialog(requireContext()) {
            val result = withContext(Dispatchers.IO) {
                RimePinyinAutoCorrect.apply(enabled)
            }
            when (result) {
                RimePinyinAutoCorrect.Result.NoRimeData -> {
                    // Revert toggle so the switch doesn't stay ON while rules never applied.
                    val pref = AppPrefs.getInstance().keyboard.pinyinAutoCorrect
                    pref.unregisterOnChangeListener(pinyinAutoCorrectListener)
                    pref.setValue(!enabled)
                    pref.registerOnChangeListener(pinyinAutoCorrectListener)
                    if (notify) requireContext().toast(R.string.pinyin_auto_correct_no_rime)
                }
                RimePinyinAutoCorrect.Result.Changed -> {
                    viewModel.fcitx.runOnReady { deployRime() }
                    if (notify) requireContext().toast(R.string.pinyin_auto_correct_applied)
                }
                RimePinyinAutoCorrect.Result.Unchanged -> Unit
            }
        }
    }
}
