package app.olauncher.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.olauncher.R

internal enum class WeatherCondition(@DrawableRes val icon: Int, @StringRes val description: Int) {
    SUN(R.drawable.ic_weather_sun, R.string.tl_clear),
    MOON(R.drawable.ic_weather_moon, R.string.tl_clear),
    PARTLY_CLOUDY(R.drawable.ic_weather_partly_cloudy, R.string.tl_partly),
    CLOUDY(R.drawable.ic_weather_cloudy, R.string.tl_cloud),
    FOG(R.drawable.ic_weather_fog, R.string.tl_fog),
    DRIZZLE(R.drawable.ic_weather_drizzle, R.string.tl_drizzle),
    RAIN(R.drawable.ic_weather_rain, R.string.tl_rain),
    SNOW(R.drawable.ic_weather_snow, R.string.tl_snow),
    STORM(R.drawable.ic_weather_storm, R.string.tl_storm),
    UNKNOWN(0, R.string.tl_unknown);

    companion object {
        fun fromCode(code: Int, isDay: Boolean): WeatherCondition = when (code) {
            0 -> if (isDay) SUN else MOON
            1, 2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            51, 53, 55, 56, 57 -> DRIZZLE
            61, 63, 65, 66, 67, 80, 81, 82 -> RAIN
            71, 73, 75, 77, 85, 86 -> SNOW
            95, 96, 99 -> STORM
            else -> UNKNOWN
        }
    }
}
