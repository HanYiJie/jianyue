/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.os.Bundle
import androidx.annotation.Keep
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.deployRime
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.rime.PinyinAutoCorrectRules
import org.fcitx.fcitx5.android.data.rime.RimePinyinAutoCorrect
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.utils.toast

class KeyboardSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().keyboard) {

    private val viewModel: MainViewModel by activityViewModels()

    @Keep
    private val pinyinAutoCorrectListener =
        ManagedPreference.OnChangeListener<Boolean> { _, _ ->
            applyAutoCorrect(notify = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kb = AppPrefs.getInstance().keyboard
        kb.pinyinAutoCorrect.registerOnChangeListener(pinyinAutoCorrectListener)
        kb.pinyinAutoCorrectFull.registerOnChangeListener(pinyinAutoCorrectListener)
    }

    override fun onDestroy() {
        val kb = AppPrefs.getInstance().keyboard
        kb.pinyinAutoCorrect.unregisterOnChangeListener(pinyinAutoCorrectListener)
        kb.pinyinAutoCorrectFull.unregisterOnChangeListener(pinyinAutoCorrectListener)
        super.onDestroy()
    }

    private fun applyAutoCorrect(notify: Boolean) {
        val kb = AppPrefs.getInstance().keyboard
        val enabled = kb.pinyinAutoCorrect.getValue()
        lifecycleScope.withLoadingDialog(requireContext()) {
            val result = withContext(Dispatchers.IO) {
                RimePinyinAutoCorrect.apply(enabled, PinyinAutoCorrectRules.loadActive())
            }
            when (result) {
                RimePinyinAutoCorrect.Result.NoRimeData -> {
                    // Revert master toggle so the switch doesn't stay ON while rules never applied.
                    val pref = kb.pinyinAutoCorrect
                    pref.unregisterOnChangeListener(pinyinAutoCorrectListener)
                    pref.setValue(false)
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
