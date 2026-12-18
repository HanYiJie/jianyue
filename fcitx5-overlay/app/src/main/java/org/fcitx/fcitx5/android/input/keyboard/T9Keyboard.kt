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
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.GestureType
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.OnGestureListener
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Border
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Variant
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.utils.alpha
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.topToTopOf
import splitties.views.dsl.core.add

/**
 * WeChat-style T9 pad: letter-first keys, 分词 / 重输 / 发送, 符号·123·空格·中英.
 * Digits still go to the engine for RIME `t9` algebra.
 */
@SuppressLint("ViewConstructor")
class T9Keyboard(
    context: Context,
    theme: Theme,
) : BaseKeyboard(context, theme, Layout) {

    companion object {
        const val Name = "T9"
        /**
         * Right column vs digit cols = 0.72 : 1 (matches preview grid
         * `1fr 1fr 1fr 0.72fr` → 0.72/3.72).
         */
        const val SideWidth = 0.72f / 3.72f
        const val CellWidth = (1f - SideWidth) / 3f
        /** Left 选音/符号栏宽度（dp）= preview `--side: 48px`. */
        const val SideBarWidthDp = 48
        const val SideBarGapDp = 5
        /** 123 / 中英 占位 percent（实际宽度用 BottomPairWidthDp）. */
        const val BottomPairWidth = 0.14f
        /** 123 / 中英 固定宽度（原大小）. */
        const val BottomPairWidthDp = 56

        val Layout: List<List<KeyDef>> = listOf(
            listOf(
                T9DigitKey("1", "分词", CellWidth),
                T9DigitKey("2", "ABC", CellWidth),
                T9DigitKey("3", "DEF", CellWidth),
                BackspaceKey(SideWidth),
            ),
            listOf(
                T9DigitKey("4", "GHI", CellWidth),
                T9DigitKey("5", "JKL", CellWidth),
                T9DigitKey("6", "MNO", CellWidth),
                T9ResetKey(SideWidth),
            ),
            listOf(
                T9DigitKey("7", "PQRS", CellWidth),
                T9DigitKey("8", "TUV", CellWidth),
                T9DigitKey("9", "WXYZ", CellWidth),
                // Placeholder; real 发送 is re-parented to span this row + bottom.
                T9SendKey(SideWidth),
            ),
            // Bottom: 符号(=选音栏宽) · 123(左齐7) · 空格 · 中/英(右齐9)；原大小.
            listOf(
                T9SymbolKey(0.01f), // width fixed in setupBottomRowAlignment
                LayoutSwitchKey("123", NumberKeyboard.Name, BottomPairWidth, Variant.Alternative),
                T9SpaceKey(),
                T9LangKey(BottomPairWidth),
            ),
        )
    }

    val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
    val lang: TextKeyView by lazy { findViewById(R.id.button_lang) }
    val space: TextKeyView by lazy { findViewById(R.id.button_space) }
    val `return`: TextKeyView by lazy { findViewById(R.id.button_return) }

    private val swipeClearThreshold = dp(36f)
    private lateinit var langSwitchGlyph: T9LangSwitchView

    init {
        setupTallSendKey()
        setupBottomRowAlignment()
        setupBackspaceSwipeClear()
        forceCornerDigitHints()
        setupSpaceMicWithCornerZero()
        setupLangSwitchAppearance()
    }

    /**
     * 符号 = 选音栏同宽；123 左齐「7」；中英右齐「9」；空格吃中间.
     * 不用二次实测改 margin（会把中英键挤没）.
     */
    private fun setupBottomRowAlignment() {
        if (keyRows.size < 4) return
        val row = keyRows[3]
        if (row.childCount < 4) return
        val symbol = row.getChildAt(0)
        val num = row.getChildAt(1)
        val spaceKey = row.getChildAt(2)
        val langKey = row.getChildAt(3)
        val sideW = dp(SideBarWidthDp)
        val gap = dp(SideBarGapDp)
        val pairW = dp(BottomPairWidthDp)
        symbol.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = sideW
            matchConstraintPercentWidth = 0f
            marginEnd = 0
        }
        num.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = pairW
            matchConstraintPercentWidth = 0f
            marginStart = gap
        }
        langKey.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = pairW
            matchConstraintPercentWidth = 0f
            marginEnd = 0
        }
        spaceKey.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = 0
            matchConstraintPercentWidth = 0f
            matchConstraintDefaultWidth = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT_SPREAD
        }
        langKey.visibility = View.VISIBLE
    }

    private fun forceCornerDigitHints() {
        keyRows.take(3).forEach { row ->
            for (i in 0 until row.childCount) {
                (row.getChildAt(i) as? AltTextKeyView)?.let { key ->
                    key.forceTopRightAltText()
                    key.mainText.gravity = Gravity.CENTER
                    key.mainText.textAlignment = View.TEXT_ALIGNMENT_CENTER
                }
            }
        }
    }

    /** Schema name centered on space; digit hint `0` stays top-right. */
    private fun setupSpaceMicWithCornerZero() {
        val sv = space as? AltTextKeyView ?: return
        sv.forceTopRightAltText()
        sv.mainText.gravity = Gravity.CENTER
        sv.mainText.textAlignment = View.TEXT_ALIGNMENT_CENTER
        sv.mainText.setTextColor(theme.altKeyTextColor.alpha(0.85f))
        sv.mainText.setCompoundDrawables(null, null, null, null)
    }

    private fun setupTallSendKey() {
        if (keyRows.size < 4) return
        val send = `return`
        val letterRow = keyRows[2]
        val bottomRow = keyRows[3]

        // Keep an invisible spacer in-row (same SideWidth as 退格/重输) so 789
        // column widths stay identical to 456; real 发送 overlays spacer + bottom.
        val spacer = View(context).apply {
            id = View.generateViewId()
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            isClickable = false
            isFocusable = false
        }
        val wxyz = letterRow.getChildAt(letterRow.childCount - 2)
        (send.parent as? ViewGroup)?.removeView(send)
        letterRow.add(
            spacer,
            lParams(0, 0) {
                centerVertically()
                matchConstraintPercentWidth = SideWidth
                leftToRightOf(wxyz)
                rightOfParent()
                horizontalChainStyle = LayoutParams.CHAIN_PACKED
            },
        )
        wxyz.updateLayoutParams<ConstraintLayout.LayoutParams> {
            rightToLeft = spacer.id
            rightToRight = LayoutParams.UNSET
        }

        // Tall 发送贴右；宽度对齐退格/重输列（letterRow 内 spacer），与预览同列.
        // 底栏右缘 = 发送左缘 = 「9」右缘（不要再加 gap，否则中英右缘会偏左）.
        val sendW = dp(56)
        add(
            send,
            lParams(sendW, 0) {
                topToTopOf(letterRow)
                bottomOfParent()
                rightOfParent()
            },
        )
        bottomRow.updateLayoutParams<LayoutParams> {
            width = 0
            matchConstraintDefaultWidth = LayoutParams.MATCH_CONSTRAINT_SPREAD
            matchConstraintPercentWidth = 1f
            horizontalBias = 0f
            leftToLeft = LayoutParams.PARENT_ID
            rightToRight = LayoutParams.PARENT_ID
            rightToLeft = LayoutParams.UNSET
            marginStart = 0
            marginEnd = sendW
        }
        // Sync to spacer only after a real measure. A one-shot post() can run while
        // T9 is still GONE / pre-layout (width=0) and lock marginEnd to 48dp — then
        // 中英 shifts right and 发送 looks crushed until the IME process restarts.
        var lastSynced = -1
        val syncSendWidth = fun() {
            val w = spacer.width
            if (w <= 0 || w == lastSynced) return
            lastSynced = w
            send.updateLayoutParams<LayoutParams> { this.width = w }
            bottomRow.updateLayoutParams<LayoutParams> { marginEnd = w }
        }
        spacer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncSendWidth() }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncSendWidth() }
        post { syncSendWidth() }
    }

    /**
     * Inset the top 3 rows (九键) so the overlay side bar fits;
     * bottom row stays full-bleed to the left (fills the freed side-bar slot).
     */
    fun applySideBarInset(insetPx: Int) {
        keyRows.take(3).forEach { row ->
            row.updateLayoutParams<LayoutParams> {
                marginStart = insetPx
            }
        }
        if (keyRows.size >= 4) {
            keyRows[3].updateLayoutParams<LayoutParams> {
                marginStart = 0
            }
        }
    }

    /**
     * 选词栏贴齐「分词」键面方框上沿、「PQRS」键面方框下沿；
     * 符号键可视宽度与选词栏同宽（补偿 KeyView hMargin）。
     */
    fun attachSideBar(bar: View) {
        var lastTop = Int.MIN_VALUE
        var lastHeight = Int.MIN_VALUE
        var lastWidth = Int.MIN_VALUE
        var lastLeft = Int.MIN_VALUE
        val sync = Runnable {
            if (keyRows.size < 4) return@Runnable
            val fen = keyRows[0].getChildAt(0) as? KeyView ?: return@Runnable
            val pqrs = keyRows[2].getChildAt(0) as? KeyView ?: return@Runnable
            val symbol = keyRows[3].getChildAt(0) as? KeyView ?: return@Runnable
            if (fen.height <= 0 || pqrs.height <= 0) return@Runnable

            // Align to the drawn key face (appearance inset by vMargin), not the row bounds.
            val boxTop = keyRows[0].top + fen.top + fen.vMargin
            val boxBottom = keyRows[2].top + pqrs.top + pqrs.height - pqrs.vMargin
            val barHeight = boxBottom - boxTop
            if (barHeight <= 0) return@Runnable

            val gap = dp(SideBarGapDp)
            val barW = dp(SideBarWidthDp)
            // 符号可视方框左右也有 hMargin；选词栏左缘与符号可视左缘对齐。
            val barLeft = symbol.hMargin
            if (boxTop == lastTop && barHeight == lastHeight &&
                barW == lastWidth && barLeft == lastLeft
            ) {
                return@Runnable
            }
            lastTop = boxTop
            lastHeight = barHeight
            lastWidth = barW
            lastLeft = barLeft

            bar.updateLayoutParams<ConstraintLayout.LayoutParams> {
                width = barW
                height = barHeight
                matchConstraintPercentHeight = 0f
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.UNSET
                topMargin = boxTop
                marginStart = barLeft
                leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID
            }

            // Touch width = 可视宽 + 两侧 hMargin，使符号方框宽 = 选词栏宽.
            val symbolTouchW = barW + symbol.hMargin * 2
            symbol.updateLayoutParams<ConstraintLayout.LayoutParams> {
                width = symbolTouchW
                matchConstraintPercentWidth = 0f
            }
            // 123 左缘对齐「7」列：inset = 选词栏右缘 + gap.
            val inset = barLeft + barW + gap
            val num = keyRows[3].getChildAt(1)
            num?.updateLayoutParams<ConstraintLayout.LayoutParams> {
                marginStart = (inset - symbolTouchW).coerceAtLeast(0)
            }
            applySideBarInset(inset)
        }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post(sync) }
        post(sync)
    }

    private fun setupBackspaceSwipeClear() {
        val bs = backspace
        val haptic = AppPrefs.getInstance().keyboard.hapticOnRepeat.getValue()
        bs.swipeEnabled = true
        bs.swipeRepeatEnabled = true
        bs.swipeThresholdX = dp(10f)
        bs.swipeThresholdY = swipeClearThreshold
        bs.onGestureListener = OnGestureListener { view, event ->
            when (event.type) {
                GestureType.Move -> {
                    when {
                        event.countY < 0 -> true
                        event.countX != 0 -> {
                            onAction(KeyAction.MoveSelectionAction(event.countX))
                            if (haptic) InputFeedbacks.hapticFeedback(view)
                            true
                        }
                        else -> false
                    }
                }
                GestureType.Up -> {
                    if (event.totalY <= -1) {
                        onAction(KeyAction.ResetAction)
                        true
                    } else {
                        onAction(KeyAction.DeleteSelectionAction(event.totalX))
                        false
                    }
                }
                else -> false
            }
        }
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

    override fun onContentEmptyStateUpdate(empty: Boolean) {
        `return`.setSendActive(!empty)
    }

    override fun onAttach() {
        super.onAttach()
        updateLangSwitch(chineseActive = true)
        // 再次锁定：ABC 居中、数字右上角（避免标点位置偏好改回「底部」）.
        forceCornerDigitHints()
        setupSpaceMicWithCornerZero()
        // Default gray until KeyboardWindow reports content.
        `return`.setSendActive(false)
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        super.onInputMethodUpdate(ime)
        updateLangSwitch(chineseActive = true)
        // 九键空格显示「仓·九宫格」，避免未部署时只剩「t」/「ㄓ」
        val space = findViewById<TextKeyView?>(R.id.button_space) ?: return
        val name = ime.subMode.name
        val short = ime.subMode.label
        val label = when {
            name.contains("仓") || name.contains("九宫") -> name
            short.contains("仓") || short.contains("九宫") ->
                if (short.length <= 2) "仓·九宫格" else short
            name.equals("t9", ignoreCase = true) ||
                short.equals("t9", ignoreCase = true) ||
                short.equals("t", ignoreCase = true) -> "仓·九宫格"
            ime.uniqueName == "rime" -> "仓·九宫格"
            else -> name.ifEmpty { short.ifEmpty { "仓·九宫格" } }
        }
        space.mainText.gravity = Gravity.CENTER
        space.mainText.textAlignment = View.TEXT_ALIGNMENT_CENTER
        space.mainText.setTextColor(theme.altKeyTextColor.alpha(0.85f))
        space.mainText.text = label
        // Keep「0」as top-right corner hint while schema label stays centered.
        (space as? AltTextKeyView)?.forceTopRightAltText()
    }

    /** Paint WeChat-style 中/英 glyph directly onto the lang key. */
    private fun setupLangSwitchAppearance() {
        val key = lang
        key.visibility = View.VISIBLE
        val panel = key.getChildAt(0) as? ConstraintLayout
        if (panel == null) {
            // Fallback: keep plain label if structure unexpected.
            key.mainText.visibility = View.VISIBLE
            key.mainText.text = "中/英"
            return
        }
        key.mainText.visibility = View.INVISIBLE
        langSwitchGlyph = T9LangSwitchView(context).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setColors(theme.keyTextColor, theme.altKeyTextColor.alpha(0.45f))
            setChineseActive(true)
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
        langSwitchGlyph.bringToFront()
    }

    private fun updateLangSwitch(chineseActive: Boolean) {
        if (!::langSwitchGlyph.isInitialized) return
        langSwitchGlyph.setChineseActive(chineseActive)
    }

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        // 长按弹出的字母：直接上屏，不进仓九宫格数字码.
        val transformed =
            if (source == KeyActionListener.Source.Popup &&
                action is KeyAction.FcitxKeyAction &&
                action.act.length == 1 &&
                action.act[0].isLetter()
            ) {
                KeyAction.CommitAction(action.act)
            } else {
                action
            }
        super.onAction(transformed, source)
    }

    override fun onPopupAction(action: PopupAction) {
        super.onPopupAction(action)
    }
}

/** Letter-first T9 key; digit is corner hint, press still commits the digit. */
class T9DigitKey(
    digit: String,
    letters: String,
    percentWidth: Float = 0.26f,
    variant: Variant = Variant.Normal,
) : KeyDef(
    Appearance.AltText(
        displayText = letters,
        altText = digit,
        // 分词 / 四字母键统一略小，避免「1分词」过大、PQRS/WXYZ 显歪.
        textSize = when {
            letters == "分词" -> 16f
            letters.length >= 4 -> 15.5f
            letters.length >= 3 -> 17.5f
            else -> 18f
        },
        textStyle = Typeface.BOLD,
        percentWidth = percentWidth,
        variant = variant,
    ),
    setOf(
        Behavior.Press(KeyAction.FcitxKeyAction(digit)),
    ),
    buildT9DigitPopup(digit, letters),
)

private fun buildT9DigitPopup(digit: String, letters: String): Array<KeyDef.Popup> {
    // 分词键不弹字母.
    if (letters == "分词" || letters.isEmpty()) {
        return arrayOf(KeyDef.Popup.Preview(letters))
    }
    // 长按单行：大写 → 数字 → 小写（A B C 2 a b c）.
    val upper = letters.map { it.uppercaseChar().toString() }
    val lower = letters.map { it.lowercaseChar().toString() }
    val items = (upper + listOf(digit) + lower).toTypedArray()
    return arrayOf(
        KeyDef.Popup.Preview(letters),
        KeyDef.Popup.Keyboard.Explicit(items),
    )
}

class T9ResetKey(
    percentWidth: Float = 0.22f,
) : KeyDef(
    Appearance.Text(
        displayText = "重输",
        textSize = 16f,
        textStyle = Typeface.BOLD,
        percentWidth = percentWidth,
        variant = Variant.Alternative,
    ),
    setOf(
        Behavior.Press(KeyAction.ResetAction),
    ),
)

class T9SendKey(
    percentWidth: Float = 0.22f,
) : KeyDef(
    Appearance.Text(
        displayText = "发送",
        textSize = 18f,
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

class T9TextActionKey(
    label: String,
    percentWidth: Float,
    action: KeyAction,
    variant: Variant = Variant.Alternative,
) : KeyDef(
    Appearance.Text(
        displayText = label,
        textSize = 15f,
        textStyle = Typeface.BOLD,
        percentWidth = percentWidth,
        variant = variant,
    ),
    setOf(
        Behavior.Press(action),
    ),
)

/** 「符号」键：点按打开符号面板（表情已移到工具栏）. */
class T9SymbolKey(
    percentWidth: Float = 0.01f,
) : KeyDef(
    Appearance.Text(
        displayText = "符号",
        textSize = 15f,
        textStyle = Typeface.BOLD,
        percentWidth = percentWidth,
        variant = Variant.Alternative,
    ),
    setOf(
        Behavior.Press(KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol)),
    ),
)

class T9LangKey(
    percentWidth: Float = 0.22f,
) : KeyDef(
    Appearance.Text(
        displayText = "中/英",
        textSize = 15f,
        textStyle = Typeface.BOLD,
        percentWidth = percentWidth,
        // Same alt grey as 123 / 符号 (preview `.k.alt`).
        variant = Variant.Alternative,
        viewId = R.id.button_lang,
    ),
    setOf(
        // Tap only: long-press used to open system IME picker and felt like「键盘收起」.
        Behavior.Press(KeyAction.LangSwitchAction),
    ),
)

class T9SpaceKey : KeyDef(
    Appearance.AltText(
        displayText = " ",
        altText = "0",
        textSize = 13f,
        percentWidth = 0f,
        border = Border.Special,
        viewId = R.id.button_space,
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_space))),
        Behavior.LongPress(KeyAction.FcitxKeyAction("0")),
    ),
)
