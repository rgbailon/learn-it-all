package com.example.learnitall

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import com.example.learnitall.app.AppState
import com.example.learnitall.ui.AgePickerFragment
import com.example.learnitall.ui.ImmersiveActivity
import com.example.learnitall.ui.SearchActivity
import com.example.learnitall.ui.SettingsActivity
import com.example.learnitall.ui.TopBarController
import com.example.learnitall.ui.wall.WallFragment
import java.util.concurrent.Executors

/**
 * WonderShelf home activity: shared top bar (Home / Library / Age Shelves /
 * My Shelf / Search + clock + profile) over the active screen. BACK returns
 * to Home, MENU opens Settings (mockup page 6 D-PAD FLOW).
 */
class MainActivity : ImmersiveActivity() {

    private lateinit var topBar: TopBarController
    private var tab: TopBarController.Tab = TopBarController.Tab.HOME
    private var shelfFilter: String? = null
    private val resolverProbe = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)
        setContentView(R.layout.activity_main)
        applyContentInsets()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tab != TopBarController.Tab.HOME) {
                    selectTab(TopBarController.Tab.HOME)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        topBar = TopBarController(
            findViewById(R.id.top_bar),
            TopBarController.Tab.HOME,
            this,
        ) { selected -> selectTab(selected) }

        val initial = intent.getStringExtra(EXTRA_TAB)
            ?.let { name -> runCatching { TopBarController.Tab.valueOf(name) }.getOrNull() }
        selectTab(initial ?: TopBarController.Tab.HOME)

        // Warm the yt-dlp resolver library overlay (chapterId -> videoId)
        probeResolver()
    }

    override fun onDestroy() {
        super.onDestroy()
        resolverProbe.shutdownNow()
    }

    /** Switch top-bar tab; [shelfId] pre-filters the Library view. */
    fun selectTab(tab: TopBarController.Tab, shelfId: String? = null) {
        if (tab == TopBarController.Tab.SEARCH) {
            startActivity(Intent(this, SearchActivity::class.java))
            topBar.setActive(this.tab)
            return
        }
        this.tab = tab
        this.shelfFilter = shelfId
        topBar.setActive(tab)

        val fragment = when (tab) {
            TopBarController.Tab.HOME ->
                WallFragment.newInstance(WallFragment.Mode.HOME)

            TopBarController.Tab.LIBRARY ->
                WallFragment.newInstance(WallFragment.Mode.LIBRARY, shelfId)

            TopBarController.Tab.AGE_SHELVES ->
                AgePickerFragment()

            TopBarController.Tab.MY_SHELF ->
                WallFragment.newInstance(WallFragment.Mode.MY_SHELF)

            TopBarController.Tab.SEARCH -> return // handled above
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.main_container, fragment)
            .commitNow()
    }

    /** Called after a profile door is picked or a profile is added. */
    fun onProfileChanged() {
        topBar.refreshAvatar()
        if (tab == TopBarController.Tab.HOME || tab == TopBarController.Tab.MY_SHELF) {
            (supportFragmentManager.findFragmentById(R.id.main_container) as? WallFragment)
                ?.reload()
        } else {
            selectTab(TopBarController.Tab.HOME)
        }
    }

    /** Refresh the current wall after returning from details / player. */
    override fun onResume() {
        super.onResume()
        topBar.refreshAvatar()
        (supportFragmentManager.findFragmentById(R.id.main_container) as? WallFragment)
            ?.reload()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // MENU -> search & settings (mockup page 6)
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            startActivity(Intent(this, SettingsActivity::class.java))
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            startActivity(Intent(this, SearchActivity::class.java))
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun probeResolver() {
        val configured = AppState.settings.resolverUrl
        resolverProbe.execute {
            // Network I/O — stay off the main thread.
            val base = com.example.learnitall.net.YtDlpClient.locate(configured)
                ?: return@execute
            val status = com.example.learnitall.net.YtDlpClient.ping(base)
                ?: return@execute
            val library = com.example.learnitall.net.YtDlpClient.library(base)
            runOnUiThread {
                if (library != null && library.isNotEmpty()) {
                    com.example.learnitall.data.ContentRepository.applyLibrary(library)
                }
                Toast.makeText(this, getString(R.string.resolver_ok, status), Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
    }
}
