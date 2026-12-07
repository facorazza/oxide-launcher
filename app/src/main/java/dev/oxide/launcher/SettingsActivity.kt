package dev.oxide.launcher

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged

/**
 * The settings screen (plan.md section 6).
 *
 * Grouped into sections, and every control writes straight to [Settings]: there
 * is no Save button and no in-memory state to lose. A custom search URL is
 * validated before it is stored, and the last valid template stays active.
 */
class SettingsActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var searchUrl: EditText
    private lateinit var searchUrlError: TextView
    private lateinit var searchUrlGroup: View
    private lateinit var contacts: Switch
    private var customSearch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Target SDK 35 only enforces edge-to-edge on Android 15+. Ask for it
        // explicitly so the manual inset handling below is correct on 13/14 too.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_settings)
        applySystemBarInsets()

        settings = Settings(this)
        searchUrl = findViewById(R.id.search_url)
        searchUrlError = findViewById(R.id.search_url_error)
        searchUrlGroup = findViewById(R.id.search_url_group)
        contacts = findViewById(R.id.contacts)

        setupSearch()
        setupResults()
        setupFavourites()
        setupClock()
        setupContacts()
    }

    private fun setupSearch() {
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

        bindSwitch(R.id.web_search, settings.webSearchEnabled) {
            settings.webSearchEnabled = it
        }
    }

    private fun setupResults() {
        bindSwitch(R.id.calculator, settings.calculatorEnabled) {
            settings.calculatorEnabled = it
        }
    }

    private fun setupFavourites() {
        bindSwitch(R.id.favourites_by_usage, settings.favouritesByUsage) {
            settings.favouritesByUsage = it
        }
        bindSwitch(R.id.right_handed, settings.rightHanded) {
            settings.rightHanded = it
        }
        bindSwitch(R.id.favourites_while_searching, settings.showFavouritesWhileSearching) {
            settings.showFavouritesWhileSearching = it
        }
    }

    private fun setupClock() {
        bindSwitch(R.id.clock_enabled, settings.clockEnabled) {
            settings.clockEnabled = it
        }
        bindSwitch(R.id.clock_24_hour, settings.clock24Hour) {
            settings.clock24Hour = it
        }
        bindSwitch(R.id.clock_show_seconds, settings.clockShowSeconds) {
            settings.clockShowSeconds = it
        }
        bindSwitch(R.id.clock_show_date, settings.clockShowDate) {
            settings.clockShowDate = it
        }
        bindSpinner(R.id.clock_text_size, enumValues<ClockTextSize>(), settings.clockTextSize) {
            settings.clockTextSize = it
        }
        bindSpinner(R.id.clock_colour, enumValues<ClockColour>(), settings.clockColour) {
            settings.clockColour = it
        }
        bindSpinner(R.id.clock_date_format, enumValues<ClockDateStyle>(), settings.clockDateStyle) {
            settings.clockDateStyle = it
        }
    }

    private fun <T> bindSpinner(
        id: Int,
        values: Array<T>,
        selected: T,
        onSelect: (T) -> Unit,
    ) where T : Enum<T>, T : Labelled {
        findViewById<Spinner>(id).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                values.map { getString(it.label) },
            )
            setSelection(values.indexOf(selected), false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    rowId: Long,
                ) {
                    onSelect(values[position])
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
    }

    private fun bindSwitch(id: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
        findViewById<Switch>(id).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
    }

    private fun setupContacts() {
        // A revoked permission wins over a stale preference.
        if (!hasContactsPermission() && settings.contactsEnabled) settings.contactsEnabled = false
        contacts.isChecked = settings.contactsEnabled && hasContactsPermission()
        contacts.setOnCheckedChangeListener { button, checked ->
            when {
                !checked -> settings.contactsEnabled = false
                hasContactsPermission() -> settings.contactsEnabled = true
                else -> {
                    // Stay off until the system answers; an "on" switch must mean
                    // the feature works.
                    button.isChecked = false
                    requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
                }
            }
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

    private fun applySystemBarInsets() {
        val scroll = findViewById<View>(R.id.settings_scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(scroll)
    }

    private fun hasContactsPermission(): Boolean =
        checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CONTACTS) return
        val granted =
            grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        settings.contactsEnabled = granted
        contacts.isChecked = granted
        if (!granted) {
            Toast.makeText(this, R.string.settings_contacts_denied, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val REQUEST_CONTACTS = 1
    }
}
