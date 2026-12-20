package com.example.learnitall.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.View
import androidx.core.content.ContextCompat
import com.example.learnitall.R

/**
 * WonderShelf focus language (mockup page 2/6):
 *   - yellow focus ring #FFC93C at 3.5dp
 *   - focused card scales 1.12x and lifts 6dp off the shelf with a shadow
 *   - reduced motion is respected (instant apply, no animation)
 *   - colour is never the only signal: ring + lift carry the state
 */
object FocusFx {

    private const val SCALE = 1.12f
    private const val ANIM_MS = 130L

    fun reducedMotion(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    }.getOrDefault(false)

    /**
     * Attach the focus ring + lift behaviour to a view. The ring is drawn as
     * the view's *foreground*, so any existing background (paper card, row,
     * door…) is preserved.
     *
     * @param onFocusChanged optional extra hook (e.g. fill a chapter number)
     */
    fun bind(
        view: View,
        radiusDp: Float,
        lift: Boolean = true,
        onFocusChanged: ((Boolean) -> Unit)? = null,
    ) {
        val res = view.resources
        val density = res.displayMetrics.density
        val ringWidth = res.getDimensionPixelSize(R.dimen.focus_ring_width).coerceAtLeast(1)
        val ringColor = ContextCompat.getColor(view.context, R.color.focus_ring)
        val liftPx = res.getDimensionPixelSize(R.dimen.focus_lift).toFloat()

        val ring = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(Color.TRANSPARENT)
            setStroke(ringWidth, Color.TRANSPARENT)
        }
        view.foreground = ring

        view.onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
            (v.foreground as? GradientDrawable)?.setStroke(
                ringWidth,
                if (hasFocus) ringColor else Color.TRANSPARENT
            )
            val targetScale = if (hasFocus && lift) SCALE else 1f
            val targetY = if (hasFocus && lift) -liftPx else 0f
            if (reducedMotion(v.context)) {
                v.scaleX = targetScale
                v.scaleY = targetScale
                v.translationY = targetY
                v.elevation = if (hasFocus && lift) 10f * density else 0f
            } else {
                v.animate()
                    .scaleX(targetScale)
                    .scaleY(targetScale)
                    .translationY(targetY)
                    .setDuration(ANIM_MS)
                    .start()
                v.elevation = if (hasFocus && lift) 10f * density else 0f
            }
            onFocusChanged?.invoke(hasFocus)
        }
    }

    /** Apply / clear the ring without animating (used on re-binds). */
    fun setRing(view: View, focused: Boolean) {
        val ring = view.foreground as? GradientDrawable ?: return
        val color = ContextCompat.getColor(view.context, R.color.focus_ring)
        val width = view.resources.getDimensionPixelSize(R.dimen.focus_ring_width)
        ring.setStroke(width, if (focused) color else Color.TRANSPARENT)
    }
}
