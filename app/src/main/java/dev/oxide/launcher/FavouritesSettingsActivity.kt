package dev.oxide.launcher

import android.app.Activity
import android.os.Bundle
import androidx.core.view.WindowCompat

/** Carousel order, handedness and visibility, away from the main screen. */
class FavouritesSettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_favourites_settings)
        applySettingsInsets(R.id.favourites_settings_scroll)

        val settings = Settings(this)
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
}
