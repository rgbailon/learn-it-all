package com.example.learnitall.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.MainActivity
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.data.BookPlaylist
import com.example.learnitall.data.ContentRepository
import com.example.learnitall.playback.PlaybackActivity

/**
 * Book detail (mockup page 4): coloured cover with PLAY CHAPTER 1 and the
 * chapter playlist on the right. Videos are chapters; OK plays one.
 */
class DetailsActivity : ImmersiveActivity() {

    private var bookId: String = ""
    private lateinit var topBar: TopBarController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)
        bookId = intent.getStringExtra(EXTRA_BOOK) ?: ""
        setContentView(R.layout.activity_details)
        applyContentInsets()

        val pair = ContentRepository.book(bookId)
        if (pair == null) {
            finish()
            return
        }
        val (shelf, book) = pair

        topBar = TopBarController(
            findViewById(R.id.top_bar),
            TopBarController.Tab.LIBRARY,
            this,
        ) { tab -> openMain(tab) }

        findViewById<TextView>(R.id.hint_text).setText(R.string.hint_details)

        bindCover(shelf, book)
        bindChapters(shelf, book)
    }

    override fun onResume() {
        super.onResume()
        if (!::topBar.isInitialized) return // finished early (unknown book id)
        topBar.refreshAvatar()
        // Refresh chapter statuses after returning from the player
        findViewById<RecyclerView>(R.id.chapter_list).adapter?.notifyDataSetChanged()
    }

    private fun bindCover(shelf: com.example.learnitall.data.AgeShelf, book: BookPlaylist) {
        val coverBody = findViewById<android.view.View>(R.id.cover_body)
        coverBody.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * resources.displayMetrics.density
            setColor(shelf.color)
        }
        val coverAges: TextView = findViewById(R.id.cover_ages)
        coverAges.text = getString(R.string.ages_label, shelf.ageLabel)
        val coverShelf: TextView = findViewById(R.id.cover_shelf)
        coverShelf.text = shelf.profileName
        val coverTitle: TextView = findViewById(R.id.cover_title)
        coverTitle.text = book.title
        val coverDesc: TextView = findViewById(R.id.cover_desc)
        coverDesc.text = book.description
        val coverDecor: TextView = findViewById(R.id.cover_decor)
        coverDecor.text = decorSpan(book.decor)

        val coverMeta: TextView = findViewById(R.id.cover_meta)
        coverMeta.text = getString(
            R.string.videos_total,
            book.videoCount,
            book.minutesTotal,
            book.languages.joinToString(" / "),
        )
        val coverSkills: TextView = findViewById(R.id.cover_skills)
        coverSkills.text =
            getString(R.string.skills_line, book.skills.joinToString(" · "))

        val cover = findViewById<FrameLayout>(R.id.cover_root)
        FocusFx.bind(cover, radiusDp = 20f, lift = true)
        cover.setOnClickListener {
            PlaybackActivity.launch(this, book.id, 0)
        }
    }

    /** Mockup cover art: first letter of the decor in yellow, rest white. */
    private fun decorSpan(decor: String): SpannableString {
        val span = SpannableString(decor)
        if (decor.isNotEmpty()) {
            span.setSpan(
                ForegroundColorSpan(Color.parseColor("#FFC93C")),
                0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return span
    }

    private fun bindChapters(shelf: com.example.learnitall.data.AgeShelf, book: BookPlaylist) {
        val chaptersTitle: TextView = findViewById(R.id.chapters_title)
        chaptersTitle.text = getString(R.string.chapters_title, book.title)
        val chaptersSub: TextView = findViewById(R.id.chapters_sub)
        // Chart category card: the topic count leads the line.
        chaptersSub.text = getString(
            R.string.chapters_sub,
            getString(R.string.topics_count, book.videoCount),
        )

        val list = findViewById<RecyclerView>(R.id.chapter_list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = ChapterAdapter(
            book = book,
            onPlay = { index -> PlaybackActivity.launch(this, book.id, index) },
            onDetails = { chapter ->
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.chapter_details_title))
                    .setMessage(
                        getString(
                            R.string.chapter_details_body,
                            chapter.query,
                            chapter.minutes,
                        )
                    )
                    .setPositiveButton(R.string.ok, null)
                    .show()
            },
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // "+" adds / removes the book from My Shelf (hint bar, page 4)
        if (keyCode == KeyEvent.KEYCODE_PLUS ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ADD
        ) {
            toggleSaved()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun toggleSaved() {
        val profile = AppState.profiles.active()
        val added = AppState.progress.toggleSaved(profile.id, bookId)
        Toast.makeText(
            this,
            if (added) R.string.saved_to_shelf else R.string.removed_from_shelf,
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun openMain(tab: TopBarController.Tab) {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, tab.name)
        startActivity(intent)
        finish()
    }

    companion object {
        private const val EXTRA_BOOK = "bookId"

        fun launch(context: Context, bookId: String) {
            context.startActivity(
                Intent(context, DetailsActivity::class.java).putExtra(EXTRA_BOOK, bookId)
            )
        }
    }
}
