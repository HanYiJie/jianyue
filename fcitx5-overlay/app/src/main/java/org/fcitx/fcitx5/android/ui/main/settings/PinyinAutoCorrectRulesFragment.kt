/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.deployRime
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.rime.PinyinAutoCorrectRules
import org.fcitx.fcitx5.android.data.rime.RimePinyinAutoCorrect
import org.fcitx.fcitx5.android.ui.common.BaseDynamicListUi
import org.fcitx.fcitx5.android.ui.common.OnItemChangedListener
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.EditDeleteMenuProvider
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.MainViewModel.ButtonMode
import org.fcitx.fcitx5.android.utils.materialTextInput
import org.fcitx.fcitx5.android.utils.onPositiveButtonClick
import org.fcitx.fcitx5.android.utils.str
import org.fcitx.fcitx5.android.utils.toast
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import splitties.views.setPaddingDp

/**
 * Edit user 拼音自动纠错 rules (stored in-app, synced to RIME on change).
 */
class PinyinAutoCorrectRulesFragment : Fragment(), OnItemChangedListener<String> {

    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var ui: BaseDynamicListUi<String>

    private var dirty = false

    private val letterFilter = InputFilter { source, _, _, _, _, _ ->
        source.filter { it in 'a'..'z' || it in 'A'..'Z' }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val initial = PinyinAutoCorrectRules.load()
        ui = object : BaseDynamicListUi<String>(
            requireContext(),
            Mode.FreeAdd(
                hint = "",
                converter = { it },
                validator = { PinyinAutoCorrectRules.isValidDerive(it) || it.matches(Regex("[a-zA-Z]+")) }
            ),
            initial,
            enableOrder = true
        ) {
            init {
                addTouchCallback()
                // FAB opens the pair dialog instead of raw FreeAdd text.
                fab.setOnClickListener {
                    showEditDialog(ctx.getString(R.string.add), null) { addItem(item = it) }
                }
            }

            override fun showEntry(x: String): String = PinyinAutoCorrectRules.displayLabel(x)

            override fun showEditDialog(
                title: String,
                entry: String?,
                block: (String) -> Unit
            ) {
                val simple = entry?.let { PinyinAutoCorrectRules.parseSimple(it) }
                val isComplex = entry != null && simple == null
                val (typoLayout, typoField) = materialTextInput {
                    setHint(R.string.pinyin_auto_correct_typo)
                }
                typoField.apply {
                    filters = arrayOf(letterFilter, InputFilter.LengthFilter(16))
                    inputType =
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    if (simple != null) setText(simple.first)
                }
                val (correctLayout, correctField) = materialTextInput {
                    setHint(R.string.pinyin_auto_correct_correct)
                }
                correctField.apply {
                    filters = arrayOf(letterFilter, InputFilter.LengthFilter(16))
                    inputType =
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    if (simple != null) setText(simple.second)
                }
                val (rawLayout, rawField) = materialTextInput {
                    setHint(R.string.pinyin_auto_correct_raw)
                }
                if (isComplex) {
                    rawField.setText(entry!!.trim().removePrefix("- ").trim())
                }

                val content = verticalLayout {
                    setPaddingDp(20, 12, 20, 0)
                    if (isComplex) {
                        add(rawLayout, lParams(matchParent))
                    } else {
                        add(typoLayout, lParams(matchParent))
                        add(correctLayout, lParams(matchParent))
                    }
                }

                AlertDialog.Builder(ctx)
                    .setTitle(title)
                    .setView(content)
                    .setPositiveButton(android.R.string.ok, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                    .onPositiveButtonClick {
                        if (isComplex) {
                            val raw = rawField.str.trim().removePrefix("- ").trim()
                            if (!PinyinAutoCorrectRules.isValidDerive(raw)) {
                                rawField.error = ctx.getString(R.string.pinyin_auto_correct_invalid)
                                return@onPositiveButtonClick false
                            }
                            block(raw)
                            true
                        } else {
                            val typo = typoField.str.trim().lowercase()
                            val correct = correctField.str.trim().lowercase()
                            if (!typo.matches(Regex("[a-z]+")) || !correct.matches(Regex("[a-z]+"))) {
                                if (!typo.matches(Regex("[a-z]+"))) {
                                    typoField.error =
                                        ctx.getString(R.string.pinyin_auto_correct_invalid)
                                }
                                if (!correct.matches(Regex("[a-z]+"))) {
                                    correctField.error =
                                        ctx.getString(R.string.pinyin_auto_correct_invalid)
                                }
                                return@onPositiveButtonClick false
                            }
                            if (typo == correct) {
                                typoField.error =
                                    ctx.getString(R.string.pinyin_auto_correct_same)
                                return@onPositiveButtonClick false
                            }
                            block(PinyinAutoCorrectRules.fromPair(typo, correct))
                            true
                        }
                    }
            }
        }
        ui.addOnItemChangedListener(this)
        ui.setViewModel(viewModel)
        viewModel.toolbarButton.value =
            if (ui.entries.isNotEmpty()) ButtonMode.EDIT else ButtonMode.NONE

        requireActivity().addMenuProvider(
            EditDeleteMenuProvider(
                buttonMode = viewModel.toolbarButton,
                editButtonAction = { ui.enterMultiSelect(requireActivity().onBackPressedDispatcher) },
                deleteButtonAction = { ui.deleteSelected(); ui.exitMultiSelect() },
                menuHost = requireActivity(),
                lifecycleOwner = viewLifecycleOwner,
            ),
            viewLifecycleOwner,
            Lifecycle.State.STARTED
        )
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menu.add(Menu.NONE, MENU_RESET, Menu.NONE, R.string.pinyin_auto_correct_reset)
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (menuItem.itemId != MENU_RESET) return false
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.pinyin_auto_correct_reset)
                    .setMessage(R.string.pinyin_auto_correct_reset_msg)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val defaults = PinyinAutoCorrectRules.resetToDefaults()
                        // Rebuild list
                        while (ui.entries.isNotEmpty()) {
                            ui.removeItem(ui.entries.lastIndex)
                        }
                        defaults.forEach { ui.addItem(item = it) }
                        dirty = true
                        persistAndDeploy()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                return true
            }
        }, viewLifecycleOwner, Lifecycle.State.STARTED)

        return ui.root
    }

    override fun onStop() {
        if (::ui.isInitialized) {
            ui.exitMultiSelect()
            if (dirty) persistAndDeploy()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (::ui.isInitialized) {
            ui.removeItemChangedListener()
        }
        super.onDestroy()
    }

    private fun persistAndDeploy() {
        val rules = ui.entries.toList()
        PinyinAutoCorrectRules.save(rules)
        dirty = false
        val enabled = AppPrefs.getInstance().keyboard.pinyinAutoCorrect.getValue()
        lifecycleScope.withLoadingDialog(requireContext()) {
            val result = withContext(Dispatchers.IO) {
                RimePinyinAutoCorrect.apply(enabled, rules)
            }
            when (result) {
                RimePinyinAutoCorrect.Result.NoRimeData ->
                    requireContext().toast(R.string.pinyin_auto_correct_no_rime)
                RimePinyinAutoCorrect.Result.Changed -> {
                    viewModel.fcitx.runOnReady { deployRime() }
                    requireContext().toast(R.string.pinyin_auto_correct_applied)
                }
                RimePinyinAutoCorrect.Result.Unchanged -> Unit
            }
        }
    }

    override fun onItemAdded(idx: Int, item: String) {
        dirty = true
    }

    override fun onItemRemoved(idx: Int, item: String) {
        dirty = true
    }

    override fun onItemRemovedBatch(indexed: List<Pair<Int, String>>) {
        batchRemove(indexed)
        dirty = true
    }

    override fun onItemUpdated(idx: Int, old: String, new: String) {
        dirty = true
    }

    override fun onItemSwapped(fromIdx: Int, toIdx: Int, item: String) {
        dirty = true
    }

    companion object {
        private const val MENU_RESET = 0x71A1
    }
}
