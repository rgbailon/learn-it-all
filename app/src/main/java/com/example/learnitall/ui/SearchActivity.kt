package com.example.learnitall.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.leanback.app.SearchSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ObjectAdapter
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.SearchOrbView
import com.example.learnitall.MainActivity
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.data.ContentRepository
import com.example.learnitall.data.SearchResult

/**
 * Search (mockup page 6): leanback on-screen keyboard, recent & voice-less
 * D-pad input. Kids profiles search only their own shelf content.
 */
class SearchActivity : FragmentActivity(), SearchSupportFragment.SearchResultProvider {

    private val resultsAdapter = ArrayObjectAdapter(ResultPresenter())
    private lateinit var topBar: TopBarController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)
        setContentView(R.layout.activity_search)

        topBar = TopBarController(
            findViewById(R.id.top_bar),
            TopBarController.Tab.SEARCH,
            this,
        ) { tab ->
            if (tab != TopBarController.Tab.SEARCH) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_TAB, tab.name)
                )
                finish()
            }
        }

        if (savedInstanceState == null) {
            val fragment = SearchSupportFragment()
            supportFragmentManager.beginTransaction()
                .replace(R.id.search_container, fragment)
                .commitNow()
        }
        (supportFragmentManager.findFragmentById(R.id.search_container)
            as? SearchSupportFragment)?.let { fragment ->
            fragment.setSearchResultProvider(this)
            fragment.setSearchAffordanceColors(
                SearchOrbView.Colors(ContextCompat.getColor(this, R.color.focus_ring))
            )
        }
    }

    override fun onResume() {
        super.onResume()
        topBar.refreshAvatar()
    }

    override fun getResultsAdapter(): ObjectAdapter = resultsAdapter

    override fun onQueryTextChange(newQuery: String): Boolean {
        showResults(newQuery)
        return true
    }

    override fun onQueryTextSubmit(query: String): Boolean {
        showResults(query)
        return true
    }

    private fun showResults(query: String) {
        resultsAdapter.clear()
        if (query.isBlank()) return
        val profile = AppState.profiles.active()
        val allowed = ContentRepository.allowedShelves(profile, AppState.settings.kidsFilter)
        ContentRepository.search(query, allowed).forEach { resultsAdapter.add(it) }
    }

    private fun openResult(result: SearchResult) {
        DetailsActivity.launch(this, result.book.id)
    }

    private inner class ResultPresenter : Presenter() {
        override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_result, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
            val result = item as SearchResult
            val view = viewHolder.view
            val title: TextView = view.findViewById(R.id.result_title)
            title.text = result.book.title
            val meta: TextView = view.findViewById(R.id.result_meta)
            meta.text =
                "${result.shelf.profileName} ${result.shelf.ageLabel} · " +
                "${result.book.videoCount} videos · ${result.book.skill}"
            val age = view.findViewById<TextView>(R.id.result_age)
            age.text = result.shelf.ageLabel
            age.backgroundTintList =
                android.content.res.ColorStateList.valueOf(result.shelf.color)
            FocusFx.bind(view, radiusDp = 12f, lift = false)
            view.setOnClickListener { openResult(result) }
        }

        override fun onUnbindViewHolder(viewHolder: ViewHolder) {
            viewHolder.view.setOnClickListener(null)
        }
    }
}
