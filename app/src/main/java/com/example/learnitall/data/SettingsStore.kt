package com.example.learnitall.data

import android.content.Context

/**
 * App settings (mockup page 5/6): yt-dlp resolver address, autoplay,
 * captions default, bedtime mode and the kids content filter.
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("wondershelf_settings", Context.MODE_PRIVATE)

    /**
     * Base URL of the bundled yt-dlp resolver server. Blank = demo mode.
     * Defaults to the Android emulator's host loopback so yt-dlp course
     * resolution works out of the box; set your computer's LAN IP on a
     * real device (Settings -> Resolver).
     */
    var resolverUrl: String
        get() = prefs.getString(KEY_RESOLVER, "http://10.0.2.2:8765") ?: ""
        set(value) = prefs.edit().putString(KEY_RESOLVER, value.trim()).apply()

    /** Autoplay next chapter like turning a page (default ON, page 5). */
    var autoplay: Boolean
        get() = prefs.getBoolean(KEY_AUTOPLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTOPLAY, value).apply()

    /** Captions default ON for learning videos (page 6 accessibility). */
    var captions: Boolean
        get() = prefs.getBoolean(KEY_CAPTIONS, true)
        set(value) = prefs.edit().putBoolean(KEY_CAPTIONS, value).apply()

    /** Bedtime mode dims shelf colours (page 5). */
    var bedtime: Boolean
        get() = prefs.getBoolean(KEY_BEDTIME, false)
        set(value) = prefs.edit().putBoolean(KEY_BEDTIME, value).apply()

    /** Kids profiles (2-11) hide teen/adult shelves by default (page 3). */
    var kidsFilter: Boolean
        get() = prefs.getBoolean(KEY_KIDS_FILTER, true)
        set(value) = prefs.edit().putBoolean(KEY_KIDS_FILTER, value).apply()

    companion object {
        private const val KEY_RESOLVER = "resolver"
        private const val KEY_AUTOPLAY = "autoplay"
        private const val KEY_CAPTIONS = "captions"
        private const val KEY_BEDTIME = "bedtime"
        private const val KEY_KIDS_FILTER = "kids_filter"
    }
}
