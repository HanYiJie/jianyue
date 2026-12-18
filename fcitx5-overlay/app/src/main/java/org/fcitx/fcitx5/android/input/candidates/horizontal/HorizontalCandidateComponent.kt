/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.res.Configuration
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesUpdated
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.calculator.MathExpression
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.FlexboxVerticalDecoration
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.AlwaysFillWidth
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.AutoFillWidth
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.NeverFillWidth
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.fcitx.fcitx5.android.input.dependency.theme
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import kotlin.math.max

class HorizontalCandidateComponent :
    UniqueViewComponent<HorizontalCandidateComponent, RecyclerView>(), InputBroadcastReceiver {

    private val context by manager.context()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val inputView by manager.inputView()
    private val service by manager.inputMethodService()
    private val bar: KawaiiBarComponent by manager.must()

    private val fillStyle by AppPrefs.getInstance().keyboard.horizontalCandidateStyle
    private val calculatorEnabled by AppPrefs.getInstance().keyboard.calculatorSuggestion
    private val maxSpanCountPref by lazy {
        AppPrefs.getInstance().keyboard.run {
            if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
                expandedCandidateGridSpanCount
            else
                expandedCandidateGridSpanCountLandscape
        }
    }

    private var layoutMinWidth = 0
    private var layoutFlexGrow = 1f

    private var secondLayoutPassNeeded = false
    private var secondLayoutPassDone = false

    private val _expandedCandidateOffset = MutableSharedFlow<Int>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val expandedCandidateOffset = _expandedCandidateOffset.asSharedFlow()

    private var engineCandidates: Array<CandidateWord> = emptyArray()
    private var engineTotal = -1
    private var clientPreedit = ""
    private var panelPreedit = ""

    /** Calculator suggestion; null when inactive. */
    private var calcMatch: MathExpression.Match? = null
    private var calcFromPreedit = false

    private fun refreshExpanded(childCount: Int) {
        _expandedCandidateOffset.tryEmit(childCount)
        bar.expandButtonStateMachine.push(
            ExpandedCandidatesUpdated,
            ExpandedCandidatesEmpty to (adapter.total == childCount)
        )
    }

    val adapter: HorizontalCandidateViewAdapter by lazy {
        object : HorizontalCandidateViewAdapter(theme) {
            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                holder.itemView.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
                    minWidth = layoutMinWidth
                    flexGrow = layoutFlexGrow
                }
                val hasCalc = calcMatch != null
                holder.itemView.setOnClickListener {
                    if (hasCalc && holder.idx == 0) {
                        applyCalculatorResult()
                    } else {
                        val engineIdx = if (hasCalc) holder.idx - 1 else holder.idx
                        fcitx.launchOnReady { it.select(engineIdx) }
                    }
                }
                holder.itemView.setOnLongClickListener {
                    if (hasCalc && holder.idx == 0) return@setOnLongClickListener true
                    val engineIdx = if (hasCalc) holder.idx - 1 else holder.idx
                    inputView.showCandidateActionMenu(engineIdx, holder.candidate.text, holder.ui.root)
                    true
                }
            }

            override fun onViewRecycled(holder: CandidateViewHolder) {
                holder.itemView.setOnClickListener(null)
                holder.itemView.setOnLongClickListener(null)
                super.onViewRecycled(holder)
            }
        }
    }

    val layoutManager: FlexboxLayoutManager by lazy {
        object : FlexboxLayoutManager(context) {
            override fun canScrollVertically() = false
            override fun canScrollHorizontally() = false
            override fun onLayoutCompleted(state: RecyclerView.State) {
                super.onLayoutCompleted(state)
                val cnt = this.childCount
                if (secondLayoutPassNeeded) {
                    if (cnt < adapter.candidates.size) {
                        if (secondLayoutPassDone) return
                        secondLayoutPassDone = true
                        for (i in 0 until cnt) {
                            getChildAt(i)!!.updateLayoutParams<LayoutParams> {
                                flexGrow = 1f
                            }
                        }
                    } else {
                        secondLayoutPassNeeded = false
                    }
                }
                refreshExpanded(cnt)
            }
        }
    }

    private val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            paint.color = theme.dividerColor
        }
    }

    override val view by lazy {
        object : RecyclerView(context) {
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (fillStyle == AutoFillWidth) {
                    val maxSpanCount = maxSpanCountPref.getValue()
                    layoutMinWidth = w / maxSpanCount - dividerDrawable.intrinsicWidth
                }
            }
        }.apply {
            id = R.id.candidate_view
            itemAnimator = null
            adapter = this@HorizontalCandidateComponent.adapter
            layoutManager = this@HorizontalCandidateComponent.layoutManager
            addItemDecoration(FlexboxVerticalDecoration(dividerDrawable))
        }
    }

    override fun onClientPreeditUpdate(data: FormattedText) {
        clientPreedit = data.toString()
        reevaluateCalculator()
        publishCandidates()
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        panelPreedit = data.preedit.toString()
        reevaluateCalculator()
        publishCandidates()
    }

    override fun onSelectionUpdate(start: Int, end: Int) {
        // Digits may commit immediately; scan text before cursor for expressions.
        reevaluateCalculator()
        publishCandidates()
    }

    override fun onCandidateUpdate(data: FcitxEvent.CandidateListEvent.Data) {
        engineCandidates = data.candidates
        engineTotal = data.total
        applyFillStyle(engineCandidates.size)
        reevaluateCalculator()
        publishCandidates()
    }

    private fun applyFillStyle(candidateCount: Int) {
        val maxSpanCount = maxSpanCountPref.getValue()
        when (fillStyle) {
            NeverFillWidth -> {
                layoutMinWidth = 0
                layoutFlexGrow = 0f
                secondLayoutPassNeeded = false
            }
            AutoFillWidth -> {
                layoutMinWidth = view.width / maxSpanCount - dividerDrawable.intrinsicWidth
                layoutFlexGrow = if (candidateCount < maxSpanCount) 0f else 1f
                secondLayoutPassNeeded = candidateCount < maxSpanCount
                secondLayoutPassDone = false
            }
            AlwaysFillWidth -> {
                layoutMinWidth = 0
                layoutFlexGrow = 1f
                secondLayoutPassNeeded = false
            }
        }
    }

    private fun reevaluateCalculator() {
        if (!calculatorEnabled) {
            calcMatch = null
            calcFromPreedit = false
            return
        }
        val preedit = (clientPreedit + panelPreedit).trim()
        val fromPreedit = MathExpression.findTrailing(preedit)
        if (fromPreedit != null) {
            calcMatch = fromPreedit
            calcFromPreedit = true
            return
        }
        val before = service.currentInputConnection
            ?.getTextBeforeCursor(72, 0)
            ?.toString()
            .orEmpty()
        val fromField = MathExpression.findTrailing(before)
        calcMatch = fromField
        calcFromPreedit = false
    }

    private fun publishCandidates() {
        val calc = calcMatch
        val display: Array<CandidateWord>
        val total: Int
        if (calc != null) {
            val word = CandidateWord(label = "", text = "=${calc.result}", comment = "")
            display = arrayOf(word) + engineCandidates
            total = if (engineTotal < 0) engineTotal else engineTotal + 1
        } else {
            display = engineCandidates
            total = engineTotal
        }
        applyFillStyle(display.size)
        adapter.updateCandidates(display, total)
        if (display.isEmpty()) {
            refreshExpanded(0)
        }
        // Keep candidate bar open when only calculator suggestion is present.
        bar.notifySyntheticCandidatePresent(display.isNotEmpty())
    }

    /**
     * Apply the synthetic `=n` suggestion if present (candidate index 0).
     * Used by Space / CommitAction so they don't hit engine `select(0)` instead.
     */
    fun tryCommitCalculatorSuggestion(): Boolean {
        val match = calcMatch ?: return false
        if (match.result == "错误") return false
        applyCalculatorResult()
        return true
    }

    private fun applyCalculatorResult() {
        val match = calcMatch ?: return
        val result = match.result
        if (result == "错误") return
        service.lifecycleScope.launch {
            // 保留原式，在后面拼上 =结果（如 1+1 → 1+1=2）
            if (calcFromPreedit) {
                fcitx.runOnReady { reset() }
                service.commitText("${match.raw}=$result")
            } else {
                // Field already has the expression; if user typed trailing '=', avoid `1+1==2`.
                val before = service.currentInputConnection
                    ?.getTextBeforeCursor(1, 0)
                    ?.toString()
                if (before == "=" || before == "＝") {
                    service.commitText(result)
                } else {
                    service.commitText("=$result")
                }
            }
            calcMatch = null
            calcFromPreedit = false
            engineCandidates = emptyArray()
            engineTotal = -1
            publishCandidates()
        }
    }
}
