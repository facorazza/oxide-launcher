package dev.oxide.launcher

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.widget.doAfterTextChanged

/** Engine, custom template and the web-row switch, away from the main screen. */
class WebSearchSettingsActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var searchUrl: EditText
    private lateinit var searchUrlError: TextView
    private lateinit var searchUrlGroup: View
    private var customSearch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_web_search_settings)
        applySettingsInsets(R.id.web_search_settings_scroll)

        settings = Settings(this)
        searchUrl = findViewById(R.id.search_url)
        searchUrlError = findViewById(R.id.search_url_error)
        searchUrlGroup = findViewById(R.id.search_url_group)

        setupEngine()
        bindSwitch(R.id.web_search, settings.webSearchEnabled) {
            settings.webSearchEnabled = it
        }
    }

    private fun setupEngine() {
        val spinner = findViewById<Spinner>(R.id.search_engine)
        val labels = SearchUrl.engines.map { it.label } + getString(R.string.settings_engine_custom)
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels,
        )

        val selected = SearchUrl.engines.indexOfFirst { it.template == settings.searchUrl }
        val custom = selected < 0
        spinner.setSelection(if (custom) SearchUrl.engines.size else selected, false)
        searchUrl.setText(settings.searchUrl)
        setCustomSearch(custom)

        // Set after the initial selection so opening the screen never rewrites
        // the stored template.
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                if (position == SearchUrl.engines.size) {
                    setCustomSearch(true)
                    searchUrl.requestFocus()
                    return
                }
                val template = SearchUrl.engines[position].template
                settings.setSearchUrl(template)
                searchUrl.setText(template)
                setCustomSearch(false)
                showSearchUrlError(null)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        searchUrl.doAfterTextChanged { showSearchUrlError(null) }
        searchUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveSearchUrl()
                true
            } else {
                false
            }
        }
        searchUrl.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveSearchUrl()
        }
    }

    /** Autosave: leaving the field, pressing Done or leaving the screen commits. */
    private fun saveSearchUrl() {
        if (!customSearch) return
        val template = searchUrl.text.toString().trim()
        if (!settings.setSearchUrl(template)) {
            showSearchUrlError(getString(R.string.settings_search_url_invalid))
            return
        }
        searchUrl.setText(template)
        showSearchUrlError(null)
    }

    private fun setCustomSearch(custom: Boolean) {
        customSearch = custom
        searchUrlGroup.visibility = if (custom) View.VISIBLE else View.GONE
    }

    override fun onPause() {
        saveSearchUrl()
        super.onPause()
    }

    private fun showSearchUrlError(message: String?) {
        if (message == null) {
            searchUrlError.visibility = View.GONE
            return
        }
        searchUrlError.text = message
        searchUrlError.visibility = View.VISIBLE
    }
}
