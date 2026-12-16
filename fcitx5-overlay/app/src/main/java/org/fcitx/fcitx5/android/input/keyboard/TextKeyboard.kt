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
import org.fcitx.fcitx5.android.utils.alpha
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add

/**
 * WeChat-style English 26-key: corner hints top-left, bottom 符号·123·,·空格·.·中英·前往.
 */
@SuppressLint("ViewConstructor")
class TextKeyboard(
    context: Context,
    theme: Theme
) : BaseKeyboard(context, theme, Layout) {

    enum class CapsState { None, Once, Lock }

    companion object {
        const val Name = "Text"

        val Layout: List<List<KeyDef>> = listOf(
            listOf(
                AlphabetKey("Q", "1"),
                AlphabetKey("W", "2"),
                AlphabetKey("E", "3"),
                AlphabetKey("R", "4"),
                AlphabetKey("T", "5"),
                AlphabetKey("Y", "6"),
                AlphabetKey("U", "7"),
                AlphabetKey("I", "8"),
                AlphabetKey("O", "9"),
                AlphabetKey("P", "0"),
            ),
            listOf(
                AlphabetKey("A", "~"),
                AlphabetKey("S", "!"),
                AlphabetKey("D", "@"),
                AlphabetKey("F", "#"),
                AlphabetKey("G", "%"),
                AlphabetKey("H", "'"),
                AlphabetKey("J", "&"),
                AlphabetKey("K", "*"),
                AlphabetKey("L", "?"),
            ),
            listOf(
                CapsKey(),
                AlphabetKey("Z", "("),
                AlphabetKey("X", ")"),
                AlphabetKey("C", "-"),
                AlphabetKey("V", "_"),
                AlphabetKey("B", ":"),
                AlphabetKey("N", ";"),
                AlphabetKey("M", "/"),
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

    val caps: ImageKeyView by lazy { findViewById(R.id.button_caps) }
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
                    // 英文 26 键：拉丁字母直接上屏，绝不走雾凇全拼（避免「切英文仍是中文」）.
                    if (text.length == 1 && text[0].isLetter()) {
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
            is KeyAction.CapsAction -> switchCapsState(action.lock)
            else -> {}
        }
        super.onAction(transformed, source)
    }

    override fun onAttach() {
        capsState = CapsState.None
        updateCapsButtonIcon()
        updateAlphabetKeys()
        // English 26-key →「英」active on the switch glyph.
        updateLangSwitch(chineseActive = false)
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
        // Show current RIME scheme on space (same as T9 / 符号 / 表情).
        super.onInputMethodUpdate(ime)
        if (capsState != CapsState.None) {
            switchCapsState()
        }
        // English 26-key board:「英」is the active (top-left) glyph.
        updateLangSwitch(chineseActive = false)
    }

    fun updateLangSwitch(chineseActive: Boolean) {
        if (!::langSwitchGlyph.isInitialized) return
        langSwitchGlyph.setChineseActive(chineseActive)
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
                when (action.keyboard) {
                    is KeyDef.Popup.Keyboard.Preset -> {
                        val label = action.keyboard.label
                        if (label.length == 1 && label[0].isLetter())
                            action.copy(
                                keyboard = action.keyboard.copy(label = transformAlphabet(label))
                            )
                        else action
                    }
                    is KeyDef.Popup.Keyboard.Explicit -> action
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
        updateCapsButtonIcon()
        updateAlphabetKeys()
    }

    private fun updateCapsButtonIcon() {
        caps.img.apply {
            setImageResource(
                when (capsState) {
                    CapsState.None -> R.drawable.ic_capslock_none
                    CapsState.Once -> R.drawable.ic_capslock_once
                    CapsState.Lock -> R.drawable.ic_capslock_lock
                }
            )
        }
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
                (row.getChildAt(i) as? AltTextKeyView)?.forceTopLeftAltText()
            }
        }
    }

    private fun setupSpaceMic() {
        val sv = space as? AltTextKeyView ?: return
        sv.forceTopRightAltText()
        sv.mainText.gravity = Gravity.CENTER
        sv.mainText.setTextColor(theme.altKeyTextColor.alpha(0.85f))
        sv.mainText.setCompoundDrawables(null, null, null, null)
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
        variant = Variant.Accent,
        border = Border.Special,
        viewId = R.id.button_return,
        soundEffect = InputFeedbacks.SoundEffect.Return,
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_Return))),
    ),
)
