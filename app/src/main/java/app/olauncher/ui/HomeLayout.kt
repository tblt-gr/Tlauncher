package app.olauncher.ui

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.olauncher.R
import kotlin.math.roundToInt

internal class HomeLayout(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private lateinit var dateTime: LinearLayout
    private lateinit var screenTime: View
    private lateinit var weather: LinearLayout
    private lateinit var temperature: TextView
    private lateinit var weatherDetails: TextView
    private lateinit var calendar: View
    private lateinit var apps: LinearLayout

    override fun onFinishInflate() {
        super.onFinishInflate()
        dateTime = findViewById(R.id.dateTimeLayout)
        screenTime = findViewById(R.id.tvScreenTime)
        weather = findViewById(R.id.weatherSlot)
        temperature = findViewById(R.id.tlWeather)
        weatherDetails = findViewById(R.id.tlWeatherDetails)
        calendar = findViewById(R.id.calendarSlot)
        apps = findViewById(R.id.homeAppsLayout)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val margin = (8 * density).roundToInt()
        val fallbackBottom = (56 * density).roundToInt()
        val alignment = dateTime.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
        val side = if (alignment == Gravity.END) Gravity.START else Gravity.END
        val screenTimeParams = screenTime.layoutParams as LayoutParams
        screenTimeParams.gravity = Gravity.TOP or side

        // Use the header's current measurements before the shortcuts are measured.
        fun measureBottom(view: View): Int {
            if (view.visibility == GONE) return fallbackBottom
            measureChildWithMargins(view, widthMeasureSpec, 0, heightMeasureSpec, 0)
            return (view.layoutParams as LayoutParams).topMargin + view.measuredHeight
        }

        val dateBottom = measureBottom(dateTime)
        val screenBottom = measureBottom(screenTime)
        var headerBottom = maxOf(dateBottom, screenBottom)
        val weatherVisible = weather.visibility != GONE
        if (weatherVisible) {
            val centered = alignment == Gravity.CENTER_HORIZONTAL
            val params = weather.layoutParams as LayoutParams
            params.topMargin = (if (centered) headerBottom else screenBottom) + (4 * density).roundToInt()
            params.gravity = Gravity.TOP or side
            // Align with the screen-time text inside its padded touch target.
            params.marginStart = screenTimeParams.marginStart + screenTime.paddingStart
            params.marginEnd = screenTimeParams.marginEnd + screenTime.paddingEnd
            params.resolveLayoutDirection(layoutDirection)
            weather.gravity = side
            weatherDetails.gravity = side
            val width = (MeasureSpec.getSize(widthMeasureSpec) - params.marginStart - params.marginEnd)
                .coerceAtLeast(0)
            val maxWidth = if (centered) width else width / 2
            if (temperature.maxWidth != maxWidth) temperature.maxWidth = maxWidth
            if (weatherDetails.maxWidth != maxWidth) weatherDetails.maxWidth = maxWidth
            headerBottom = maxOf(headerBottom, measureBottom(weather))
        }

        // An empty calendar is INVISIBLE and takes the same space as an event.
        val calendarEnabled = calendar.visibility != GONE
        if (calendarEnabled) {
            val params = calendar.layoutParams as LayoutParams
            params.topMargin = headerBottom + margin
            headerBottom = params.topMargin + params.height
        }

        (apps.layoutParams as LayoutParams).topMargin = if (weatherVisible || calendarEnabled) {
            (headerBottom + margin - apps.paddingTop).coerceAtLeast(0)
        } else 0
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
