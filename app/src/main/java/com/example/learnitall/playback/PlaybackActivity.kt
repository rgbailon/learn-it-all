package com.example.learnitall.playback

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.data.AgeShelf
import com.example.learnitall.data.BookPlaylist
import com.example.learnitall.data.ChapterVideo
import com.example.learnitall.data.ContentRepository
import com.example.learnitall.net.YtDlpClient
import com.example.learnitall.ui.DetailsActivity
import com.example.learnitall.ui.FocusFx
import com.example.learnitall.ui.ImmersiveActivity
import com.example.learnitall.ui.SystemBars
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Player (mockup page 5): full-screen video with the bookshelf queue on the
 * right. Streams are resolved through the bundled yt-dlp resolver server;
 * captions, speed and next-chapter are remote-first. Next chapter
 * auto-plays like turning a page.
 */
class PlaybackActivity : ImmersiveActivity(), SurfaceHolder.Callback {

    private lateinit var shelf: AgeShelf
    private lateinit var book: BookPlaylist
    private var chapterIndex: Int = 0

    private var mediaPlayer: MediaPlayer? = null
    private var surfaceReady = false
    private var prepared = false
    private var playWhenReady = true
    private var resumePercent = 0
    private var speed = 1.0f
    private var captionsOn = false
    private var cues: List<VttParser.Cue> = emptyList()
    private var pausedByUser = false
    private var resolvedFromCache = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private lateinit var surface: SurfaceView
    private lateinit var seekBar: SeekBarView
    private lateinit var timeText: TextView
    private lateinit var nowTitle: TextView
    private lateinit var controls: View
    private lateinit var statusText: TextView
    private lateinit var captionsText: TextView
    private lateinit var centerButton: ImageView
    private lateinit var ccButton: TextView
    private lateinit var speedButton: TextView
    private lateinit var nextButton: TextView
    private lateinit var autoplayLine: TextView
    private lateinit var queuePanel: View
    private lateinit var nowPlaying: View
    private lateinit var queueList: RecyclerView

    private var controlsVisible = true
    private var progressPersistCounter = 0

    private val hideControlsRunnable = Runnable { hideControls() }
    private val statusRunnable = Runnable { statusText.visibility = View.GONE }

    private val tickRunnable = object : Runnable {
        override fun run() {
            updatePosition()
            mainHandler.postDelayed(this, 500)
        }
    }

    private val chapter: ChapterVideo get() = book.chapters[chapterIndex]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)

        val bookId = intent.getStringExtra(EXTRA_BOOK) ?: ""
        val pair = ContentRepository.book(bookId)
        if (pair == null) {
            finish()
            return
        }
        shelf = pair.first
        book = pair.second
        chapterIndex = (intent.getIntExtra(EXTRA_INDEX, 0)).coerceIn(0, book.chapters.size - 1)

        setContentView(R.layout.activity_playback)
        bindViews()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (controlsVisible) {
                    hideControls()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        captionsOn = AppState.settings.captions
        resumePercent = AppState.progress.position(AppState.profiles.active().id, chapter.id)

        surface.holder.addCallback(this)
        setupQueue()
        setupControls()
        refreshNowPlaying()
        showControls(requestFocus = true)
        resolveAndPlay()
    }

    private fun bindViews() {
        surface = findViewById(R.id.player_surface)
        seekBar = findViewById(R.id.seek_bar)
        timeText = findViewById(R.id.time_text)
        nowTitle = findViewById(R.id.now_playing_title)
        controls = findViewById(R.id.controls)
        statusText = findViewById(R.id.player_status)
        captionsText = findViewById(R.id.captions_text)
        centerButton = findViewById(R.id.center_button)
        ccButton = findViewById(R.id.btn_cc)
        speedButton = findViewById(R.id.btn_speed)
        nextButton = findViewById(R.id.btn_next)
        autoplayLine = findViewById(R.id.autoplay_line)
        queuePanel = findViewById(R.id.queue_panel)
        nowPlaying = findViewById(R.id.now_playing)
        queueList = findViewById(R.id.queue_list)

        val queueSub: TextView = findViewById(R.id.queue_sub)
        queueSub.text = "${shelf.profileName} ${shelf.ageLabel} playlist"

        val autoplay = if (AppState.settings.autoplay) {
            getString(R.string.autoplay_on)
        } else {
            getString(R.string.autoplay_off)
        }
        autoplayLine.text = getString(R.string.autoplay_line, autoplay)

        // Bedtime mode dims shelf colours (the UI), never the video itself.
        val uiAlpha = if (AppState.settings.bedtime) 0.72f else 1f
        queuePanel.alpha = uiAlpha
        nowPlaying.alpha = uiAlpha
        controls.alpha = uiAlpha

        FocusFx.bind(ccButton, radiusDp = 8f, lift = false)
        FocusFx.bind(speedButton, radiusDp = 8f, lift = false)
        FocusFx.bind(nextButton, radiusDp = 8f, lift = false)
        updateCcLabel()
        updateSpeedLabel()

        // Video stays edge-to-edge; overlays clear the system bars when they
        // are swiped into view.
        SystemBars.pad(queuePanel)
        SystemBars.pad(nowPlaying)
        SystemBars.pad(controls)
        SystemBars.margin(statusText)
        SystemBars.margin(captionsText)
    }

    // -- yt-dlp resolution ------------------------------------------------

    private fun resolveAndPlay() {
        showStatus(getString(R.string.loading_stream))
        val configured = AppState.settings.resolverUrl
        val chapterId = chapter.id
        val query = chapter.query
        val knownUrl = chapter.youtubeUrl

        executor.execute {
            val cached = AppState.playbackCache.get(chapterId)
            if (cached != null) {
                mainHandler.post {
                    if (chapter.id == chapterId) {
                        startPlayback(cached.url, cached.subtitleUrl, fromCache = true)
                    }
                }
                return@execute
            }

            val base = YtDlpClient.locate(configured)
            val result = if (base != null) {
                YtDlpClient.resolve(
                    base,
                    query = query,
                    url = knownUrl,
                    ageMin = shelf.ageMin,
                    ageMax = shelf.ageMax,
                )
            } else null

            if (result != null) {
                AppState.playbackCache.put(
                    chapterId,
                    com.example.learnitall.data.PlaybackCache.Entry(
                        url = result.url,
                        title = result.title,
                        videoId = result.videoId,
                        subtitleUrl = result.subtitleUrl,
                        savedAt = System.currentTimeMillis(),
                    )
                )
                mainHandler.post {
                    if (chapter.id == chapterId) {
                        startPlayback(result.url, result.subtitleUrl, fromCache = false)
                    }
                }
                return@execute
            }

            val auto = configured.isBlank() ||
                configured.trim().equals("auto", ignoreCase = true)
            val message = when {
                base == null && auto -> getString(R.string.resolver_missing)
                base == null -> getString(R.string.resolver_fail, configured.trim())
                YtDlpClient.probe(base) is YtDlpClient.ProbeResult.Ok ->
                    getString(R.string.resolve_failed)
                else -> getString(R.string.resolver_fail, base)
            }
            mainHandler.post {
                if (chapter.id == chapterId) showStatus(message, long = true)
            }
        }
    }

    // -- MediaPlayer ------------------------------------------------------

    private fun startPlayback(url: String, subtitleUrl: String?, fromCache: Boolean) {
        releasePlayer()
        prepared = false
        playWhenReady = true
        pausedByUser = false
        resolvedFromCache = fromCache
        val playingChapterId = chapter.id

        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            setDataSource(url)
            setOnPreparedListener { mp ->
                prepared = true
                if (surfaceReady) mp.setDisplay(surface.holder)
                applySpeed()
                if (resumePercent in 1..94 && mp.duration > 0) {
                    mp.seekTo((mp.duration.toLong() * resumePercent / 100).toInt())
                }
                if (playWhenReady) mp.start()
                mainHandler.post(tickRunnable)
                statusText.visibility = View.GONE
            }
            setOnCompletionListener { onChapterEnded() }
            setOnErrorListener { _, what, extra ->
                if (resolvedFromCache) {
                    // Cached URL may be stale/blocked: drop it and resolve fresh once.
                    AppState.playbackCache.remove(playingChapterId)
                    resolveAndPlay()
                } else {
                    showStatus("Playback error ($what/$extra)", long = true)
                }
                true
            }
            prepareAsync()
        }

        if (!captionsOn) captionsText.visibility = View.GONE
        if (captionsOn && subtitleUrl != null) fetchCaptions(subtitleUrl)
    }

    private fun releasePlayer() {
        mainHandler.removeCallbacks(tickRunnable)
        runCatching {
            mediaPlayer?.let {
                if (it.isPlaying) it.pause()
                it.stop()
            }
            mediaPlayer?.release()
        }
        mediaPlayer = null
        prepared = false
        seekBar.progress = 0f
        timeText.text = "0:00 / 0:00"
    }

    private fun fetchCaptions(subtitleUrl: String) {
        executor.execute {
            val text = runCatching {
                val conn = URL(subtitleUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 12_000
                try {
                    if (conn.responseCode == 200) {
                        conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            val parsed = text?.let { VttParser.parse(it) } ?: emptyList()
            mainHandler.post { cues = parsed }
        }
    }

    private fun applySpeed() {
        val mp = mediaPlayer ?: return
        if (!prepared) return
        runCatching {
            mp.playbackParams = mp.playbackParams.setSpeed(speed)
        }
    }

    // -- Position / captions tick ------------------------------------------

    private fun updatePosition() {
        val mp = mediaPlayer ?: return
        if (!prepared) return
        val duration = runCatching { mp.duration }.getOrDefault(0)
        val position = runCatching { mp.currentPosition }.getOrDefault(0)
        if (duration > 0) {
            seekBar.progress = position.toFloat() / duration
            timeText.text = "${formatTime(position)} / ${formatTime(duration)}"
        }

        // Captions cue
        if (captionsOn && cues.isNotEmpty()) {
            val cue = VttParser.cueAt(cues, position.toLong())
            if (cue != null) {
                captionsText.text = cue
                captionsText.visibility = View.VISIBLE
            } else {
                captionsText.visibility = View.GONE
            }
        }

        // Persist progress every ~3s for continue-watching
        if (duration > 0 && ++progressPersistCounter % 6 == 0) {
            val percent = (position.toLong() * 100 / duration).toInt()
            persistProgress(percent)
        }

        centerButton.visibility = if (mp.isPlaying) View.GONE else View.VISIBLE
    }

    private fun persistProgress(percent: Int) {
        val profile = AppState.profiles.active()
        AppState.progress.markProgress(
            profile.id,
            chapter.id,
            percent,
            com.example.learnitall.data.ContinueBookmark(book.id, chapterIndex),
        )
        resumePercent = percent
    }

    private fun formatTime(ms: Int): String {
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.US, "%d:%02d", m, s)
    }

    // -- Chapters / queue ---------------------------------------------------

    private fun onChapterEnded() {
        val profile = AppState.profiles.active()
        AppState.progress.markDone(
            profile.id,
            chapter.id,
            com.example.learnitall.data.ContinueBookmark(book.id, chapterIndex),
        )
        val hasNext = chapterIndex + 1 < book.chapters.size
        if (AppState.settings.autoplay && hasNext) {
            switchChapter(chapterIndex + 1)
        } else {
            showStatus(getString(R.string.book_finished), long = true)
            showControls(requestFocus = false)
        }
    }

    private fun switchChapter(index: Int) {
        releasePlayer()
        chapterIndex = index.coerceIn(0, book.chapters.size - 1)
        resumePercent = AppState.progress.position(AppState.profiles.active().id, chapter.id)
        cues = emptyList()
        captionsText.visibility = View.GONE
        refreshNowPlaying()
        setupQueue()
        resolveAndPlay()
        showControls(requestFocus = false)
    }

    private fun hasNext(): Boolean = chapterIndex + 1 < book.chapters.size

    private fun refreshNowPlaying() {
        nowTitle.text = "${book.title} · Ch.${chapter.number} ${chapter.title}"
    }

    private fun setupQueue() {
        val items = buildQueue()
        val adapter = queueList.adapter as? QueueAdapter
            ?: QueueAdapter().also {
                queueList.adapter = it
                queueList.layoutManager = LinearLayoutManager(this)
            }
        adapter.onItemClick = { item ->
            when (item.kind) {
                QueueItem.Kind.NEXT -> item.chapterIndex?.let { switchChapter(it) }
                QueueItem.Kind.SHELF -> item.bookId?.let {
                    DetailsActivity.launch(this, it)
                    finish()
                }

                QueueItem.Kind.NOW -> Unit
            }
        }
        adapter.submit(items)
    }

    private fun buildQueue(): List<QueueItem> {
        val items = mutableListOf<QueueItem>()
        items.add(
            QueueItem(
                kind = QueueItem.Kind.NOW,
                pill = getString(R.string.queue_now),
                title = chapter.title,
                meta = getString(R.string.queue_ch_meta, chapter.number, chapter.minutes),
                color = 0xFFFF5A5F.toInt(),
                chapterIndex = chapterIndex,
                bookId = null,
            )
        )
        for (i in chapterIndex + 1 until minOf(chapterIndex + 3, book.chapters.size)) {
            val next = book.chapters[i]
            items.add(
                QueueItem(
                    kind = QueueItem.Kind.NEXT,
                    pill = getString(R.string.queue_next),
                    title = next.title,
                    meta = getString(R.string.queue_ch_meta, next.number, next.minutes),
                    color = 0xFFFFC93C.toInt(),
                    chapterIndex = i,
                    bookId = null,
                )
            )
        }
        // Next books on this shelf
        val shelfBooks = shelf.books
        val bookPos = shelfBooks.indexOfFirst { it.id == book.id }
        for (i in bookPos + 1 until minOf(bookPos + 3, shelfBooks.size)) {
            val other = shelfBooks[i]
            items.add(
                QueueItem(
                    kind = QueueItem.Kind.SHELF,
                    pill = getString(R.string.queue_shelf),
                    title = other.title,
                    meta = getString(R.string.queue_book_meta, other.videoCount),
                    color = 0xFF2EC4B6.toInt(),
                    chapterIndex = null,
                    bookId = other.id,
                )
            )
        }
        return items
    }

    // -- Controls -----------------------------------------------------------

    private fun setupControls() {
        seekBar.onSeek = seek@{ fraction ->
            val mp = mediaPlayer ?: return@seek
            if (prepared && mp.duration > 0) {
                mp.seekTo((mp.duration.toLong() * fraction).toInt())
                resumePercent = (fraction * 100).toInt()
            }
            showControls(requestFocus = false)
        }
        seekBar.onSeekBy = seekBy@{ seconds ->
            val mp = mediaPlayer ?: return@seekBy
            if (prepared) {
                val target = (mp.currentPosition + seconds * 1000).toInt().coerceAtLeast(0)
                mp.seekTo(target)
            }
            showControls(requestFocus = false)
        }
        seekBar.onTogglePlay = { togglePlay() }

        centerButton.setOnClickListener { togglePlay() }

        ccButton.setOnClickListener { toggleCaptions() }
        speedButton.setOnClickListener { cycleSpeed() }
        nextButton.setOnClickListener { nextChapter() }
    }

    private fun togglePlay() {
        val mp = mediaPlayer ?: return
        if (!prepared) return
        if (mp.isPlaying) {
            mp.pause()
            pausedByUser = true
        } else {
            mp.start()
            pausedByUser = false
            playWhenReady = true
        }
        centerButton.visibility = if (mp.isPlaying) View.GONE else View.VISIBLE
        showControls(requestFocus = false)
    }

    private fun toggleCaptions() {
        captionsOn = !captionsOn
        AppState.settings.captions = captionsOn
        updateCcLabel()
        if (!captionsOn) captionsText.visibility = View.GONE
        showControls(requestFocus = false)
    }

    private fun updateCcLabel() {
        ccButton.text = getString(R.string.cc_label)
        ccButton.setTextColor(
            if (captionsOn) Color.parseColor("#FFC93C")
            else Color.WHITE
        )
        ccButton.alpha = if (captionsOn) 1f else 0.75f
    }

    private fun cycleSpeed() {
        speed = when (speed) {
            1.0f -> 1.25f
            1.25f -> 1.5f
            1.5f -> 0.75f
            else -> 1.0f
        }
        applySpeed()
        updateSpeedLabel()
        showControls(requestFocus = false)
    }

    private fun updateSpeedLabel() {
        speedButton.text =
            if (speed == 1.0f) getString(R.string.speed_label)
            else getString(R.string.speed_label) + " ×" + speed.toString().trimEnd('0').trimEnd('.')
    }

    private fun nextChapter() {
        if (hasNext()) switchChapter(chapterIndex + 1)
        else showStatus(getString(R.string.book_finished), long = true)
    }

    private fun showControls(requestFocus: Boolean) {
        controlsVisible = true
        controls.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideControlsRunnable)
        mainHandler.postDelayed(hideControlsRunnable, 5_000)
        if (requestFocus && !seekBar.hasFocus()) seekBar.requestFocus()
    }

    private fun hideControls() {
        controlsVisible = false
        controls.visibility = View.GONE
        mainHandler.removeCallbacks(hideControlsRunnable)
        if (seekBar.hasFocus() || ccButton.hasFocus() ||
            speedButton.hasFocus() || nextButton.hasFocus() || queueList.hasFocus()
        ) {
            (currentFocus as? View)?.clearFocus()
        }
    }

    private fun showStatus(message: String, long: Boolean = false) {
        statusText.text = message
        statusText.visibility = View.VISIBLE
        mainHandler.removeCallbacks(statusRunnable)
        mainHandler.postDelayed(statusRunnable, if (long) 6_000 else 3_500)
    }

    @SuppressLint("SetTextI18n")
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // BACK is handled by the OnBackPressedDispatcher callback; don't let it
        // reveal the controls on the way out.
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        val wasHidden = !controlsVisible
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (wasHidden) {
                    val seconds = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10f else 10f
                    seekBar.onSeekBy?.invoke(seconds)
                    showControls(requestFocus = true)
                    return true
                }
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                togglePlay()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBar.onSeekBy?.invoke(+30f)
                showControls(requestFocus = wasHidden)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBar.onSeekBy?.invoke(-30f)
                showControls(requestFocus = wasHidden)
                return true
            }
        }
        // First press after auto-hide reveals the controls and restores focus;
        // while visible, focus navigation proceeds untouched.
        showControls(requestFocus = wasHidden)
        return super.onKeyDown(keyCode, event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        showControls(requestFocus = false)
    }

    // -- Surface -----------------------------------------------------------

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        mediaPlayer?.setDisplay(holder)
        mediaPlayer?.setScreenOnWhilePlaying(true)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        mediaPlayer?.setDisplay(null)
    }

    // -- Lifecycle -----------------------------------------------------------

    override fun onPause() {
        super.onPause()
        val mp = mediaPlayer
        if (prepared && mp != null && mp.isPlaying) {
            mp.pause()
            pausedByUser = false
        }
        persistProgress(currentPercent())
        mainHandler.removeCallbacks(hideControlsRunnable)
    }

    override fun onResume() {
        super.onResume()
        if (prepared && !pausedByUser && playWhenReady) {
            mediaPlayer?.start()
        }
        showControls(requestFocus = false)
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        persistProgress(currentPercent())
        releasePlayer()
    }

    private fun currentPercent(): Int {
        val mp = mediaPlayer ?: return resumePercent
        if (!prepared) return resumePercent
        val duration = runCatching { mp.duration }.getOrDefault(0)
        val position = runCatching { mp.currentPosition }.getOrDefault(0)
        return if (duration > 0) (position.toLong() * 100 / duration).toInt() else resumePercent
    }

    companion object {
        private const val EXTRA_BOOK = "bookId"
        private const val EXTRA_INDEX = "chapterIndex"

        fun launch(context: Context, bookId: String, chapterIndex: Int) {
            context.startActivity(
                Intent(context, PlaybackActivity::class.java)
                    .putExtra(EXTRA_BOOK, bookId)
                    .putExtra(EXTRA_INDEX, chapterIndex)
            )
        }
    }
}
