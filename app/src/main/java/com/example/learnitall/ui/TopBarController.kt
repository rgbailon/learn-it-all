package com.example.learnitall.ui

import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.example.learnitall.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared top bar (mockup pages 2-4): logo · Home / Library / Age Shelves /
 * My Shelf / Search · live clock · profile avatar.
 *
 * The active tab shows the yellow underline; every tab is D-pad focusable.
 */
class TopBarController(
    root: View,
    private val active: Tab?,
    lifecycleOwner: LifecycleOwner,
    private val onTab: (Tab) -> Unit,
) {

    enum class Tab { HOME, LIBRARY, AGE_SHELVES, MY_SHELF, SEARCH }

    private val clock: TextView = root.findViewById(R.id.clock)
    private val avatarLetter: TextView = root.findViewById(R.id.profile_letter)
    private val tabs: List<Pair<Tab, View>> = listOf(
        Tab.HOME to root.findViewById(R.id.tab_home),
        Tab.LIBRARY to root.findViewById(R.id.tab_library),
        Tab.AGE_SHELVES to root.findViewById(R.id.tab_age_shelves),
        Tab.MY_SHELF to root.findViewById(R.id.tab_my_shelf),
        Tab.SEARCH to root.findViewById(R.id.tab_search),
    )
    private val underlines: Map<Tab, View> = mapOf(
        Tab.HOME to root.findViewById(R.id.tab_home_underline),
        Tab.LIBRARY to root.findViewById(R.id.tab_library_underline),
        Tab.AGE_SHELVES to root.findViewById(R.id.tab_age_shelves_underline),
        Tab.MY_SHELF to root.findViewById(R.id.tab_my_shelf_underline),
        Tab.SEARCH to root.findViewById(R.id.tab_search_underline),
    )

    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val tick = object : Runnable {
        override fun run() {
            clock.text = timeFormat.format(Date())
            clock.postDelayed(this, 30_000)
        }
    }

    init {
        tabs.forEach { (tab, view) ->
            FocusFx.bind(view, radiusDp = 8f, lift = false)
            view.setOnClickListener { onTab(tab) }
        }
        setActive(active)

        // Phone landscape is narrower than a TV: the Search tab already
        // covers search, so drop the duplicate search pill to fit the bar.
        val compact = root.resources.configuration.screenWidthDp < 900
        val searchPill = root.findViewById<View>(R.id.search_pill)
        if (compact) {
            searchPill.visibility = View.GONE
        } else {
            searchPill.setOnClickListener { onTab(Tab.SEARCH) }
            FocusFx.bind(searchPill, radiusDp = 18f, lift = false)
        }
        root.findViewById<View>(R.id.profile_avatar).setOnClickListener { onTab(Tab.AGE_SHELVES) }
        FocusFx.bind(root.findViewById(R.id.profile_avatar), radiusDp = 19f, lift = false)

        lifecycleOwner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    clock.removeCallbacks(tick)
                    clock.post(tick)
                    refreshAvatar()
                }
                Lifecycle.Event.ON_STOP -> clock.removeCallbacks(tick)
                else -> Unit
            }
        })
    }

    fun setActive(tab: Tab?) {
        underlines.forEach { (t, underline) ->
            underline.visibility = if (t == tab) View.VISIBLE else View.GONE
        }
    }

    fun refreshAvatar() {
        try {
            val profile = com.example.learnitall.app.AppState.profiles.active()
            avatarLetter.text = profile.letter
        } catch (_: Exception) {
            avatarLetter.text = "S"
        }
    }
}
