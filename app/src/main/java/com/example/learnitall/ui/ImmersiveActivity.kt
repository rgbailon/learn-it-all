package com.example.learnitall.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity

/**
 * Edge-to-edge full-screen host for every WonderShelf screen.
 *
 * Status and navigation bars are hidden in sticky immersive mode so the app
 * and video use the whole display. Swiping from an edge reveals the system
 * bars transiently; content is inset while they are visible so nothing sits
 * underneath them. Back goes through [onBackPressedDispatcher] so the phone
 * back button / predictive-back gesture works on Android 13+.
 */
open class ImmersiveActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBars.enterImmersive(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SystemBars.hide(this)
    }

    /** Inset the whole content view so app chrome clears the system bars. */
    protected fun applyContentInsets() {
        SystemBars.pad(findViewById(android.R.id.content))
    }
}

/** Shared immersive-mode + window-inset helpers. */
object SystemBars {

    private val BAR_TYPES = WindowInsetsCompat.Type.systemBars() or
        WindowInsetsCompat.Type.displayCutout() or
        WindowInsetsCompat.Type.ime()

    fun enterImmersive(activity: Activity) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        hide(activity)
    }

    fun hide(activity: Activity) {
        val controller = WindowCompat.getInsetsController(
            activity.window,
            activity.window.decorView,
        )
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** Pad [view] with system-bar insets while keeping its existing padding. */
    fun pad(view: View) {
        val left = view.paddingLeft
        val top = view.paddingTop
        val right = view.paddingRight
        val bottom = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(BAR_TYPES)
            v.setPadding(
                left + bars.left,
                top + bars.top,
                right + bars.right,
                bottom + bars.bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    /** Add system-bar insets to [view]'s margins while keeping existing margins. */
    fun margin(view: View) {
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val left = params.leftMargin
        val top = params.topMargin
        val right = params.rightMargin
        val bottom = params.bottomMargin
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(BAR_TYPES)
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.setMargins(
                    left + bars.left,
                    top + bars.top,
                    right + bars.right,
                    bottom + bars.bottom,
                )
                v.layoutParams = lp
            }
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
