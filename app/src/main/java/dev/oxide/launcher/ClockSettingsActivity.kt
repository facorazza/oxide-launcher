package dev.oxide.launcher

import android.app.Activity
import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** The clock's own settings screen, reached from Settings. */
class ClockSettingsActivity : Activity() {

    private lateinit var settings: Settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_clock_settings)
        applySystemBarInsets()
        settings = Settings(this)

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

    private fun applySystemBarInsets() {
        val scroll = findViewById<View>(R.id.clock_settings_scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(scroll)
    }
}
