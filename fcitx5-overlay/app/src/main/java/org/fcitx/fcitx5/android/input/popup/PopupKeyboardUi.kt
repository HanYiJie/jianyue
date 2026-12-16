/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.popup

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.ViewOutlineProvider
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.view
import splitties.views.gravityCenter
import splitties.views.gravityEnd
import splitties.views.gravityStart
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * @param ctx [Context]
 * @param theme [Theme]
 * @param outerBounds bound [Rect] of [PopupComponent] root view.
 * @param triggerBounds bound [Rect] of popup trigger view. Used to calculate free space of both sides and
 * determine column order. See [focusColumn] and [columnOrder].
 * @param onDismissSelf callback when popup keyboard wants to close
 * @param radius popup keyboard and key radius
 * @param keyWidth key width in popup keyboard
 * @param keyHeight key height in popup keyboard
 * @param popupHeight popup preview view height. Used to transform gesture coordinate from
 * trigger view to popup keyboard view. See [offsetX] and [offsetY].
 * @param keys character to commit when triggered
 * @param labels symbols to show on keys
 */
class PopupKeyboardUi(
    override val ctx: Context,
    theme: Theme,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit = {},
    private val radius: Float,
    private val keyWidth: Int,
    private val keyHeight: Int,
    private val popupHeight: Int,
    private val keys: Array<String>,
    private val labels: Array<String>
) : PopupContainerUi(ctx, theme, outerBounds, triggerBounds, onDismissSelf) {

    class PopupKeyUi(
        override val ctx: Context,
        val theme: Theme,
        val text: String,
        labelSize: Float = 23f,
    ) : Ui {

        val textView = view(::AutoScaleTextView) {
            text = this@PopupKeyUi.text
            scaleMode = AutoScaleTextView.Mode.Proportional
            textSize = labelSize
            setTextColor(theme.keyTextColor)
        }

        override val root = frameLayout {
            add(textView, lParams {
                gravity = gravityCenter
            })
        }
    }

    private val inactiveBackground = GradientDrawable().apply {
        cornerRadius = radius
        setColor(theme.popupBackgroundColor)
    }

    private val focusBackground = GradientDrawable().apply {
        cornerRadius = radius
        setColor(theme.genericActiveBackgroundColor)
    }

    // 单行 Explicit（如 T9：A B C 2 a b c）按数组顺序从左到右，不再绕焦点重排.
    private val sequentialOrder = keys.size <= 10

    // T9 长按条略收窄，避免一整排又宽又胖.
    private val cellWidth =
        if (sequentialOrder) (keyWidth * 0.72f).roundToInt().coerceAtLeast(ctx.dp(26))
        else keyWidth
    private val cellHeight =
        if (sequentialOrder) (keyHeight * 0.88f).roundToInt().coerceAtLeast(ctx.dp(40))
        else keyHeight
    private val labelSize = if (sequentialOrder) 18f else 23f

    private val rowCount: Int
    private val columnCount: Int

    // those 2 variables meas initial focus row/column during initialization
    private val focusRow: Int
    private val focusColumn: Int

    init {
        val keyCount: Float = keys.size.toFloat()
        // T9 长按（大写+数字+小写，约 7–9 键）强制单行；再多才折行.
        rowCount = if (sequentialOrder) 1 else ceil(keyCount / 5).toInt()
        columnCount = (keyCount / rowCount).roundToInt()

        focusRow = 0
        focusColumn = if (sequentialOrder) {
            // 九键：焦点落数字；26 键：焦点落首位角标符号（非字母），否则再算几何中位.
            val digitIdx = keys.indexOfFirst { it.length == 1 && it[0].isDigit() }
            val symbolIdx = keys.indexOfFirst { it.isNotEmpty() && !it[0].isLetter() }
            when {
                digitIdx >= 0 -> digitIdx.coerceIn(0, columnCount - 1)
                symbolIdx >= 0 -> symbolIdx.coerceIn(0, columnCount - 1)
                else -> calcInitialFocusedColumn(columnCount, cellWidth, outerBounds, triggerBounds)
            }
        } else {
            // 多行：keys[0] 会摆在焦点格；角标符号放首位即可默认选中.
            calcInitialFocusedColumn(columnCount, cellWidth, outerBounds, triggerBounds)
        }
    }

    /**
     * Ideal X keeps the focused column under the finger; for sequential T9 rows,
     * clamp so the whole strip stays inside [outerBounds] (else edge keys clip G/o).
     */
    override val offsetX = run {
        var ox = ((triggerBounds.width() - cellWidth) / 2) - (cellWidth * focusColumn)
        if (sequentialOrder) {
            val popupW = columnCount * cellWidth
            val left = triggerBounds.left + ox
            if (left < outerBounds.left) {
                ox += outerBounds.left - left
            }
            val right = triggerBounds.left + ox + popupW
            if (right > outerBounds.right) {
                ox -= right - outerBounds.right
            }
            val left2 = triggerBounds.left + ox
            if (left2 < outerBounds.left) {
                ox += outerBounds.left - left2
            }
        }
        ox
    }
    override val offsetY = (triggerBounds.height() - popupHeight) - (cellHeight * (rowCount - 1))

    private val columnOrder =
        if (sequentialOrder) IntArray(columnCount) { it }
        else createColumnOrder(columnCount, focusColumn)

    /**
     * row with smaller index displays at bottom.
     * for example, keyOrders array:
     * ```
     * [[2, 0, 1, 3], [6, 4, 5, 7]]
     * ```
     * displays as
     * ```
     * | 6 | 4 | 5 | 7 |
     * | 2 | 0 | 1 | 3 |
     * ```
     * in which `0` indicates default focus
     */
    private val keyOrders = Array(rowCount) { row ->
        IntArray(columnCount) { col -> row * columnCount + columnOrder[col] }
    }

    private var focusedIndex = keyOrders[focusRow][focusColumn]

    private val keyUis = labels.map {
        PopupKeyUi(ctx, theme, it, labelSize)
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = verticalLayout root@{
        background = inactiveBackground
        outlineProvider = ViewOutlineProvider.BACKGROUND
        elevation = dp(2f)
        // add rows in reverse order, because newly added view shows at bottom
        for (i in rowCount - 1 downTo 0) {
            val order = keyOrders[i]
            add(horizontalLayout row@{
                for (j in 0 until columnCount) {
                    val keyUi = keyUis.getOrNull(order[j])
                    if (keyUi == null) {
                        // align columns to right (end) when first column is empty, eg.
                        // |   | 6 | 5 | 4 |(no free space)
                        // | 3 | 2 | 1 | 0 |(no free space)
                        gravity = if (j == 0) gravityEnd else gravityStart
                    } else {
                        add(keyUi.root, lParams(cellWidth, cellHeight))
                    }
                }
            }, lParams(width = matchParent))
        }
    }

    private fun markFocus(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = focusBackground
            textView.setTextColor(theme.genericActiveForegroundColor)
        }
    }

    private fun markInactive(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = null
            textView.setTextColor(theme.popupTextColor)
        }
    }

    override fun onChangeFocus(x: Float, y: Float): Boolean {
        // move to next row when gesture moves above 30% from bottom of current row
        var newRow = rowCount - (y / cellHeight - 0.2).roundToInt()
        // move to next column when gesture moves out of current column
        var newColumn = floor(x / cellWidth).toInt()
        // retain focus when gesture moves between ±2 rows/columns of range
        if (newRow < -2 || newRow > rowCount + 1 || newColumn < -2 || newColumn > columnCount + 1) {
            onDismissSelf(this)
            return true
        }
        newRow = limitIndex(newRow, rowCount)
        newColumn = limitIndex(newColumn, columnCount)
        val newFocus = keyOrders[newRow][newColumn]
        if (newFocus < keyUis.size) {
            markInactive(focusedIndex)
            markFocus(newFocus)
            focusedIndex = newFocus
        }
        return false
    }

    override fun onTrigger(): KeyAction? {
        val key = keys.getOrNull(focusedIndex) ?: return null
        return KeyAction.FcitxKeyAction(key)
    }

}
