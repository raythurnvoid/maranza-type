// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.dpToPx
import helium314.keyboard.latin.utils.keyboardCornerRadiusPx
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The recording screen of [OnlyWhispersInput], in the colors of the keyboard. It lies over the strip and the keys and
 * has their size, so the height of the keyboard stays the same.
 */
class DictationScreen(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    /** Without an action it is visible and cannot be pressed. */
    class Action(val label: Int, val run: (() -> Unit)?)

    private val colors = Settings.getValues().mColors
    private lateinit var cancel: Button
    private lateinit var time: TextView
    private lateinit var row: View
    private lateinit var chip: View
    private lateinit var computer: TextView
    private lateinit var edit: TextView
    private lateinit var other: TextView
    private lateinit var status: TextView
    private lateinit var more: TextView
    private lateinit var wave: DictationWave
    private lateinit var main: Button

    private var level: (() -> Float)? = null
    private var since = 0L
    private val tick = object : Runnable {
        override fun run() {
            val level = level ?: return
            wave.add(level())
            val seconds = (SystemClock.elapsedRealtime() - since) / 1000
            val text = "%d:%02d".format(seconds / 60, seconds % 60)
            if (time.text.toString() != text) time.text = text
            postDelayed(this, TICK_MS)
        }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        cancel = findViewById(R.id.dictation_cancel)
        time = findViewById(R.id.dictation_time)
        row = findViewById(R.id.dictation_row)
        chip = findViewById(R.id.dictation_chip)
        computer = findViewById(R.id.dictation_computer)
        edit = findViewById(R.id.dictation_edit)
        other = findViewById(R.id.dictation_other)
        status = findViewById(R.id.dictation_status)
        more = findViewById(R.id.dictation_more)
        wave = findViewById(R.id.dictation_wave)
        main = findViewById(R.id.dictation_main)

        val text = colors.get(ColorType.KEY_TEXT)
        val accent = colors.get(ColorType.ACTION_KEY_BACKGROUND)
        val key = colors.get(ColorType.KEY_BACKGROUND)
        // the keys below must not shine through
        setBackgroundColor(ColorUtils.setAlphaComponent(colors.get(ColorType.MAIN_BACKGROUND), 0xFF))
        listOf(cancel, time, computer, other, status, more).forEach { it.setTextColor(text) }
        edit.setTextColor(accent)
        findViewById<View>(R.id.dictation_cornice).background.mutate().setTint(ColorUtils.setAlphaComponent(text, 0x55))
        val cross = InsetDrawable(ContextCompat.getDrawable(context, R.drawable.ic_close)?.mutate()?.apply { setTint(accent) },
            7.dpToPx(resources))
        val disc = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(key)
        }
        cancel.setCompoundDrawablesRelative(null, null, sized(LayerDrawable(arrayOf(disc, cross)), 30), null)
        time.setCompoundDrawablesRelative(sized(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(RECORDING_RED)
        }, 10), null, null, null)
        chip.background = button(key)
        other.background = button(key)
        main.background = button(accent)
        main.setTextColor(colors.get(ColorType.ACTION_KEY_ICON))
        main.stateListAnimator = null
        wave.setColors(accent, ColorUtils.setAlphaComponent(text, 0x55))
    }

    private fun sized(drawable: Drawable, dp: Int) = drawable.apply { setBounds(0, 0, dp.dpToPx(resources), dp.dpToPx(resources)) }

    private fun button(color: Int): Drawable {
        val shape = GradientDrawable().apply {
            cornerRadius = keyboardCornerRadiusPx(resources)
            setColor(color)
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(colors.get(ColorType.KEY_TEXT), 0x44)), shape, null)
    }

    /**
     * [computer] can have an Edit button. [other] is next to it, but only when both fit. [level] is the sound while the
     * microphone is open, which is [since] then. The bars show [writing] with a light that moves over them, and
     * [hasWave] is false for a message.
     */
    fun show(
        status: String, more: String = "", cancel: Action, main: Action? = null, other: Action? = null,
        computer: String? = null, onEdit: (() -> Unit)? = null,
        hasWave: Boolean = false, writing: Boolean = false, since: Long = 0, level: (() -> Float)? = null
    ) {
        this.status.text = status
        this.more.text = more
        this.more.isVisible = more.isNotEmpty()
        this.cancel.setText(cancel.label)
        click(this.cancel, cancel.run)
        this.main.isInvisible = main == null
        if (main != null) {
            this.main.setText(main.label)
            this.main.alpha = if (main.run == null) 0.35f else 1f
            click(this.main, main.run)
        }
        chip.isVisible = computer != null || onEdit != null
        edit.isVisible = onEdit != null
        this.computer.text = computer
        this.computer.requestLayout() // its fixed width would keep the size of the text before
        chip.contentDescription = if (onEdit == null) computer else context.getString(R.string.maranza_edit_computer, computer.orEmpty())
        click(chip, onEdit)
        this.other.isVisible = other != null
        if (other != null) this.other.setText(other.label)
        click(this.other, other?.run)

        wave.isInvisible = !hasWave
        wave.isWriting = writing
        time.isInvisible = level == null
        val opens = level != null && this.level == null
        this.level = level
        if (hasWave && !writing && level == null) wave.clear()
        this.since = since
        if (opens) {
            removeCallbacks(tick)
            tick.run()
        }
        setVisible(true)
        keepScreenOn = hasWave // the user speaks and does not touch the screen
    }

    fun hide() {
        level = null
        setVisible(false)
    }

    private fun setVisible(visible: Boolean) {
        isVisible = visible
        // a screen reader must not find the keys behind it
        (parent as ViewGroup).getChildAt(0).importantForAccessibility =
            if (visible) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private fun click(view: View, action: (() -> Unit)?) {
        view.setOnClickListener {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS)
            action?.invoke()
        }
        view.isEnabled = action != null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Only the strip and the keys decide the height. The parent then measures this view again with that height.
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY)
            return setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0)
        // A low keyboard, as in landscape, has no row for the computer. It goes between Cancel and the time.
        val isLow = MeasureSpec.getSize(heightMeasureSpec) - paddingBottom < LOW_DP.dpToPx(resources)
        // A small floating keyboard has no place for the time either.
        val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val isSmall = isLow && width < SMALL_DP.dpToPx(resources)
        time.alpha = if (isSmall) 0f else 1f
        if (isSmall) cancel.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        (row.layoutParams as LayoutParams).run {
            topMargin = if (isLow) -HEADER_DP.dpToPx(resources) else 6.dpToPx(resources)
            bottomMargin = if (isLow) (HEADER_DP - CHIP_DP).dpToPx(resources) else 0
            marginEnd = if (isSmall) min(cancel.measuredWidth, width - CHIP_MIN_DP.dpToPx(resources))
                else (if (isLow) 112 else 16).dpToPx(resources)
            marginStart = if (isSmall) 0 else marginEnd
            gravity = if (isSmall) Gravity.END else Gravity.CENTER_HORIZONTAL
            resolveLayoutDirection(this@DictationScreen.layoutDirection)
            // Edit stays when there is no room for both
            val gap = if (chip.isVisible) 8.dpToPx(resources) else 0
            listOf(chip, other).forEach { it.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED) }
            val fits = !chip.isVisible || chip.measuredWidth + gap + other.measuredWidth <= width - marginStart - marginEnd
            (other.layoutParams as LayoutParams).let {
                it.width = if (fits) LayoutParams.WRAP_CONTENT else 0
                it.marginStart = if (fits) gap else 0
                it.resolveLayoutDirection(this@DictationScreen.layoutDirection)
            }
        }
        // Leave a full line for the warning even on the smallest floating keyboard.
        val compact = MeasureSpec.getSize(heightMeasureSpec) - paddingBottom < 150.dpToPx(resources)
        (status.layoutParams as LayoutParams).topMargin = if (compact) 0 else 6.dpToPx(resources)
        (main.layoutParams as LayoutParams).bottomMargin = if (compact) 0 else 10.dpToPx(resources)
        main.layoutParams.height = (if (isLow) 44 else 56).dpToPx(resources)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private companion object {
        const val TICK_MS = 50L
        const val HEADER_DP = 48
        const val CHIP_DP = 40
        const val CHIP_MIN_DP = 110
        const val LOW_DP = 240
        const val SMALL_DP = 360
        val RECORDING_RED = Color.rgb(0xE5, 0x48, 0x4D)
    }
}

/** The sound of the last seconds, like in Only Whispers: one bar for each 50 ms, the newest one at the right. */
class DictationWave(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var accent = 0
    private var rest = 0
    /** The newest one is first. Enough for a turned phone. */
    private val levels = FloatArray(300)

    /** The bars stay and a light goes over them. */
    var isWriting = false
        set(value) {
            field = value
            invalidate()
        }

    fun setColors(accent: Int, rest: Int) {
        this.accent = accent
        this.rest = rest
    }

    fun add(level: Float) {
        levels.copyInto(levels, 1, 0, levels.size - 1)
        levels[0] = level
        invalidate()
    }

    fun clear() {
        levels.fill(0f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bar = 4 * dp
        val count = ((width + 3 * dp) / (7 * dp)).toInt().coerceAtMost(levels.size)
        val light = SystemClock.uptimeMillis() % LIGHT_MS / LIGHT_MS.toFloat() * (count + 20) - 10
        for (i in 0 until count) {
            val right = width - i * 7 * dp
            val half = max(bar, levels[i] * height * 0.9f) / 2
            paint.color = when {
                isWriting -> ColorUtils.blendARGB(rest, accent, max(0f, 1 - abs(count - i - light) / 9))
                levels[i] == 0f -> rest
                else -> accent
            }
            // the older, the paler
            if (!isWriting) paint.alpha = (paint.alpha * max(0.25f, 1 - i / 60f)).toInt()
            canvas.drawRoundRect(right - bar, height / 2f - half, right, height / 2f + half, bar / 2, bar / 2, paint)
        }
        // Android 6 and 7 cannot say if animations are off
        if (isWriting && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()))
            postInvalidateOnAnimation()
    }

    private companion object {
        const val LIGHT_MS = 1_300L
    }
}
