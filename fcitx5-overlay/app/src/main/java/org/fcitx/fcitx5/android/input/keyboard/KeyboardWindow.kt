/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.transition.Slide
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.SymAction
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.wm.EssentialWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams as constraintLParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT

class KeyboardWindow : InputWindow.SimpleInputWindow<KeyboardWindow>(), EssentialWindow,
    InputBroadcastReceiver {

    private val service by manager.inputMethodService()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val windowManager: InputWindowManager by manager.must()
    private val popup: PopupComponent by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()
    private val preeditState: PreeditEmptyStateComponent by manager.must()
    private val preedit: PreeditComponent by manager.must()

    /** Last known selection; fallback when InputConnection returns null text probes. */
    private var selectionStart: Int = 0
    private var selectionEnd: Int = 0

    companion object : EssentialWindow.Key

    override val key: EssentialWindow.Key
        get() = KeyboardWindow

    override fun enterAnimation(lastWindow: InputWindow) = Slide().apply {
        slideEdge = Gravity.BOTTOM
    }.takeIf {
        // disable animation switching between picker
        lastWindow !is PickerWindow
    }

    override fun exitAnimation(nextWindow: InputWindow) =
        super.exitAnimation(nextWindow).takeIf {
            // disable animation switching between picker
            nextWindow !is PickerWindow
        }

    private lateinit var keyboardView: FrameLayout

    private val keyboards: HashMap<String, BaseKeyboard> by lazy {
        hashMapOf(
            TextKeyboard.Name to TextKeyboard(context, theme),
            NumberKeyboard.Name to NumberKeyboard(context, theme),
            T9Keyboard.Name to T9Keyboard(context, theme),
        )
    }
    private var currentKeyboardName = ""
    private var lastSymbolType: String by AppPrefs.getInstance().internal.lastSymbolLayout
    /** Primary board (T9 / Text) shown before Number/symbol — used by Number "ABC". */
    private var lastPrimaryKeyboardName: String = ""

    private val t9DigitBuffer = StringBuilder()
    /**
     * Digit runs after the first in soft-delimited preedit (`426 33 22` → head `426`,
     * trailing `3322`). Kept so 选完 hao 还能把 de/ba 接回去；选音栏本身只看 [t9DigitBuffer].
     */
    private val t9TrailingDigits = StringBuilder()
    /** How many soft-delimited digit runs head+trailing came from (for backspacing seps). */
    private var t9DigitRunCount: Int = 0
    /**
     * User pressed 分词/`'`：不要把后续数字段粘回前一段（`64'26` 保持 ni|ao，避免 niao）。
     * 引擎软分词（`6 6`）不置此标志，选音仍可拼出 mo。
     */
    private var t9HardDelimited: Boolean = false
    /**
     * Already-confirmed pinyin syllables from 选音 (e.g. `ni'zhi`).
     * Kept across picks so the next 选音 does not `reset()` them away.
     */
    private val t9ConfirmedLetters = StringBuilder()
    /** Latest client/panel preedit strings — merged before digit-buffer sync. */
    private var t9SyncClient: String = ""
    private var t9SyncPanel: String = ""
    /**
     * User just deleted T9 digits locally. Ignore stale engine sync that is still a
     * longer prefix extension (otherwise deleted `u` pops back when deleting `b`).
     */
    private var t9SuppressDigitSyncExtend = false
    /** Suppress preedit→buffer sync / double-pick while 选音 injects letters/digits into the engine. */
    @Volatile
    private var t9PickInFlight = false
    /** After reinject, ignore brief empty-preedit clears (late reset events). */
    private var t9IgnoreEmptyClearUntil = 0L
    /** Digits / BS / reset typed while 选音 reinject is in flight. */
    private val t9PendingActions = ArrayDeque<KeyAction>()

    private fun clearT9DigitState(clearHardDelimited: Boolean = false) {
        t9DigitBuffer.clear()
        t9TrailingDigits.clear()
        t9DigitRunCount = 0
        if (clearHardDelimited) t9HardDelimited = false
    }

    private fun clearT9ConfirmedLetters() {
        t9ConfirmedLetters.clear()
        service.t9ConfirmedPinyin = ""
    }

    private fun setT9ConfirmedLetters(value: String) {
        t9ConfirmedLetters.clear()
        t9ConfirmedLetters.append(value)
        service.t9ConfirmedPinyin = value
    }

    /** Merge client letters + panel digits so sync sees `ni` + remaining together. */
    private fun mergePreeditForSync(client: String, panel: String): String =
        T9SyllableIndex.mergeClientPanelPreedit(client, panel)

    /** Digits used for 选音：软分词若切断了更长音节（66→6|6），拼回再匹配. */
    private fun t9DigitsForSyllableMatch(): String {
        val head = t9DigitBuffer.toString()
        val trail = t9TrailingDigits.toString()
        if (trail.isEmpty() || t9HardDelimited) return head
        val joined = head + trail
        val headLen = T9SyllableIndex.longestEncodedPrefixLen(head)
        val joinedLen = T9SyllableIndex.longestEncodedPrefixLen(joined)
        return if (joinedLen > headLen) joined else head
    }

    private fun t9DigitsFull(): String =
        t9DigitBuffer.toString() + t9TrailingDigits.toString()

    private var t9Host: ConstraintLayout? = null
    private var textHost: View? = null
    private var numberHost: View? = null
    private lateinit var t9SyllableBar: T9SyllableBar

    val currentLayoutName: String get() = currentKeyboardName

    private val currentKeyboard: BaseKeyboard? get() = keyboards[currentKeyboardName]

    private val keyActionListener = KeyActionListener { it, source ->
        if (currentKeyboardName == T9Keyboard.Name && trackT9Key(it)) {
            return@KeyActionListener
        }
        when (it) {
            is KeyAction.LayoutSwitchAction -> switchLayout(it.act)
            // 中/英：九键中文 ↔ 26 键英文（图二）
            is KeyAction.LangSwitchAction -> toggleChineseEnglishBoard()
            else -> commonKeyActionListener.listener.onKeyAction(it, source)
        }
    }

    /**
     * 中英键：九键/全键中文 → 英文 26 键；英文 → 回到上次中文布局。
     * Soft-swap visibility only — never removeAllViews / forceShowSelf.
     */
    private fun toggleChineseEnglishBoard() {
        val prefs = AppPrefs.getInstance()
        val onEnglish = prefs.internal.englishBoard.getValue()
        if (currentKeyboardName == T9Keyboard.Name) {
            clearT9Composing()
        }
        if (onEnglish) {
            // 英 → 中：恢复仓九宫格或全键
            prefs.internal.englishBoard.setValue(false)
            val toT9 = prefs.keyboard.preferT9Keyboard.getValue()
            switchLayout(if (toT9) T9Keyboard.Name else TextKeyboard.Name, remember = false)
        } else {
            // 中（九键或全键）→ 英
            prefs.internal.englishBoard.setValue(true)
            switchLayout(TextKeyboard.Name, remember = false)
            service.postFcitxJob { reset() }
        }
    }

    /** Toolbar 弹框：选仓·九宫格或全键（退出英文）. */
    fun applyChineseInputLayout(t9: Boolean) {
        val prefs = AppPrefs.getInstance()
        prefs.keyboard.preferT9Keyboard.setValue(t9)
        prefs.internal.englishBoard.setValue(false)
        clearT9DigitState(clearHardDelimited = true)
        switchLayout(if (t9) T9Keyboard.Name else TextKeyboard.Name, remember = false)
    }

    private fun Action.flattenActions(): Sequence<Action> = sequence {
        yield(this@flattenActions)
        menu?.forEach { child -> yieldAll(child.flattenActions()) }
    }

    /**
     * 九键始终挂中州韵「仓·九宫格」：退出英文/ASCII，必要时从状态区点选仓方案。
     */
    private fun ensureCangT9Engine() {
        service.postFcitxJob {
            if (inputMethodEntryCached.uniqueName != "rime") {
                activateIme("rime")
            }
            val actions = statusArea().asSequence().flatMap { it.flattenActions() }.toList()
            actions.firstOrNull { a ->
                a.icon.contains("latin", ignoreCase = true) &&
                    !a.icon.contains("inactive", ignoreCase = true)
            }?.let { activateAction(it.id) }
            val ime = currentIme()
            val onCang = ime.subMode.name.contains("t9", ignoreCase = true) ||
                ime.subMode.label.contains("仓") ||
                ime.subMode.label.contains("九宫")
            if (!onCang) {
                actions.firstOrNull { a ->
                    a.shortText.contains("仓") ||
                        a.shortText.contains("九宫") ||
                        a.name.equals("t9", ignoreCase = true) ||
                        a.longText.contains("仓")
                }?.let { activateAction(it.id) }
                reset()
            }
        }
    }

    /** 全键挂「雾凇拼音」方案（离开仓·九宫格）. */
    private fun ensureFullPinyinEngine() {
        service.postFcitxJob {
            if (inputMethodEntryCached.uniqueName != "rime") {
                activateIme("rime")
            }
            val actions = statusArea().asSequence().flatMap { it.flattenActions() }.toList()
            actions.firstOrNull { a ->
                a.icon.contains("latin", ignoreCase = true) &&
                    !a.icon.contains("inactive", ignoreCase = true)
            }?.let { activateAction(it.id) }
            val ime = currentIme()
            val name = ime.subMode.name
            val label = ime.subMode.label
            val onCang = name.contains("t9", ignoreCase = true) ||
                label.contains("仓") ||
                label.contains("九宫")
            val onFull = name.contains("rime_ice", ignoreCase = true) ||
                label.contains("雾凇") ||
                (label.contains("拼音") && !onCang)
            if (!onFull) {
                val target = actions.firstOrNull { a ->
                    a.name.equals("rime_ice", ignoreCase = true) ||
                        a.shortText.contains("雾凇") ||
                        a.longText.contains("雾凇")
                } ?: actions.firstOrNull { a ->
                    (a.shortText.contains("拼音") || a.longText.contains("拼音")) &&
                        !a.shortText.contains("九宫") &&
                        !a.shortText.contains("仓") &&
                        !a.name.equals("t9", ignoreCase = true)
                }
                target?.let { activateAction(it.id) }
                reset()
            }
        }
    }

    /** T9 → 仓·九宫格；全键 → 雾凇；英文 26 键直出。 */
    private fun ensureEngineForLayout(target: String) {
        val english = AppPrefs.getInstance().internal.englishBoard.getValue()
        when {
            target == T9Keyboard.Name -> ensureCangT9Engine()
            target == TextKeyboard.Name && !english -> ensureFullPinyinEngine()
            else -> service.postFcitxJob {
                if (inputMethodEntryCached.uniqueName != "rime") {
                    activateIme("rime")
                    reset()
                }
            }
        }
    }

    private val popupActionListener: PopupActionListener by lazy {
        popup.listener
    }

    // This will be called EXACTLY ONCE
    override fun onCreateView(): View {
        keyboardView = context.frameLayout(R.id.keyboard_view)
        t9SyllableBar = T9SyllableBar(context, theme, ::onT9SyllablePicked, ::onT9SymbolPicked)
        // Pre-create T9 + Text so EN↔CN only toggles visibility (no IME height blink).
        ensureT9Host()
        ensureTextHost()
        showLayout(resolvePrimaryLayoutName())
        return keyboardView
    }

    private fun resolvePrimaryLayoutName(): String {
        val prefs = AppPrefs.getInstance()
        return when {
            prefs.internal.englishBoard.getValue() -> TextKeyboard.Name
            prefs.keyboard.preferT9Keyboard.getValue() -> T9Keyboard.Name
            else -> TextKeyboard.Name
        }
    }

    private fun detachListenersOnly() {
        currentKeyboard?.also {
            it.onDetach()
            it.keyActionListener = null
            it.popupActionListener = null
        }
    }

    private fun ensureT9Host(): View {
        t9Host?.let { return it }
        val kb = keyboards.getValue(T9Keyboard.Name) as T9Keyboard
        val sideW = context.dp(T9Keyboard.SideBarWidthDp)
        val sideInset = sideW + context.dp(T9Keyboard.SideBarGapDp)
        val host = context.constraintLayout {
            add(kb, constraintLParams(MATCH_PARENT, MATCH_PARENT) {
                leftOfParent()
                rightOfParent()
                topOfParent()
                bottomOfParent()
            })
            // Width = 符号; height synced to rows 1+4+7 via [T9Keyboard.attachSideBar].
            add(t9SyllableBar, constraintLParams(sideW, 0) {
                leftOfParent()
                topOfParent()
                verticalBias = 0f
            })
        }
        kb.applySideBarInset(sideInset)
        kb.attachSideBar(t9SyllableBar)
        host.visibility = View.GONE
        keyboardView.apply { add(host, lParams(matchParent, matchParent)) }
        t9Host = host
        return host
    }

    private fun ensureTextHost(): View {
        textHost?.let { return it }
        val kb = keyboards.getValue(TextKeyboard.Name)
        kb.visibility = View.GONE
        keyboardView.apply { add(kb, lParams(matchParent, matchParent)) }
        textHost = kb
        return kb
    }

    private fun ensureNumberHost(): View {
        numberHost?.let { return it }
        val kb = keyboards.getValue(NumberKeyboard.Name)
        kb.visibility = View.GONE
        keyboardView.apply { add(kb, lParams(matchParent, matchParent)) }
        numberHost = kb
        return kb
    }

    /**
     * Swap layouts by visibility. Avoid removeAllViews — that blanks the IME for a
     * frame and looks like 收起再出来 after a few EN↔CN toggles.
     */
    private fun showLayout(target: String) {
        when (target) {
            T9Keyboard.Name -> {
                ensureT9Host()
                ensureTextHost()
            }
            TextKeyboard.Name -> {
                ensureTextHost()
                ensureT9Host()
            }
            NumberKeyboard.Name -> ensureNumberHost()
            else -> {
                detachListenersOnly()
                keyboardView.removeAllViews()
                t9Host = null
                textHost = null
                numberHost = null
                currentKeyboardName = target
                currentKeyboard?.let { kb ->
                    kb.keyActionListener = keyActionListener
                    kb.popupActionListener = popupActionListener
                    ensureEngineForLayout(target)
                    keyboardView.apply { add(kb, lParams(matchParent, matchParent)) }
                    kb.onAttach()
                    kb.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
                    kb.onInputMethodUpdate(fcitx.runImmediately { inputMethodEntryCached })
                    refreshSendContentState()
                }
                return
            }
        }

        detachListenersOnly()

        t9Host?.visibility = if (target == T9Keyboard.Name) View.VISIBLE else View.GONE
        textHost?.visibility = if (target == TextKeyboard.Name) View.VISIBLE else View.GONE
        numberHost?.visibility = if (target == NumberKeyboard.Name) View.VISIBLE else View.GONE

        // Leaving T9: wipe 拼音栏 + local state (digit-only clear left ghost preedit).
        if (target != T9Keyboard.Name && currentKeyboardName == T9Keyboard.Name) {
            clearT9Composing()
            service.postFcitxJob { reset() }
        }

        currentKeyboardName = target
        currentKeyboard?.let { kb ->
            kb.keyActionListener = keyActionListener
            kb.popupActionListener = popupActionListener
            ensureEngineForLayout(target)
            kb.onAttach()
            kb.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            kb.onInputMethodUpdate(fcitx.runImmediately { inputMethodEntryCached })
            refreshSendContentState()
        }
        if (target == T9Keyboard.Name) {
            refreshT9SyllableBar()
        }
    }

    fun switchLayout(to: String, remember: Boolean = true) {
        // Empty = Number/picker "back": restore the primary board that opened it.
        val target = to.ifEmpty {
            lastPrimaryKeyboardName.ifEmpty { resolvePrimaryLayoutName() }
        }
        ContextCompat.getMainExecutor(service).execute {
            if (keyboards.containsKey(target)) {
                // Leaving T9/Text for Number (or elsewhere): remember where to return.
                if (currentKeyboardName == TextKeyboard.Name ||
                    currentKeyboardName == T9Keyboard.Name
                ) {
                    lastPrimaryKeyboardName = currentKeyboardName
                }
                // Remember only number/symbol boards; T9 is a primary layout.
                if (remember && target != TextKeyboard.Name && target != T9Keyboard.Name) {
                    lastSymbolType = target
                }
                if (target == currentKeyboardName) {
                    // Same board (e.g. 全键中文 ↔ 英文 26) still needs engine/mode refresh.
                    ensureEngineForLayout(target)
                    currentKeyboard?.let { kb ->
                        kb.onAttach()
                        kb.onInputMethodUpdate(fcitx.runImmediately { inputMethodEntryCached })
                        refreshSendContentState()
                    }
                    if (windowManager.isAttached(this)) {
                        notifyBarLayoutChanged()
                    }
                    return@execute
                }
                showLayout(target)
                if (windowManager.isAttached(this)) {
                    notifyBarLayoutChanged()
                }
            } else {
                if (remember) {
                    lastSymbolType = PickerWindow.Key.Symbol.name
                }
                windowManager.attachWindow(PickerWindow.Key.Symbol)
            }
        }
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        val targetLayout = when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER -> NumberKeyboard.Name
            InputType.TYPE_CLASS_PHONE -> NumberKeyboard.Name
            else -> resolvePrimaryLayoutName()
        }
        switchLayout(targetLayout, remember = false)
    }

    override fun onImeUpdate(ime: InputMethodEntry) {
        currentKeyboard?.onInputMethodUpdate(ime)
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        currentKeyboard?.onPunctuationUpdate(mapping)
    }

    override fun onReturnKeyDrawableUpdate(resourceId: Int) {
        currentKeyboard?.onReturnDrawableUpdate(resourceId)
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        // reinject reset() briefly empties preedit — do not wipe 选音 confirmed
        // or the underline disappears after one frame.
        if (empty && currentKeyboardName == T9Keyboard.Name &&
            !t9PickInFlight &&
            SystemClock.uptimeMillis() >= t9IgnoreEmptyClearUntil
        ) {
            clearT9DigitState(clearHardDelimited = true)
            clearT9ConfirmedLetters()
            t9SuppressDigitSyncExtend = false
            service.t9HoldPreeditToLocalDigits = false
            refreshT9SyllableBar()
        }
        currentKeyboard?.onPreeditEmptyStateUpdate(empty)
        refreshSendContentState()
    }

    override fun onSelectionUpdate(start: Int, end: Int) {
        selectionStart = start
        selectionEnd = end
        refreshSendContentState()
    }

    /** 发送键：输入框/预编辑无内容 → 灰；有内容 → 蓝. */
    private fun refreshSendContentState() {
        currentKeyboard?.onContentEmptyStateUpdate(preeditState.isEmpty && isEditorFieldEmpty())
    }

    /**
     * Probe editor text; if InputConnection returns null (some WebViews/browsers),
     * fall back to last selection indices.
     */
    private fun isEditorFieldEmpty(): Boolean {
        val ic = service.currentInputConnection
        if (ic != null) {
            val before = ic.getTextBeforeCursor(64, 0)
            val after = ic.getTextAfterCursor(64, 0)
            if (before != null || after != null) {
                return before.isNullOrEmpty() && after.isNullOrEmpty()
            }
        }
        return selectionStart <= 0 && selectionEnd <= 0
    }

    /**
     * 选词后引擎 preedit 会缩短；本地数字缓冲必须跟着同步，否则「选了第一个后面的不管了」.
     */
    override fun onClientPreeditUpdate(data: FormattedText) {
        t9SyncClient = data.toString()
        syncT9DigitBufferFromPreedit(mergePreeditForSync(t9SyncClient, t9SyncPanel))
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        t9SyncPanel = data.preedit.toString()
        syncT9DigitBufferFromPreedit(mergePreeditForSync(t9SyncClient, t9SyncPanel))
    }

    private fun syncT9DigitBufferFromPreedit(syncedPreedit: String) {
        if (currentKeyboardName != T9Keyboard.Name) return
        if (t9PickInFlight) return
        if (syncedPreedit.isEmpty()) {
            // Same settle window as onPreeditEmpty — late reset empties must not
            // wipe 选音 confirmed (underline would vanish right after reinject).
            if (SystemClock.uptimeMillis() < t9IgnoreEmptyClearUntil) return
            if (t9DigitBuffer.isNotEmpty() || t9TrailingDigits.isNotEmpty() ||
                t9HardDelimited || t9ConfirmedLetters.isNotEmpty()
            ) {
                clearT9DigitState(clearHardDelimited = true)
                clearT9ConfirmedLetters()
                t9SuppressDigitSyncExtend = false
                service.t9HoldPreeditToLocalDigits = false
                refreshT9SyllableBar()
            }
            return
        }
        // Letter-only: do NOT write t9ConfirmedLetters (only explicit 选音 may).
        // Otherwise backspace without 选音 would auto-pop/reinject syllables.
        if (syncedPreedit.none { it in '2'..'9' }) {
            if (t9DigitsFull().isEmpty() && t9HardDelimited) {
                t9HardDelimited = false
                refreshT9SyllableBar()
            }
            return
        }
        // First digit run → 选音栏；后续 runs 进 trailing，选完音节后拼回 remaining。
        // 这样 `426 33 22` 先选 hao，选完还能选 de/ba；也不会把 `64'26` 粘成 niao。
        val runs = Regex("[2-9]+").findAll(syncedPreedit).map { it.value }.toList()
        if (runs.isEmpty()) {
            if (t9DigitBuffer.isNotEmpty() || t9TrailingDigits.isNotEmpty() || t9HardDelimited) {
                clearT9DigitState(clearHardDelimited = true)
                refreshT9SyllableBar()
            }
            return
        }
        val head = runs[0]
        val tail = runs.drop(1).joinToString("")
        val syncedFull = head + tail
        val localFull = t9DigitsFull()
        // User typed ahead of a stale soft-split sync — keep the longer local buffer.
        if (localFull.length > syncedFull.length && localFull.startsWith(syncedFull)) {
            return
        }
        // User deleted from the end; engine sync still has the longer old digits
        // (e.g. deleted `u` then stale sync restores it while deleting `b`).
        if (syncedFull.length > localFull.length && syncedFull.startsWith(localFull)) {
            if (localFull.isNotEmpty()) {
                t9SuppressDigitSyncExtend = true
                service.t9HoldPreeditToLocalDigits = true
                // Re-pin 拼音栏: hold may have cleared on a prior equal sync, then
                // a late longer event would paint deleted letters (u) back.
                preedit.showT9PickOptimistic(T9SyllableIndex.toPinyinHint(localFull))
                return
            }
            // Local already empty after delete-all; ignore stale longer sync and
            // keep UI/composing cleared (don't resurrect mi'zhi / leftover o).
            if (t9SuppressDigitSyncExtend) {
                preedit.showT9PickOptimistic("")
                return
            }
        }
        if (syncedFull == localFull) {
            t9SuppressDigitSyncExtend = false
            service.t9HoldPreeditToLocalDigits = false
        }
        if (head == t9DigitBuffer.toString() &&
            tail == t9TrailingDigits.toString() &&
            runs.size == t9DigitRunCount
        ) {
            return
        }
        t9DigitBuffer.clear()
        t9DigitBuffer.append(head)
        t9TrailingDigits.clear()
        t9TrailingDigits.append(tail)
        t9DigitRunCount = runs.size
        t9SuppressDigitSyncExtend = false
        service.t9HoldPreeditToLocalDigits = false
        refreshT9SyllableBar()
    }

    /** Clear local T9 state + 拼音栏/composing (重输、切符号等). */
    fun clearT9Composing() {
        clearT9DigitState(clearHardDelimited = true)
        clearT9ConfirmedLetters()
        t9PendingActions.clear()
        t9SuppressDigitSyncExtend = false
        t9IgnoreEmptyClearUntil = 0L
        service.t9HoldPreeditToLocalDigits = false
        t9SyncClient = ""
        t9SyncPanel = ""
        // Must clear PreeditUi explicitly — engine reset alone drops candidates
        // but leaves the optimistic 拼音栏 painted.
        preedit.showT9PickOptimistic("")
        service.discardComposingText()
        t9SyllableBar.clear()
    }

    override fun onAttached() {
        currentKeyboard?.let {
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            it.onAttach()
            refreshSendContentState()
        }
        notifyBarLayoutChanged()
    }

    override fun onDetached() {
        currentKeyboard?.let {
            it.onDetach()
            it.keyActionListener = null
            it.popupActionListener = null
        }
        popup.dismissAll()
    }

    // Call this when
    // 1) the keyboard window was newly attached
    // 2) currently keyboard window is attached and switchLayout was used
    private fun notifyBarLayoutChanged() {
        bar.onKeyboardLayoutSwitched(currentKeyboardName)
    }

    private fun refreshT9SyllableBar() {
        if (currentKeyboardName != T9Keyboard.Name) return
        t9SyllableBar.update(T9SyllableIndex.matchActiveSegment(t9DigitsForSyllableMatch()))
    }

    /** Clear held T9 digit preedit/composing; optionally reset engine. */
    private fun clearT9DigitComposingUi(resetEngine: Boolean) {
        clearT9Composing()
        if (resetEngine) {
            service.postFcitxJob { reset() }
        }
    }

    private fun enqueueT9PendingAction(action: KeyAction): Boolean {
        when (action) {
            is FcitxKeyAction -> {
                val act = action.act
                if (act.length == 1 && (act[0] in '2'..'9' || act == "1" || act == "'")) {
                    t9PendingActions.addLast(action)
                    return true
                }
            }
            is SymAction -> {
                if (action.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace) {
                    t9PendingActions.addLast(action)
                    return true
                }
            }
            is KeyAction.ResetAction -> {
                t9PendingActions.clear()
                t9PendingActions.addLast(action)
                return true
            }
            else -> Unit
        }
        // Consume unrelated keys during reinject so they don't hit a half-reset engine.
        return true
    }

    private fun flushT9PendingActions() {
        if (t9PickInFlight || t9PendingActions.isEmpty()) return
        val batch = ArrayList(t9PendingActions)
        t9PendingActions.clear()
        for (action in batch) {
            if (trackT9Key(action)) continue
            commonKeyActionListener.listener.onKeyAction(
                action,
                KeyActionListener.Source.Keyboard,
            )
        }
    }

    /**
     * Track local T9 digit / 选音 state.
     * @return true if the action is fully handled (do not forward to fcitx).
     */
    private fun trackT9Key(action: KeyAction): Boolean {
        if (t9PickInFlight) return enqueueT9PendingAction(action)
        when (action) {
            is FcitxKeyAction -> {
                val act = action.act
                if (act.length == 1 && act[0] in '2'..'9') {
                    t9SuppressDigitSyncExtend = false
                    service.t9HoldPreeditToLocalDigits = false
                    // Fresh digit after empty 分词：允许软拼（否则 sticky hard 会让 66 出不了 mo）。
                    if (t9DigitsFull().isEmpty()) {
                        t9HardDelimited = false
                    }
                    // Live typing merges soft-delimited runs back into one continuous buffer.
                    if (t9TrailingDigits.isNotEmpty() && !t9HardDelimited) {
                        t9DigitBuffer.append(t9TrailingDigits)
                        t9TrailingDigits.clear()
                    }
                    t9DigitBuffer.append(act[0])
                    t9DigitRunCount = 1
                    refreshT9SyllableBar()
                } else if (act == "1" || act == "'") {
                    t9SuppressDigitSyncExtend = false
                    service.t9HoldPreeditToLocalDigits = false
                    clearT9DigitState()
                    t9HardDelimited = true
                    refreshT9SyllableBar()
                } else if (act.length == 1 && act[0] in 'a'..'z') {
                    // Letter inject from 选音; buffer already adjusted by picker.
                }
            }
            is SymAction -> {
                when (action.sym.sym) {
                    FcitxKeyMapping.FcitxKey_BackSpace -> {
                        if (tryPopT9ConfirmedSyllable()) return true
                        when {
                            t9TrailingDigits.isNotEmpty() -> {
                                t9TrailingDigits.deleteAt(t9TrailingDigits.lastIndex)
                                if (t9TrailingDigits.isEmpty()) t9DigitRunCount = 1
                                val left = t9DigitsFull()
                                if (left.isEmpty()) {
                                    clearT9DigitComposingUi(resetEngine = true)
                                    return true
                                }
                                t9SuppressDigitSyncExtend = true
                                service.t9HoldPreeditToLocalDigits = true
                                refreshT9SyllableBar()
                                // Keep 拼音栏 on local digits so stale engine sync can't flash deleted keys.
                                preedit.showT9PickOptimistic(
                                    T9SyllableIndex.toPinyinHint(left),
                                )
                            }
                            t9DigitBuffer.isNotEmpty() -> {
                                t9DigitBuffer.deleteAt(t9DigitBuffer.lastIndex)
                                if (t9DigitBuffer.isEmpty()) {
                                    t9DigitRunCount = 0
                                    t9HardDelimited = false
                                    clearT9DigitComposingUi(resetEngine = true)
                                    return true
                                }
                                t9SuppressDigitSyncExtend = true
                                service.t9HoldPreeditToLocalDigits = true
                                refreshT9SyllableBar()
                                preedit.showT9PickOptimistic(
                                    T9SyllableIndex.toPinyinHint(t9DigitsFull()),
                                )
                            }
                            else -> {
                                // Ghost preedit/composing after local digits already empty.
                                if (service.t9HoldPreeditToLocalDigits ||
                                    t9SuppressDigitSyncExtend
                                ) {
                                    clearT9DigitComposingUi(resetEngine = true)
                                    return true
                                }
                            }
                        }
                    }
                }
            }
            is KeyAction.ResetAction -> {
                // Full clear including 拼音栏; return false so listener still engine-reset().
                clearT9Composing()
            }
            else -> Unit
        }
        return false
    }

    private fun t9OptimisticPreedit(confirmed: String, remainingDigits: String): String {
        if (confirmed.isEmpty() && remainingDigits.isEmpty()) return ""
        if (remainingDigits.isEmpty()) return confirmed
        val hint = T9SyllableIndex.toPinyinHint(remainingDigits)
        return if (confirmed.isEmpty()) hint else "$confirmed'$hint"
    }

    /**
     * 退格按音节回退：只要点过选音（confirmed 非空），每次退格撤销一个音节。
     * 例：选完 ni'zhi'dao'bu 后，退格×4 → 回到未选音的整串数字；第 5 下再删末位 u。
     * 从未选音时 confirmed 为空，退格只删数字，不会走这里。
     */
    private fun tryPopT9ConfirmedSyllable(): Boolean {
        if (t9ConfirmedLetters.isEmpty()) return false
        // Drop any invalid confirmed blob before popping.
        val cleaned = T9SyllableIndex.takeValidConfirmedPrefix(t9ConfirmedLetters.toString())
        if (cleaned != t9ConfirmedLetters.toString()) {
            setT9ConfirmedLetters(cleaned)
        }
        if (cleaned.isEmpty()) return false
        val parts = cleaned.split('\'').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        val popped = parts.last()
        if (!T9SyllableIndex.isSelectableSyllable(popped)) {
            clearT9ConfirmedLetters()
            return false
        }
        val kept = parts.dropLast(1).joinToString("'")
        val poppedEnc = T9SyllableIndex.encode(popped)
        if (poppedEnc.isEmpty()) return false
        val digits = t9DigitsFull()
        // Avoid doubling when buffer already starts with the popped syllable's digits.
        val newDigits = if (digits.startsWith(poppedEnc)) digits else poppedEnc + digits
        reinjectT9Composing(kept, newDigits)
        return true
    }

    /**
     * Reset engine and reinject confirmed letters + remaining T9 digits.
     * Full reset is intentional: engine still holds digit codes for the replaced
     * syllable; partial BS/letter inject races soft-split state. Cost is O(len).
     */
    private fun reinjectT9Composing(
        confirmed: String,
        remainingDigits: String,
    ) {
        val optimistic = t9OptimisticPreedit(confirmed, remainingDigits)
        t9PickInFlight = true
        t9SyllableBar.interactionsEnabled = false
        // New reinject supersedes keys queued for a previous inject.
        t9PendingActions.clear()
        // Confirmed must be published before any preedit paint/refresh.
        clearT9DigitState(clearHardDelimited = true)
        setT9ConfirmedLetters(confirmed)
        service.beginT9SyllablePickComposingHold(optimistic, confirmed)
        preedit.showT9PickOptimistic(optimistic, confirmed)
        if (remainingDigits.isNotEmpty()) {
            t9DigitBuffer.append(remainingDigits)
            t9DigitRunCount = 1
        }
        refreshT9SyllableBar()
        service.postFcitxJob {
            try {
                reset()
                for (c in confirmed) {
                    sendKey(c)
                }
                if (remainingDigits.isNotEmpty()) {
                    if (confirmed.isNotEmpty()) sendKey('\'')
                    for (d in remainingDigits) {
                        sendKey(d)
                    }
                }
            } finally {
                ContextCompat.getMainExecutor(service).execute {
                    clearT9DigitState(clearHardDelimited = true)
                    setT9ConfirmedLetters(confirmed)
                    if (remainingDigits.isNotEmpty()) {
                        t9DigitBuffer.append(remainingDigits)
                        t9DigitRunCount = 1
                    }
                    // Re-paint with confirmed still set so underline stays after hold ends.
                    // (reset empty + late engine events may have cleared the bar.)
                    preedit.showT9PickOptimistic(optimistic, confirmed)
                    t9IgnoreEmptyClearUntil = SystemClock.uptimeMillis() + 200L
                    t9PickInFlight = false
                    service.endT9SyllablePickComposingHold()
                    refreshT9SyllableBar()
                    t9SyllableBar.postDelayed({
                        t9SyllableBar.interactionsEnabled = true
                    }, 80L)
                    flushT9PendingActions()
                }
            }
        }
    }

    private fun onT9SymbolPicked(symbol: String) {
        commonKeyActionListener.listener.onKeyAction(
            KeyAction.CommitAction(symbol),
            KeyActionListener.Source.Keyboard,
        )
    }

    /**
     * Replace the current digit run with a concrete pinyin syllable.
     * If [syl] is only a prefix of the buffer, remaining digits are re-typed
     * after an apostrophe so they start the next syllable.
     */
    private fun onT9SyllablePicked(syl: String) {
        if (t9PickInFlight || !t9SyllableBar.interactionsEnabled) return
        if (!T9SyllableIndex.isSelectableSyllable(syl)) return
        val full = t9DigitsFull()
        if (full.isEmpty()) return
        val enc = T9SyllableIndex.encode(syl)
        if (enc.isEmpty()) return
        val matchDigits = t9DigitsForSyllableMatch()
        // Syllable must fit the 选音 window (may span soft-split runs, e.g. mo on 6|6).
        if (!matchDigits.startsWith(enc) && enc != matchDigits && !enc.startsWith(matchDigits)) {
            return
        }
        // Always consume as many leading digits as the picked syllable encodes when
        // present in `full`. Only fall back to typed-prefix length for incomplete
        // keys (typed `6`, pick `ni`→`64`). Never consume just 1 digit of `64`.
        val consumed = when {
            full.startsWith(enc) -> enc.length
            matchDigits.isNotEmpty() &&
                enc.startsWith(matchDigits) &&
                full.startsWith(matchDigits) -> matchDigits.length
            else -> return
        }
        if (consumed <= 0 || consumed > full.length) return
        val remaining = full.substring(consumed)
        val priorConfirmed = T9SyllableIndex.takeValidConfirmedPrefix(t9ConfirmedLetters.toString())
        val newConfirmed = if (priorConfirmed.isEmpty()) syl else "$priorConfirmed'$syl"
        reinjectT9Composing(newConfirmed, remaining)
    }
}
