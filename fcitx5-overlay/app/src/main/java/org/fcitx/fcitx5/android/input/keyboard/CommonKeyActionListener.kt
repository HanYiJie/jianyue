/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dialog.AddMoreInputMethodsPrompt
import org.fcitx.fcitx5.android.input.dialog.InputMethodPickerDialog
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Reset
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Selection
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Stopped
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.CommitAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.DeleteSelectionAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LangSwitchAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.MoveSelectionAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.PickerSwitchAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.QuickPhraseAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.ResetAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.ShowInputMethodPickerAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.SpaceLongPressAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.SymAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.UnicodeAction
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.switchToNextIME
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must

class CommonKeyActionListener :
    UniqueComponent<CommonKeyActionListener>(), Dependent, ManagedHandler by managedHandler() {

    enum class BackspaceSwipeState {
        Stopped, Selection, Reset
    }

    private val context by manager.context()
    private val fcitx by manager.fcitx()
    private val service by manager.inputMethodService()
    private val preeditState: PreeditEmptyStateComponent by manager.must()
    private val horizontalCandidate: HorizontalCandidateComponent by manager.must()
    private val windowManager: InputWindowManager by manager.must()

    private var lastPickerType by AppPrefs.getInstance().internal.lastPickerType

    private val kbdPrefs = AppPrefs.getInstance().keyboard

    private val spaceKeyLongPressBehavior by kbdPrefs.spaceKeyLongPressBehavior
    private val langSwitchKeyBehavior by kbdPrefs.langSwitchKeyBehavior

    private var backspaceSwipeState = Stopped

    // there should be a new fcitx API for this
    private suspend fun FcitxAPI.commitAndReset() {
        // Synthetic calculator at candidate index 0 is not an engine candidate.
        if (horizontalCandidate.tryCommitCalculatorSuggestion()) return
        if (inputMethodEntryCached.languageCode.startsWith("zh")) {
            // Chinese: select 1st candidate, except prediction candidates
            if (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty()) {
                // preedit not empty, maybe there are candidates to select ...
                select(0)
            }
        } else {
            // Other languages: commit preedit as-is
            service.finishComposing()
        }
        reset()
    }

    private fun showInputMethodPicker() {
        fcitx.launchOnReady {
            service.lifecycleScope.launch {
                service.showDialog(InputMethodPickerDialog.build(it, service, context))
            }
        }
    }

    val listener by lazy {
        KeyActionListener { action, _ ->
            when (action) {
                is FcitxKeyAction -> service.postFcitxJob {
                    sendKey(action.act, action.states.states, action.code)
                }
                is SymAction -> {
                    val isReturn =
                        action.sym.sym == FcitxKeyMapping.FcitxKey_Return ||
                            action.sym.sym == FcitxKeyMapping.FcitxKey_KP_Enter
                    val isSpace = action.sym.sym == FcitxKeyMapping.FcitxKey_space
                    // Space: apply synthetic calculator suggestion at candidate index 0.
                    if (isSpace && horizontalCandidate.tryCommitCalculatorSuggestion()) {
                        return@KeyActionListener
                    }
                    val kbWindow =
                        windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow
                    // Must be on the attached T9 board — not Symbol/Number with leftover T9 name.
                    val onT9 = windowManager.isAttached(kbWindow) &&
                        kbWindow.currentLayoutName == T9Keyboard.Name
                    if (isReturn) {
                        service.postFcitxJob {
                            val raw = when {
                                inputPanelCached.preedit.isNotEmpty() ->
                                    inputPanelCached.preedit.toString()
                                clientPreeditCached.isNotEmpty() ->
                                    clientPreeditCached.toString()
                                else -> ""
                            }
                            val digitComposing = raw.any { it in '2'..'9' }
                            when {
                                // T9: preedit shows pinyin, but RIME Return = commit_raw_input.
                                // Commit the pinyin hint (user preference) instead of 上屏首选.
                                onT9 && digitComposing -> {
                                    val hint = T9SyllableIndex.toPinyinHint(raw)
                                    reset()
                                    ContextCompat.getMainExecutor(service).execute {
                                        kbWindow.clearT9Composing()
                                    }
                                    service.lifecycleScope.launch {
                                        service.commitText(hint)
                                    }
                                }
                                // Leftover T9 digits after switch to 123/全键/符号 — discard, then Enter.
                                !onT9 && digitComposing -> {
                                    reset()
                                    sendKey(action.sym, action.states)
                                }
                                else -> sendKey(action.sym, action.states)
                            }
                        }
                    } else {
                        service.postFcitxJob {
                            sendKey(action.sym, action.states)
                        }
                    }
                }
                is CommitAction -> service.postFcitxJob {
                    // ASCII（英文直出）只 reset，避免误选中文候选；中文/符号仍走 commitAndReset.
                    if (action.text.isNotEmpty() && action.text.all { it.code <= 0x7f }) {
                        reset()
                    } else {
                        commitAndReset()
                    }
                    service.lifecycleScope.launch { service.commitText(action.text) }
                }
                is QuickPhraseAction -> service.postFcitxJob {
                    commitAndReset()
                    triggerQuickPhrase()
                }
                is UnicodeAction -> service.postFcitxJob {
                    commitAndReset()
                    triggerUnicode()
                }
                is LangSwitchAction -> {
                    when (langSwitchKeyBehavior) {
                        LangSwitchBehavior.Enumerate -> {
                            service.postFcitxJob {
                                if (enabledIme().size < 2) {
                                    service.lifecycleScope.launch {
                                        service.showDialog(AddMoreInputMethodsPrompt.build(context))
                                    }
                                } else {
                                    enumerateIme()
                                }
                            }
                        }
                        LangSwitchBehavior.ToggleActivate -> {
                            service.postFcitxJob {
                                toggleIme()
                            }
                        }
                        LangSwitchBehavior.NextInputMethodApp -> {
                            service.switchToNextIME()
                        }
                    }
                }
                is ShowInputMethodPickerAction -> showInputMethodPicker()
                is MoveSelectionAction -> {
                    when (backspaceSwipeState) {
                        Stopped -> {
                            backspaceSwipeState = if (
                                preeditState.isEmpty &&
                                horizontalCandidate.adapter.total <= 0 // total is -1 on initialization
                            ) {
                                service.applySelectionOffset(action.start, action.end)
                                Selection
                            } else {
                                Reset
                            }
                        }
                        Selection -> {
                            service.applySelectionOffset(action.start, action.end)
                        }
                        Reset -> {}
                    }
                }
                is DeleteSelectionAction -> {
                    when (backspaceSwipeState) {
                        Stopped -> {}
                        Selection -> service.deleteSelection()
                        Reset -> if (action.totalCnt < 0) { // swipe left
                            service.postFcitxJob { reset() }
                        }
                    }
                    backspaceSwipeState = Stopped
                }
                is PickerSwitchAction -> {
                    // update lastSymbolType only when specified explicitly
                    val key = action.key?.also { k -> lastPickerType = k.name }
                        ?: runCatching { PickerWindow.Key.valueOf(lastPickerType) }.getOrNull()
                        ?: PickerWindow.Key.Emoji
                    // T9→符号: clear composing so Symbol Return/commit won't rewrite digits.
                    val kbWindow =
                        windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow
                    if (kbWindow.currentLayoutName == T9Keyboard.Name) {
                        kbWindow.clearT9Composing()
                        service.postFcitxJob { reset() }
                    }
                    ContextCompat.getMainExecutor(service).execute {
                        windowManager.attachWindow(key)
                    }
                }
                is SpaceLongPressAction -> {
                    when (spaceKeyLongPressBehavior) {
                        SpaceLongPressBehavior.None -> {}
                        SpaceLongPressBehavior.Enumerate -> service.postFcitxJob {
                            enumerateIme()
                        }
                        SpaceLongPressBehavior.ToggleActivate -> service.postFcitxJob {
                            toggleIme()
                        }
                        SpaceLongPressBehavior.ShowPicker -> showInputMethodPicker()
                    }
                }
                is ResetAction -> {
                    // T9 重输: clear local 拼音栏 even if trackT9Key path was skipped.
                    val kbWindow =
                        windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow
                    if (kbWindow.currentLayoutName == T9Keyboard.Name) {
                        kbWindow.clearT9Composing()
                    }
                    service.postFcitxJob { reset() }
                }
                else -> {}
            }
        }
    }
}
