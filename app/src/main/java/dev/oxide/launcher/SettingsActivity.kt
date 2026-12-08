package dev.oxide.launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Switch
import android.widget.Toast
import androidx.core.view.WindowCompat

/** The settings landing screen: results, contacts and links to the sub-screens. */
class SettingsActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var contacts: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Target SDK 35 only enforces edge-to-edge on Android 15+. Ask for it
        // explicitly so the manual inset handling below is correct on 13/14 too.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_settings)
        applySettingsInsets(R.id.settings_scroll)

        settings = Settings(this)
        contacts = findViewById(R.id.contacts)

        bindSwitch(R.id.calculator, settings.calculatorEnabled) {
            settings.calculatorEnabled = it
        }
        setupContacts()

        linkTo(R.id.web_search_settings, WebSearchSettingsActivity::class.java)
        linkTo(R.id.favourites_settings, FavouritesSettingsActivity::class.java)
        linkTo(R.id.clock_settings, ClockSettingsActivity::class.java)
    }

    private fun linkTo(id: Int, destination: Class<out Activity>) {
        findViewById<View>(id).setOnClickListener {
            startActivity(Intent(this, destination))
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
