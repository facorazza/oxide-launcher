package dev.oxide.launcher

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * The settings screen (plan.md section 6).
 *
 * Deliberately tiny: every control maps to one stored value, there is no state
 * beyond what [Settings] persists, and the activity is not exported.
 */
class SettingsActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var webSearch: Switch
    private lateinit var searchUrl: EditText
    private lateinit var searchUrlError: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        settings = Settings(this)
        webSearch = findViewById(R.id.web_search)
        searchUrl = findViewById(R.id.search_url)
        searchUrlError = findViewById(R.id.search_url_error)

        webSearch.isChecked = settings.webSearchEnabled
        webSearch.setOnCheckedChangeListener { _, checked ->
            settings.webSearchEnabled = checked
        }

        val calculator = findViewById<Switch>(R.id.calculator)
        calculator.isChecked = settings.calculatorEnabled
        calculator.setOnCheckedChangeListener { _, checked ->
            settings.calculatorEnabled = checked
        }

        val contacts = findViewById<Switch>(R.id.contacts)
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

        searchUrl.setText(settings.searchUrl)
        searchUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveSearchUrl()
                true
            } else {
                false
            }
        }

        findViewById<Button>(R.id.save_search_url).setOnClickListener { saveSearchUrl() }
        findViewById<Button>(R.id.reset_search_url).setOnClickListener {
            settings.resetSearchUrl()
            searchUrl.setText(settings.searchUrl)
            showError(null)
        }
    }

    private fun saveSearchUrl() {
        val template = searchUrl.text.toString().trim()
        if (!settings.setSearchUrl(template)) {
            showError(getString(R.string.settings_search_url_invalid))
            return
        }
        searchUrl.setText(template)
        showError(null)
    }

    private fun showError(message: String?) {
        if (message == null) {
            searchUrlError.visibility = View.GONE
            return
        }
        searchUrlError.text = message
        searchUrlError.visibility = View.VISIBLE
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
        findViewById<Switch>(R.id.contacts).isChecked = granted
        if (!granted) {
            Toast.makeText(this, R.string.settings_contacts_denied, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val REQUEST_CONTACTS = 1
    }
}
