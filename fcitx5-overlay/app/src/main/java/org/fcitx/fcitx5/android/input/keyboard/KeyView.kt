/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.FloatRange
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PunctuationPosition
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Border
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Variant
import org.fcitx.fcitx5.android.utils.styledFloat
import org.fcitx.fcitx5.android.utils.unset
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.parentId
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.existingOrNewId
import splitties.views.imageResource
import splitties.views.padding
import kotlin.math.min
import kotlin.math.roundToInt

abstract class KeyView(ctx: Context, val theme: Theme, val def: KeyDef.Appearance) :
    CustomGestureView(ctx) {

    val bordered: Boolean
    val borderStroke: Boolean
    val rippled: Boolean
    val radius: Float
    val hMargin: Int
    val vMargin: Int

    init {
        val prefs = ThemeManager.prefs
        bordered = prefs.keyBorder.getValue()
        borderStroke = prefs.keyBorderStroke.getValue()
        rippled = prefs.keyRippleEffect.getValue()
        radius = dp(prefs.keyRadius.getValue().toFloat())
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val hMarginPref =
            if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin
        val vMarginPref =
            if (landscape) prefs.keyVerticalMarginLandscape else prefs.keyVerticalMargin
        hMargin = if (def.margin) dp(hMarginPref.getValue()) else 0
        vMargin = if (def.margin) dp(vMarginPref.getValue()) else 0
    }

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    private var boundsValid = false
    val bounds: Rect
        get() = cachedBounds.also {
            if (!boundsValid) updateBounds()
        }

    /**
     * KeyView content left margin, in percentage of parent width
     */
    @FloatRange(0.0, 1.0)
    var layoutMarginLeft = 0f

    /**
     * KeyView content right margin, in percentage of parent width
     */
    @FloatRange(0.0, 1.0)
    var layoutMarginRight = 0f

    /**
     * [KeyView] contains 2 parts: `TouchEventView` and `AppearanceView`.
     *
     * `TouchEventView` is the outer [CustomGestureView] that handles touch events.
     *
     * `AppearanceView` in the inner [ConstraintLayout], it can be smaller than its parent,
     * and holds the [bounds] for popup.
     */
    protected val appearanceView = constraintLayout {
        // sync any state from parent
        isDuplicateParentStateEnabled = true
    }

    /** Current fill color; Return/Accent keys may swap gray ↔ blue at runtime. */
    @ColorInt
    private var fillColor: Int = when (def.variant) {
        Variant.Normal, Variant.AltForeground -> theme.keyBackgroundColor
        Variant.Alternative -> theme.altKeyBackgroundColor
        Variant.Accent -> theme.accentKeyBackgroundColor
    }

    init {
        // trigger setEnabled(true)
        isEnabled = true
        isClickable = true
        isHapticFeedbackEnabled = false
        if (def.viewId > 0) {
            id = def.viewId
        }
        // key border
        if ((bordered && def.border != Border.Off) || def.border == Border.On) {
            applyFillBackground(fillColor)
            // foreground: press highlight or ripple
            setupPressHighlight()
        } else {
            // normal press highlight for keys without special background
            // special background is handled in `onSizeChanged()`
            if (def.border != Border.Special) {
                setupPressHighlight()
            }
        }
        add(appearanceView, lParams(matchParent, matchParent))
    }

    /** Rebuild key fill (used by 发送：empty=gray, content=blue). */
    fun setKeyBackgroundColor(@ColorInt color: Int) {
        if (fillColor == color) return
        fillColor = color
        if ((bordered && def.border != Border.Off) || def.border == Border.On) {
            applyFillBackground(color)
            return
        }
        if (def.viewId == R.id.button_return && width > 0 && height > 0) {
            applyReturnOvalBackground(width, height, color)
        }
    }

    private fun applyFillBackground(@ColorInt color: Int) {
        val borderOrShadowWidth = dp(1)
        appearanceView.background = if (borderStroke) borderedKeyBackgroundDrawable(
            color, theme.keyShadowColor,
            radius, borderOrShadowWidth, hMargin, vMargin
        ) else shadowedKeyBackgroundDrawable(
            color, theme.keyShadowColor,
            radius, borderOrShadowWidth, hMargin, vMargin
        )
    }

    private fun applyReturnOvalBackground(w: Int, h: Int, @ColorInt color: Int) {
        val drawableSize = min(min(w, h), dp(35))
        val hInset = (w - drawableSize) / 2
        val vInset = (h - drawableSize) / 2
        appearanceView.background = insetOvalDrawable(hInset, vInset, color)
        appearanceView.padding = 0
        setupPressHighlight(
            insetOvalDrawable(
                hInset, vInset, if (rippled) Color.WHITE else theme.keyPressHighlightColor
            )
        )
    }

    private fun setupPressHighlight(mask: Drawable? = null) {
        appearanceView.foreground = if (rippled) {
            RippleDrawable(
                ColorStateList.valueOf(theme.keyPressHighlightColor), null,
                // ripple should be masked with an opaque color
                mask ?: highlightMaskDrawable(Color.WHITE)
            )
        } else if (bordered && borderStroke) {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    borderedKeyBackgroundDrawable(
                        Color.TRANSPARENT, theme.keyShadowColor,
                        radius, dp(2), hMargin, vMargin
                    )
                )
            }
        } else {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    // use mask drawable as highlight directly
                    mask ?: highlightMaskDrawable(theme.keyPressHighlightColor)
                )
            }
        }
    }

    private fun highlightMaskDrawable(@ColorInt color: Int): Drawable {
        return if (bordered) insetRadiusDrawable(hMargin, vMargin, radius, color)
        else InsetDrawable(ColorDrawable(color), hMargin, vMargin, hMargin, vMargin)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        appearanceView.alpha = if (enabled) 1f else styledFloat(android.R.attr.disabledAlpha)
    }

    fun updateBounds() {
        val (x, y) = cachedLocation.also { appearanceView.getLocationInWindow(it) }
        cachedBounds.set(x, y, x + appearanceView.width, y + appearanceView.height)
        boundsValid = true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        boundsValid = false
        if (layoutMarginLeft != 0f || layoutMarginRight != 0f) {
            val w = right - left
            val h = bottom - top
            val layoutWidth = (w * (1f - layoutMarginLeft - layoutMarginRight)).roundToInt()
            appearanceView.updateLayoutParams<LayoutParams> {
                leftMargin = (w * layoutMarginLeft).roundToInt()
                rightMargin = (w * layoutMarginRight).roundToInt()
            }
            // sets `measuredWidth` and `measuredHeight` of `AppearanceView`
            // https://developer.android.com/guide/topics/ui/how-android-draws#measure
            appearanceView.measure(
                MeasureSpec.makeMeasureSpec(layoutWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
            )
        }
        super.onLayout(changed, left, top, right, bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (bordered) return
        when (def.viewId) {
            R.id.button_space -> {
                val bkgRadius = dp(3f)
                val minHeight = dp(26)
                val hInset = dp(10)
                val vInset = if (h < minHeight) 0 else min((h - minHeight) / 2, dp(16))
                appearanceView.background = insetRadiusDrawable(
                    hInset, vInset, bkgRadius, theme.spaceBarColor
                )
                // InsetDrawable sets padding to container view; remove padding to prevent text from bing clipped
                appearanceView.padding = 0
                // apply press highlight for background area
                setupPressHighlight(
                    insetRadiusDrawable(
                        hInset, vInset, bkgRadius,
                        if (rippled) Color.WHITE else theme.keyPressHighlightColor
                    )
                )
            }
            R.id.button_return -> {
                applyReturnOvalBackground(w, h, fillColor)
            }
        }
    }
}

@SuppressLint("ViewConstructor")
open class TextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Text) :
    KeyView(ctx, theme, def) {
    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        text = def.displayText
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, def.textSize)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        // keep original typeface, apply textStyle only
        setTypeface(typeface, def.textStyle)
        setTextColor(
            when (def.variant) {
                Variant.Normal -> theme.keyTextColor
                Variant.AltForeground, Variant.Alternative -> theme.altKeyTextColor
                Variant.Accent -> theme.accentKeyTextColor
            }
        )
    }

    init {
        appearanceView.apply {
            add(mainText, lParams(wrapContent, wrapContent) {
                centerInParent()
            })
        }
    }

    /** 发送键：无内容淡灰，有内容跟主题 accent（Soft Glass = 微信感蓝）. */
    fun setSendActive(active: Boolean) {
        if (active) {
            setKeyBackgroundColor(theme.accentKeyBackgroundColor)
            mainText.setTextColor(theme.accentKeyTextColor)
        } else {
            setKeyBackgroundColor(theme.sendIdleBackgroundColor())
            mainText.setTextColor(theme.sendIdleForegroundColor())
        }
    }
}

@SuppressLint("ViewConstructor")
class AltTextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.AltText) :
    TextKeyView(ctx, theme, def) {
    /** When set, ignore punctuation-position prefs (九键：字母居中、数字右上角标). */
    private var lockedCornerHint: CornerHint = CornerHint.None

    private enum class CornerHint { None, TopRight, TopLeft }

    val altText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        // TODO hardcoded alt text size
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.666667f)
        setTypeface(typeface, Typeface.BOLD)
        text = def.altText
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        setTextColor(
            when (def.variant) {
                Variant.Normal, Variant.AltForeground, Variant.Alternative -> theme.altKeyTextColor
                Variant.Accent -> theme.accentKeyTextColor
            }
        )
    }

    init {
        appearanceView.apply {
            add(altText, lParams(wrapContent, wrapContent))
        }
        applyLayout(resources.configuration.orientation)
    }

    /** 九键：ABC/分词居中，数字右上角标. */
    fun forceTopRightAltText() {
        lockedCornerHint = CornerHint.TopRight
        applyTopRightAltTextPosition()
    }

    /** 26 键：字母居中，数字/符号在上方. */
    fun forceTopLeftAltText() {
        lockedCornerHint = CornerHint.TopLeft
        applyTopAboveAltTextPosition()
    }

    /**
     * 键面背景本身有 hMargin/vMargin 内缩；给内容再加一点 padding，
     * 避免字母/角标画到圆角框外面.
     */
    private fun insetContentInsideKeyBox() {
        val padH = hMargin + dp(4)
        val padV = vMargin + dp(4)
        appearanceView.setPadding(padH, padV, padH, padV)
        // clip children to rounded key area (padding box)
        appearanceView.clipToPadding = true
        appearanceView.clipChildren = true
    }

    private fun centerMainLabel() {
        insetContentInsideKeyBox()
        mainText.gravity = android.view.Gravity.CENTER
        mainText.textAlignment = View.TEXT_ALIGNMENT_CENTER
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = ConstraintLayout.LayoutParams.WRAP_CONTENT
            height = ConstraintLayout.LayoutParams.WRAP_CONTENT
            topMargin = 0
            bottomMargin = 0
            leftMargin = 0
            rightMargin = 0
            bottomToTop = unset
            topToTop = parentId
            bottomToBottom = parentId
            leftToLeft = parentId
            rightToRight = parentId
        }
    }

    /** 26 键：字母居中；数字/符号贴顶部居中（落在键框内）. */
    private fun applyTopAboveAltTextPosition() {
        centerMainLabel()
        altText.visibility = View.VISIBLE
        altText.gravity = android.view.Gravity.CENTER
        altText.textAlignment = View.TEXT_ALIGNMENT_CENTER
        altText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = ConstraintLayout.LayoutParams.WRAP_CONTENT
            height = ConstraintLayout.LayoutParams.WRAP_CONTENT
            bottomToBottom = unset; bottomMargin = 0
            leftMargin = 0; rightMargin = 0
            topToTop = parentId; topMargin = 0
            leftToLeft = parentId
            rightToRight = parentId
        }
        altText.bringToFront()
        altText.elevation = dp(2).toFloat()
    }

    /** 九键：主文字居中；数字右上角标（落在键框内）. */
    private fun applyTopRightAltTextPosition() {
        centerMainLabel()
        altText.visibility = View.VISIBLE
        altText.gravity = android.view.Gravity.CENTER
        altText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = ConstraintLayout.LayoutParams.WRAP_CONTENT
            height = ConstraintLayout.LayoutParams.WRAP_CONTENT
            bottomToBottom = unset; bottomMargin = 0
            leftToLeft = unset; leftMargin = 0
            topToTop = parentId; topMargin = 0
            rightToRight = parentId; rightMargin = 0
        }
        altText.bringToFront()
        altText.elevation = dp(2).toFloat()
    }

    private fun applyBottomAltTextPosition() {
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            bottomToBottom = unset
            // set
            topToTop = parentId; topMargin = vMargin
            bottomToTop = altText.existingOrNewId
        }
        altText.visibility = View.VISIBLE
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topToTop = unset; topMargin = 0
            rightMargin = 0
            // set
            leftToLeft = parentId
            rightToRight = parentId
            bottomToBottom = parentId; bottomMargin = vMargin + dp(2)
        }
    }

    private fun applyNoAltTextPosition() {
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topMargin = 0
            bottomToTop = unset
            // set
            topToTop = parentId
            bottomToBottom = parentId
        }
        altText.visibility = View.GONE
    }

    private fun applyLayout(orientation: Int) {
        when (lockedCornerHint) {
            CornerHint.TopRight -> {
                applyTopRightAltTextPosition()
                return
            }
            CornerHint.TopLeft -> {
                applyTopAboveAltTextPosition()
                return
            }
            CornerHint.None -> Unit
        }
        when (ThemeManager.prefs.punctuationPosition.getValue()) {
            PunctuationPosition.Bottom -> when (orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> applyTopRightAltTextPosition()
                else -> applyBottomAltTextPosition()
            }
            PunctuationPosition.TopRight -> applyTopRightAltTextPosition()
            PunctuationPosition.None -> applyNoAltTextPosition()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (lockedCornerHint != CornerHint.None) {
            applyLayout(newConfig.orientation)
            return
        }
        if (ThemeManager.prefs.punctuationPosition.getValue() == PunctuationPosition.TopRight) {
            return
        }
        applyLayout(newConfig.orientation)
    }
}

@SuppressLint("ViewConstructor")
class ImageKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Image) :
    KeyView(ctx, theme, def) {
    val img = imageView { configure(theme, def.src, def.variant) }

    init {
        appearanceView.apply {
            add(img, lParams(wrapContent, wrapContent) {
                centerInParent()
            })
        }
    }

    /** 数字/符号回车：无内容淡灰，有内容 accent. */
    fun setSendActive(active: Boolean) {
        if (active) {
            setKeyBackgroundColor(theme.accentKeyBackgroundColor)
            img.imageTintList = ColorStateList.valueOf(theme.accentKeyTextColor)
        } else {
            setKeyBackgroundColor(theme.sendIdleBackgroundColor())
            img.imageTintList = ColorStateList.valueOf(theme.sendIdleForegroundColor())
        }
    }
}

/** Soft Glass 发送空态用略深淡灰；其它主题回落 alt. */
private fun Theme.sendIdleBackgroundColor(): Int = when {
    name.startsWith("SoftGlass") && !isDark -> 0xffCDD5E2.toInt()
    name.startsWith("SoftGlass") && isDark -> 0xff4A5568.toInt()
    else -> altKeyBackgroundColor
}

private fun Theme.sendIdleForegroundColor(): Int = when {
    name.startsWith("SoftGlass") && !isDark -> 0xff6B7280.toInt()
    name.startsWith("SoftGlass") && isDark -> 0xffE5E7EB.toInt()
    else -> altKeyTextColor
}

private fun ImageView.configure(theme: Theme, @DrawableRes src: Int, variant: Variant) = apply {
    isClickable = false
    isFocusable = false
    imageTintList = ColorStateList.valueOf(
        when (variant) {
            Variant.Normal -> theme.keyTextColor
            Variant.AltForeground, Variant.Alternative -> theme.altKeyTextColor
            Variant.Accent -> theme.accentKeyTextColor
        }
    )
    imageResource = src
}

@SuppressLint("ViewConstructor")
class ImageTextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.ImageText) :
    TextKeyView(ctx, theme, def) {
    val img = imageView {
        configure(theme, def.src, def.variant)
    }

    init {
        appearanceView.apply {
            add(img, lParams(dp(13), dp(13)))
        }
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            centerHorizontally()
            bottomToBottom = parentId
            bottomMargin = vMargin + dp(4)
            topToTop = unset
        }
        img.updateLayoutParams<ConstraintLayout.LayoutParams> {
            centerHorizontally()
            topToTop = parentId
        }
        updateMargins(resources.configuration.orientation)
    }

    private fun updateMargins(orientation: Int) {
        when (orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> {
                mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    bottomMargin = vMargin + dp(2)
                }
                img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    topMargin = vMargin + dp(4)
                }
            }
            else -> {
                mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    bottomMargin = vMargin + dp(4)
                }
                img.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    topMargin = vMargin + dp(8)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        updateMargins(newConfig.orientation)
    }
}
