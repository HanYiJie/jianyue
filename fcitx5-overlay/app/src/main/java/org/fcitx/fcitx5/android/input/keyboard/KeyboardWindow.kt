/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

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
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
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
    /** Last preedit that still contains unfinished T9 digits — used for accurate backspace span. */
    private var t9LastDigitPreedit: String = ""
    /** Suppress preedit→buffer sync / double-pick while 选音 injects letters/digits into the engine. */
    @Volatile
    private var t9PickInFlight = false

    private fun clearT9DigitState(clearHardDelimited: Boolean = false) {
        t9DigitBuffer.clear()
        t9TrailingDigits.clear()
        t9DigitRunCount = 0
        t9LastDigitPreedit = ""
        if (clearHardDelimited) t9HardDelimited = false
    }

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

    /** Inclusive length from first to last digit in preedit (covers soft spaces/`'` between runs). */
    private fun t9UnfinishedDigitSpanLength(preedit: String, fallbackDigits: String): Int {
        val first = preedit.indexOfFirst { it in '2'..'9' }
        val last = preedit.indexOfLast { it in '2'..'9' }
        if (first >= 0 && last >= first) return last - first + 1
        val runs = t9DigitRunCount.coerceAtLeast(1)
        return fallbackDigits.length + (runs - 1).coerceAtLeast(0)
    }

    private var t9Host: ConstraintLayout? = null
    private var textHost: View? = null
    private var numberHost: View? = null
    private lateinit var t9SyllableBar: T9SyllableBar

    val currentLayoutName: String get() = currentKeyboardName

    private val currentKeyboard: BaseKeyboard? get() = keyboards[currentKeyboardName]

    private val keyActionListener = KeyActionListener { it, source ->
        if (currentKeyboardName == T9Keyboard.Name) {
            trackT9Key(it)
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
        clearT9DigitState(clearHardDelimited = true)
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

        if (target != T9Keyboard.Name) {
            clearT9DigitState(clearHardDelimited = true)
            t9SyllableBar.clear()
            // Drop leftover T9 composing so Number/全键 Return won't see digit preedit.
            if (currentKeyboardName == T9Keyboard.Name) {
                service.postFcitxJob { reset() }
            }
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
        if (empty && currentKeyboardName == T9Keyboard.Name) {
            clearT9DigitState(clearHardDelimited = true)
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
        syncT9DigitBufferFromPreedit(data.toString())
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        val combined = buildString {
            append(data.preedit.toString())
            // client preedit may already be applied via onClientPreeditUpdate
        }
        if (combined.isNotEmpty()) {
            syncT9DigitBufferFromPreedit(combined)
        }
    }

    private fun syncT9DigitBufferFromPreedit(preedit: String) {
        if (currentKeyboardName != T9Keyboard.Name) return
        if (t9PickInFlight) return
        // Letter-only / empty preedit (e.g. after 选完 ni'ma)：清掉本地数字缓冲，
        // 否则会残留 6 又冒出 m/n/o。
        if (preedit.isEmpty() || preedit.none { it in '2'..'9' }) {
            if (t9DigitBuffer.isNotEmpty() || t9TrailingDigits.isNotEmpty() || t9HardDelimited) {
                clearT9DigitState(clearHardDelimited = true)
                refreshT9SyllableBar()
            }
            return
        }
        // First digit run → 选音栏；后续 runs 进 trailing，选完音节后拼回 remaining。
        // 这样 `426 33 22` 先选 hao，选完还能选 de/ba；也不会把 `64'26` 粘成 niao。
        val runs = Regex("[2-9]+").findAll(preedit).map { it.value }.toList()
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
            t9LastDigitPreedit = preedit
            return
        }
        if (head == t9DigitBuffer.toString() &&
            tail == t9TrailingDigits.toString() &&
            runs.size == t9DigitRunCount
        ) {
            t9LastDigitPreedit = preedit
            return
        }
        t9DigitBuffer.clear()
        t9DigitBuffer.append(head)
        t9TrailingDigits.clear()
        t9TrailingDigits.append(tail)
        t9DigitRunCount = runs.size
        t9LastDigitPreedit = preedit
        refreshT9SyllableBar()
    }

    /** Clear local T9 state when opening Symbol/picker without leaving KeyboardWindow layout name. */
    fun clearT9Composing() {
        clearT9DigitState(clearHardDelimited = true)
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

    private fun trackT9Key(action: KeyAction) {
        if (t9PickInFlight) return
        when (action) {
            is FcitxKeyAction -> {
                val act = action.act
                if (act.length == 1 && act[0] in '2'..'9') {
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
                        when {
                            t9TrailingDigits.isNotEmpty() -> {
                                t9TrailingDigits.deleteAt(t9TrailingDigits.lastIndex)
                                if (t9TrailingDigits.isEmpty()) t9DigitRunCount = 1
                                refreshT9SyllableBar()
                            }
                            t9DigitBuffer.isNotEmpty() -> {
                                t9DigitBuffer.deleteAt(t9DigitBuffer.lastIndex)
                                if (t9DigitBuffer.isEmpty()) {
                                    t9DigitRunCount = 0
                                    t9HardDelimited = false
                                }
                                refreshT9SyllableBar()
                            }
                        }
                    }
                }
            }
            is KeyAction.ResetAction -> {
                clearT9DigitState(clearHardDelimited = true)
                refreshT9SyllableBar()
            }
            else -> Unit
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
        if (t9PickInFlight) return
        val full = t9DigitsFull()
        if (full.isEmpty()) return
        val enc = T9SyllableIndex.encode(syl)
        if (enc.isEmpty()) return
        val matchDigits = t9DigitsForSyllableMatch()
        // Syllable must fit the 选音 window (may span soft-split runs, e.g. mo on 6|6).
        if (!matchDigits.startsWith(enc) && enc != matchDigits && !enc.startsWith(matchDigits)) {
            return
        }
        if (!full.startsWith(enc) && enc != full) {
            // Picked a longer completion than typed (enc.startsWith(matchDigits)); treat as exact window.
            if (!(enc.startsWith(matchDigits) && matchDigits.isNotEmpty())) return
        }
        val remaining = when {
            full.startsWith(enc) && enc.length < full.length -> full.substring(enc.length)
            enc.startsWith(matchDigits) || enc == full || enc == matchDigits ->
                if (full.startsWith(enc)) full.substring(enc.length) else full.substring(matchDigits.length)
            else -> return
        }
        // Prefer last engine preedit span so soft spaces between runs are deleted too.
        val removeCount = t9UnfinishedDigitSpanLength(t9LastDigitPreedit, full)
        t9PickInFlight = true
        clearT9DigitState(clearHardDelimited = true)
        if (remaining.isNotEmpty()) {
            t9DigitBuffer.append(remaining)
            t9DigitRunCount = 1
        }
        refreshT9SyllableBar()
        service.postFcitxJob {
            try {
                repeat(removeCount) {
                    sendKey(KeySym(FcitxKeyMapping.FcitxKey_BackSpace), KeyStates.Virtual)
                }
                for (c in syl) {
                    sendKey(c)
                }
                if (remaining.isNotEmpty()) {
                    sendKey('\'')
                    for (d in remaining) {
                        sendKey(d)
                    }
                }
            } finally {
                ContextCompat.getMainExecutor(service).execute {
                    clearT9DigitState(clearHardDelimited = true)
                    if (remaining.isNotEmpty()) {
                        t9DigitBuffer.append(remaining)
                        t9DigitRunCount = 1
                    }
                    t9PickInFlight = false
                    refreshT9SyllableBar()
                }
            }
        }
    }
}
