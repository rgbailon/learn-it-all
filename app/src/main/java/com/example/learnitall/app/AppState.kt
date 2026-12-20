package com.example.learnitall.app

import android.content.Context
import com.example.learnitall.data.ContentRepository
import com.example.learnitall.data.PlaybackCache
import com.example.learnitall.data.ProfileStore
import com.example.learnitall.data.ProgressStore
import com.example.learnitall.data.SettingsStore

/**
 * Process-wide singletons, initialised once from [com.example.learnitall.MainActivity].
 * ContentRepository must be loaded before the profile and progress stores.
 */
object AppState {

    lateinit var profiles: ProfileStore
        private set
    lateinit var progress: ProgressStore
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var playbackCache: PlaybackCache
        private set

    fun init(context: Context) {
        if (this::profiles.isInitialized) return
        val app = context.applicationContext
        ContentRepository.load(app)
        profiles = ProfileStore(app)
        progress = ProgressStore(app)
        settings = SettingsStore(app)
        playbackCache = PlaybackCache(app)
    }

    val isInitialized: Boolean get() = this::profiles.isInitialized
}
