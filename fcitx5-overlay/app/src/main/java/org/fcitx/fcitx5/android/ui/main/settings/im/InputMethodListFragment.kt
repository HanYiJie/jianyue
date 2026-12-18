/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.os.Build
import android.view.View
import androidx.lifecycle.Lifecycle
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.ui.common.BaseDynamicListUi
import org.fcitx.fcitx5.android.ui.common.DynamicListUi
import org.fcitx.fcitx5.android.ui.common.OnItemChangedListener
import org.fcitx.fcitx5.android.ui.main.EditDeleteMenuProvider
import org.fcitx.fcitx5.android.ui.main.MainViewModel.ButtonMode
import org.fcitx.fcitx5.android.ui.main.settings.ProgressFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

class InputMethodListFragment : ProgressFragment(), OnItemChangedListener<InputMethodEntry> {

    companion object {
        /** JianYue pins 中州韵; it must stay enabled. */
        const val PINNED_IME = "rime"
    }

    private fun updateIMState() {
        if (isInitialized) {
            fcitx.launchOnReady { f ->
                val names = ui.entries.map { it.uniqueName }.toMutableList()
                if (PINNED_IME !in names) {
                    names.add(0, PINNED_IME)
                }
                f.setEnabledIme(names.toTypedArray())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    SubtypeManager.syncWith(f.enabledIme())
                }
            }
        }
    }

    private lateinit var ui: BaseDynamicListUi<InputMethodEntry>

    override suspend fun initialize(): View {
        val available = fcitx.runOnReady { availableIme().toSet() }
        val initialEnabled = fcitx.runOnReady { enabledIme().toList() }.toMutableList()
        // Ensure 中州韵 is always present in the enabled list.
        if (initialEnabled.none { it.uniqueName == PINNED_IME }) {
            available.find { it.uniqueName == PINNED_IME }?.let { initialEnabled.add(0, it) }
        }
        ui = requireContext().DynamicListUi(
            mode = BaseDynamicListUi.Mode.ChooseOne {
                (available - entries.toSet()).toTypedArray()
            },
            initialEntries = initialEnabled,
            enableOrder = true,
            initSettingsButton = { entry ->
                setOnClickListener {
                    navigateWithAnim(
                        SettingsRoute.InputMethodConfig(entry.displayName, entry.uniqueName),
                    )
                }
            },
            show = { it.displayName }
        )
        // 中州韵 is fixed: no swipe / multi-select delete.
        ui.removable = { it.uniqueName != PINNED_IME }
        ui.addOnItemChangedListener(this@InputMethodListFragment)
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
        // Persist pin if we just re-inserted rime.
        updateIMState()
        return ui.root
    }

    override fun onStop() {
        if (::ui.isInitialized) {
            ui.exitMultiSelect()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (::ui.isInitialized) {
            ui.removeItemChangedListener()
        }
        super.onDestroy()
    }

    override fun onItemSwapped(fromIdx: Int, toIdx: Int, item: InputMethodEntry) {
        updateIMState()
    }

    override fun onItemAdded(idx: Int, item: InputMethodEntry) {
        updateIMState()
    }

    override fun onItemRemoved(idx: Int, item: InputMethodEntry) {
        // Safety net: never drop the pinned IME even if removal slipped through.
        if (item.uniqueName == PINNED_IME) {
            ui.addItem(idx.coerceAtMost(ui.entries.size), item)
            return
        }
        updateIMState()
    }

    override fun onItemRemovedBatch(indexed: List<Pair<Int, InputMethodEntry>>) {
        val pinned = indexed.filter { it.second.uniqueName == PINNED_IME }
        val rest = indexed.filter { it.second.uniqueName != PINNED_IME }
        if (rest.isNotEmpty()) {
            batchRemove(rest)
        }
        pinned.forEach { (idx, item) ->
            if (ui.entries.none { it.uniqueName == PINNED_IME }) {
                ui.addItem(idx.coerceAtMost(ui.entries.size), item)
            }
        }
    }

    override fun onItemUpdated(idx: Int, old: InputMethodEntry, new: InputMethodEntry) {
        updateIMState()
    }
}
