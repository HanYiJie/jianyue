/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import androidx.annotation.Keep
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyState
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Border
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Variant
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupPreset
import org.fcitx.fcitx5.android.utils.alpha
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add

/**
 * WeChat-style 26-key: 全键中文（雾凇）或英文直出；底栏 符号·123·,·空格·.·中英·前往.
 */
@SuppressLint("ViewConstructor")
class TextKeyboard(
    context: Context,
    theme: Theme
) : BaseKeyboard(context, theme, Layout) {

    enum class CapsState { None, Once, Lock }

    companion object {
        const val Name = "Text"

        /**
         * 长按：默认选中键面角标符号；同时带上字母衍生（ê/ß 等）与符号变体，供手动选.
         */
        private fun letterWithHint(ch: String, hint: String): AlphabetKey {
            val lower = ch.lowercase()
            val letterPreset = PopupPreset[lower] ?: PopupPreset[ch] ?: emptyArray()
            val hintRelated = PopupPreset[hint].orEmpty()
            val items = linkedSetOf(hint)
            // 字母 Preset 里的字母/变音（跳过旧的默认标点，避免和键面角标冲突）
            for (x in letterPreset) {
                if (x == hint) continue
                if (x.any { it.isLetter() }) items.add(x)
            }
            for (x in hintRelated) {
                if (x != hint) items.add(x)
            }
            return AlphabetKey(
                ch,
                hint,
                popup = arrayOf(
                    KeyDef.Popup.AltPreview(ch, hint),
                    KeyDef.Popup.Keyboard.Explicit(items.toTypedArray()),
                ),
            )
        }

        val Layout: List<List<KeyDef>> = listOf(
            listOf(
                letterWithHint("Q", "1"),
                letterWithHint("W", "2"),
                letterWithHint("E", "3"),
                letterWithHint("R", "4"),
                letterWithHint("T", "5"),
                letterWithHint("Y", "6"),
                letterWithHint("U", "7"),
                letterWithHint("I", "8"),
                letterWithHint("O", "9"),
                letterWithHint("P", "0"),
            ),
            listOf(
                letterWithHint("A", "~"),
                letterWithHint("S", "!"),
                letterWithHint("D", "@"),
                letterWithHint("F", "#"),
                letterWithHint("G", "%"),
                letterWithHint("H", "'"),
                letterWithHint("J", "&"),
                letterWithHint("K", "*"),
                letterWithHint("L", "?"),
            ),
            listOf(
                CapsSegmentKey(),
                letterWithHint("Z", "("),
                letterWithHint("X", ")"),
                letterWithHint("C", "-"),
                letterWithHint("V", "_"),
                letterWithHint("B", ":"),
                letterWithHint("N", ";"),
                letterWithHint("M", "/"),
                BackspaceKey(),
            ),
            listOf(
                T9TextActionKey(
                    "符号",
                    0.13f,
                    KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol),
                ),
                LayoutSwitchKey("123", NumberKeyboard.Name, 0.12f, Variant.Alternative),
                SymbolKey(",", 0.10f, Variant.Normal),
                WeChatSpaceKey(),
                SymbolKey(".", 0.10f, Variant.Normal),
                T9LangKey(0.13f),
                WeChatReturnKey(0.15f),
            ),
        )
    }

    val caps: TextKeyView by lazy { findViewById(R.id.button_caps) }
    val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
    val lang: TextKeyView by lazy { findViewById(R.id.button_lang) }
    val space: TextKeyView by lazy { findViewById(R.id.button_space) }
    val `return`: TextKeyView by lazy { findViewById(R.id.button_return) }

    private val showLangSwitchKey = AppPrefs.getInstance().keyboard.showLangSwitchKey

    @Keep
    private val showLangSwitchKeyListener = ManagedPreference.OnChangeListener<Boolean> { _, v ->
        updateLangSwitchKey(v)
    }

    private val keepLettersUppercase by AppPrefs.getInstance().keyboard.keepLettersUppercase
    private lateinit var langSwitchGlyph: T9LangSwitchView

    /** False = English latin commit; true = 雾凇全键走引擎. */
    private fun isChineseFullMode(): Boolean =
        !AppPrefs.getInstance().internal.englishBoard.getValue()

    /** True while engine/client preedit is empty. */
    private var preeditEmpty: Boolean = true

    /** 全键中文且正在拼写：Shift 键改为分词（插入 '）. */
    private fun shouldCapsActAsSegment(): Boolean =
        isChineseFullMode() && !preeditEmpty

    init {
        updateLangSwitchKey(showLangSwitchKey.getValue())
        showLangSwitchKey.registerOnChangeListener(showLangSwitchKeyListener)
        forceTopLeftHints()
        setupSpaceMic()
        setupLangSwitchAppearance()
    }

    private val textKeys: List<TextKeyView> by lazy {
        allViews.filterIsInstance(TextKeyView::class.java).toList()
    }

    private var capsState: CapsState = CapsState.None

    private fun transformAlphabet(c: String): String {
        return when (capsState) {
            CapsState.None -> c.lowercase()
            else -> c.uppercase()
        }
    }

    private var punctuationMapping: Map<String, String> = mapOf()
    private fun transformPunctuation(p: String) = punctuationMapping.getOrDefault(p, p)

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        var transformed = action
        when (action) {
            is KeyAction.FcitxKeyAction -> when (source) {
                KeyActionListener.Source.Keyboard -> {
                    val caps = capsState
                    val raw = action.act
                    val text = when (caps) {
                        CapsState.None -> raw.lowercase()
                        CapsState.Once, CapsState.Lock -> raw.uppercase()
                    }
                    // 英文：字母直出；全键中文：走雾凇拼音引擎.
                    if (!isChineseFullMode() && text.length == 1 && text[0].isLetter()) {
                        transformed = KeyAction.CommitAction(text)
                        if (caps == CapsState.Once) switchCapsState()
                    } else {
                        transformed = when (caps) {
                            CapsState.None -> action.copy(act = text)
                            CapsState.Once -> {
                                switchCapsState()
                                action.copy(
                                    act = text,
                                    states = KeyStates(KeyState.Virtual, KeyState.Shift),
                                )
                            }
                            CapsState.Lock -> action.copy(
                                act = text,
                                states = KeyStates(KeyState.Virtual, KeyState.CapsLock),
                            )
                        }
                    }
                }
                KeyActionListener.Source.Popup -> {
                    if (capsState == CapsState.Once) {
                        switchCapsState()
                    }
                }
            }
            is KeyAction.CapsAction -> {
                // 拼写中短按 → 分词；长按/双击仍切 Caps（一键两用）.
                if (shouldCapsActAsSegment() && !action.lock) {
                    transformed = KeyAction.FcitxKeyAction("'")
                } else {
                    switchCapsState(action.lock)
                }
            }
            else -> {}
        }
        super.onAction(transformed, source)
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (preeditEmpty == empty) return
        preeditEmpty = empty
        if (shouldCapsActAsSegment() && capsState != CapsState.None) {
            capsState = CapsState.None
            updateAlphabetKeys()
        }
        updateCapsButtonAppearance()
    }

    override fun onContentEmptyStateUpdate(empty: Boolean) {
        `return`.setSendActive(!empty)
    }

    override fun onAttach() {
        capsState = CapsState.None
        preeditEmpty = true
        updateCapsButtonAppearance()
        updateAlphabetKeys()
        // 字母居中，数字/符号在上方
        forceTopLeftHints()
        val chinese = isChineseFullMode()
        updateLangSwitch(chineseActive = chinese)
        applyFullKeySpaceLabel(chinese = chinese, imeLabel = null)
        // Default gray until KeyboardWindow reports content.
        `return`.setSendActive(false)
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        `return`.mainText.text = when (returnDrawable) {
            R.drawable.ic_baseline_send_24 -> "发送"
            R.drawable.ic_baseline_search_24 -> "搜索"
            R.drawable.ic_baseline_done_24 -> "完成"
            R.drawable.ic_baseline_arrow_forward_24 -> "前往"
            R.drawable.ic_baseline_keyboard_tab_24 -> "下一项"
            else -> "前往"
        }
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        punctuationMapping = mapping
        updatePunctuationKeys()
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        // 不用 super：引擎若仍挂着仓·九宫格，空格会误显示「仓」.
        if (capsState != CapsState.None) {
            switchCapsState()
        }
        val chinese = isChineseFullMode()
        updateLangSwitch(chineseActive = chinese)
        val engineLabel = ime.subMode.label.ifEmpty { ime.subMode.name }
        applyFullKeySpaceLabel(chinese = chinese, imeLabel = engineLabel)
        updateCapsButtonAppearance()
    }

    /**
     * 全键空格：中文固定「雾凇拼音」（引擎标签若已是雾凇/全拼则沿用）；英文显示「English」.
     */
    private fun applyFullKeySpaceLabel(chinese: Boolean, imeLabel: String?) {
        val space = findViewById<TextKeyView?>(R.id.button_space) ?: return
        val label = if (chinese) {
            val raw = imeLabel.orEmpty()
            when {
                raw.contains("雾凇") -> raw
                raw.contains("全拼") || (raw.contains("拼音") && !raw.contains("九宫") && !raw.contains("仓")) ->
                    raw
                else -> "雾凇拼音"
            }
        } else {
            "English"
        }
        centerSpaceLabel(space)
        space.mainText.text = label
    }

    /** 空格方案名水平+垂直居中（雾凇拼音 / English）. */
    private fun centerSpaceLabel(space: TextKeyView) {
        space.mainText.gravity = Gravity.CENTER
        space.mainText.textAlignment = View.TEXT_ALIGNMENT_CENTER
        space.mainText.setTextColor(theme.altKeyTextColor.alpha(0.85f))
        space.mainText.setCompoundDrawables(null, null, null, null)
        space.mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            topMargin = 0
            bottomMargin = 0
            leftMargin = 0
            rightMargin = 0
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID
            rightToRight = ConstraintLayout.LayoutParams.PARENT_ID
            bottomToTop = ConstraintLayout.LayoutParams.UNSET
        }
        (space as? AltTextKeyView)?.altText?.visibility = View.GONE
    }

    fun updateLangSwitch(chineseActive: Boolean) {
        if (!::langSwitchGlyph.isInitialized) return
        langSwitchGlyph.setChineseActive(chineseActive)
        updateCapsButtonAppearance()
    }

    private fun transformPopupPreview(c: String): String {
        if (c.length != 1) return c
        if (c[0].isLetter()) return transformAlphabet(c)
        return transformPunctuation(c)
    }

    override fun onPopupAction(action: PopupAction) {
        val newAction = when (action) {
            is PopupAction.PreviewAction -> action.copy(content = transformPopupPreview(action.content))
            is PopupAction.PreviewUpdateAction -> action.copy(content = transformPopupPreview(action.content))
            is PopupAction.ShowKeyboardAction -> {
                when (val kb = action.keyboard) {
                    is KeyDef.Popup.Keyboard.Preset -> {
                        val label = kb.label
                        if (label.length == 1 && label[0].isLetter())
                            action.copy(
                                keyboard = kb.copy(label = transformAlphabet(label))
                            )
                        else action
                    }
                    // 角标可能已中文化（。！等），弹出项同步 transform
                    is KeyDef.Popup.Keyboard.Explicit -> action.copy(
                        keyboard = KeyDef.Popup.Keyboard.Explicit(
                            Array(kb.items.size) { transformPunctuation(kb.items[it]) }
                        )
                    )
                }
            }
            else -> action
        }
        super.onPopupAction(newAction)
    }

    private fun switchCapsState(lock: Boolean = false) {
        capsState =
            if (lock) {
                when (capsState) {
                    CapsState.Lock -> CapsState.None
                    else -> CapsState.Lock
                }
            } else {
                when (capsState) {
                    CapsState.None -> CapsState.Once
                    else -> CapsState.None
                }
            }
        updateCapsButtonAppearance()
        updateAlphabetKeys()
    }

    private fun updateCapsButtonAppearance() {
        val segment = shouldCapsActAsSegment()
        caps.mainText.text = when {
            segment -> "分词"
            capsState == CapsState.Lock -> "⇪"
            capsState == CapsState.Once -> "⇧·"
            else -> "⇧"
        }
        caps.mainText.setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_DIP,
            if (segment) 15f else 18f,
        )
    }

    private fun updateLangSwitchKey(visible: Boolean) {
        lang.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun updateAlphabetKeys() {
        textKeys.forEach {
            if (it.def !is KeyDef.Appearance.AltText) return@forEach
            it.mainText.text = it.def.displayText.let { str ->
                if (str.length != 1 || !str[0].isLetter()) return@forEach
                if (keepLettersUppercase) str.uppercase() else transformAlphabet(str)
            }
        }
    }

    private fun updatePunctuationKeys() {
        textKeys.forEach {
            if (it.id == R.id.button_caps) return@forEach
            if (it is AltTextKeyView) {
                it.def as KeyDef.Appearance.AltText
                it.altText.text = transformPunctuation(it.def.altText)
            } else {
                it.def as KeyDef.Appearance.Text
                it.mainText.text = it.def.displayText.let { str ->
                    if (str.isEmpty() || str[0].run { isLetter() || isWhitespace() }) return@forEach
                    transformPunctuation(str)
                }
            }
        }
    }

    private fun forceTopLeftHints() {
        keyRows.forEach { row ->
            for (i in 0 until row.childCount) {
                val key = row.getChildAt(i) as? AltTextKeyView ?: continue
                // 空格单独居中方案名，不套字母键角标布局
                if (key.id == R.id.button_space) continue
                key.forceTopLeftAltText()
            }
        }
    }

    private fun setupSpaceMic() {
        centerSpaceLabel(space)
    }

    private fun setupLangSwitchAppearance() {
        val key = lang
        key.mainText.visibility = View.GONE
        val panel = key.getChildAt(0) as? ConstraintLayout ?: return
        langSwitchGlyph = T9LangSwitchView(context).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setColors(theme.keyTextColor, theme.altKeyTextColor.alpha(0.45f))
            setChineseActive(false)
        }
        panel.add(
            langSwitchGlyph,
            lParams(0, 0) {
                topOfParent()
                bottomOfParent()
                leftOfParent()
                rightOfParent()
            },
        )
    }
}

/** 全键 Shift：空闲时大小写；拼写中短按分词（'），长按仍切 Caps. */
private class CapsSegmentKey : KeyDef(
    Appearance.Text(
        displayText = "⇧",
        textSize = 18f,
        textStyle = Typeface.BOLD,
        percentWidth = 0.15f,
        variant = Variant.Alternative,
        viewId = R.id.button_caps,
    ),
    setOf(
        Behavior.Press(KeyAction.CapsAction(false)),
        Behavior.LongPress(KeyAction.CapsAction(true)),
        Behavior.DoubleTap(KeyAction.CapsAction(true)),
    ),
)

class WeChatSpaceKey : KeyDef(
    Appearance.AltText(
        displayText = " ",
        altText = "",
        textSize = 13f,
        percentWidth = 0f,
        border = Border.Special,
        viewId = R.id.button_space,
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_space))),
        Behavior.LongPress(KeyAction.SpaceLongPressAction),
    ),
)

class WeChatReturnKey(
    percentWidth: Float = 0.15f,
) : KeyDef(
    Appearance.Text(
        displayText = "前往",
        textSize = 16f,
        textStyle = Typeface.BOLD,
        percentWidth = percentWidth,
        // Start gray; turns accent blue when editor/preedit has content.
        variant = Variant.Alternative,
        border = Border.Special,
        viewId = R.id.button_return,
        soundEffect = InputFeedbacks.SoundEffect.Return,
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_Return))),
    ),
)
