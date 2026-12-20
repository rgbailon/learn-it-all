package com.example.learnitall.playback

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.example.learnitall.R

/**
 * Remote-first seek bar for the player: D-pad Left/Right seeks, OK
 * play/pauses, touch works too. Yellow fill + knob, focus ring handled by
 * the knob outline (page 5).
 */
class SeekBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Current position, 0f..1f. */
    var progress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var focusedVisual: Boolean = false
        private set

    /** Called with the new absolute fraction when the user scrubs. */
    var onSeek: ((Float) -> Unit)? = null

    /** Called with a relative seek in seconds (D-pad Left/Right). */
    var onSeekBy: ((Float) -> Unit)? = null

    /** Called when OK is pressed while the bar has focus. */
    var onTogglePlay: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.progress_yellow)
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.progress_yellow)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        color = ContextCompat.getColor(context, R.color.focus_ring)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        val cy = h / 2f
        val trackH = 8f * density
        val radius = trackH / 2f

        canvas.drawRoundRect(0f, cy - trackH / 2f, w, cy + trackH / 2f, radius, radius, trackBgPaint)

        val fillX = (w * progress).coerceAtLeast(radius)
        canvas.drawRoundRect(0f, cy - trackH / 2f, fillX, cy + trackH / 2f, radius, radius, fillPaint)

        val knobR = 7f * density
        canvas.drawCircle(fillX, cy, knobR, knobPaint)
        if (isFocused) {
            canvas.drawCircle(fillX, cy, knobR + 3f * density, ringPaint)
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        focusedVisual = gainFocus
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            if (width > 0) onSeek?.invoke((event.x / width).coerceIn(0f, 1f))
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                onSeekBy?.invoke(-10f)
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                onSeekBy?.invoke(+10f)
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                onTogglePlay?.invoke()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
