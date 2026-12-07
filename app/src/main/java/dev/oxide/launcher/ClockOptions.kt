package dev.oxide.launcher

import androidx.annotation.StringRes

/** A setting whose label can be shown directly in a Spinner. */
interface Labelled {
    @get:StringRes
    val label: Int
}

enum class ClockTextSize(val sp: Int, @StringRes override val label: Int) : Labelled {
    SMALL(28, R.string.clock_size_small),
    MEDIUM(40, R.string.clock_size_medium),
    LARGE(56, R.string.clock_size_large),
}

enum class ClockColour(val colorRes: Int, @StringRes override val label: Int) : Labelled {
    WHITE(android.R.color.white, R.string.clock_colour_white),
    RUST(R.color.brand_rust, R.string.clock_colour_rust),
    DIM(R.color.clock_dim, R.string.clock_colour_dim),
}

enum class ClockDateStyle(val pattern: String, @StringRes override val label: Int) : Labelled {
    DAY_MONTH("d MMM", R.string.clock_date_day_month),
    WEEKDAY("EEEE, MMM d", R.string.clock_date_weekday),
    NUMERIC("M/d/yy", R.string.clock_date_numeric),
    ISO("yyyy-MM-dd", R.string.clock_date_iso),
}
