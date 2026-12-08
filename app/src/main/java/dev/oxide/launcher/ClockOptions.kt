package dev.oxide.launcher

import androidx.annotation.StringRes
import java.text.DateFormat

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

/** Locale-aware date styles, ordered from least to most detail. */
enum class ClockDateStyle(val style: Int, @StringRes override val label: Int) : Labelled {
    SHORT(DateFormat.SHORT, R.string.clock_date_short),
    MEDIUM(DateFormat.MEDIUM, R.string.clock_date_medium),
    LONG(DateFormat.LONG, R.string.clock_date_long),
    FULL(DateFormat.FULL, R.string.clock_date_full),
}
