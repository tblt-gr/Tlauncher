package app.olauncher.ui

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.olauncher.R
import app.olauncher.databinding.FragmentHomeBinding
import app.olauncher.helper.showToast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class WeatherCity(val label: String, val lat: Double, val lon: Double)
internal object ExtrasStore {
    const val FILE_NAME = "tlauncher_extras"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    fun city(c: Context): WeatherCity? = try {
        val j = JSONObject(prefs(c).getString("city", "") ?: "")
        WeatherCity(j.getString("label"), j.getDouble("lat"), j.getDouble("lon"))
    } catch (_: Exception) { null }
    fun setCity(c: Context, city: WeatherCity?) {
        val editor = prefs(c).edit().remove("weather").remove("weather_at")
        if (city == null) editor.remove("city")
        else editor.putString("city", JSONObject().put("label",city.label).put("lat",city.lat).put("lon",city.lon).toString())
        editor.apply()
    }
    fun minMax(c: Context) = prefs(c).getBoolean("minmax", false)
    fun setMinMax(c: Context, value: Boolean) { prefs(c).edit().putBoolean("minmax",value).apply() }
    fun showAllEvents(c: Context) = prefs(c).getBoolean("calendar_show_all", false)
    fun setShowAllEvents(c: Context, value: Boolean) { prefs(c).edit().putBoolean("calendar_show_all", value).apply() }
    fun calendarRotationSeconds(c: Context) = prefs(c)
        .getInt("calendar_rotation_seconds", DEFAULT_CALENDAR_ROTATION_SECONDS).coerceIn(CALENDAR_ROTATION_SECONDS)
    fun setCalendarRotationSeconds(c: Context, seconds: Int) {
        prefs(c).edit().putInt("calendar_rotation_seconds", seconds).apply()
    }

    fun calendar(c: Context) = prefs(c).getBoolean("calendar", false)
    fun setCalendar(c: Context, value: Boolean) { prefs(c).edit().putBoolean("calendar",value).apply() }
    fun selectedCalendar(c: Context) = prefs(c).getLong("calendar_id", -1L).takeIf { it >= 0L }
    fun calendarFile(c: Context): Uri? = prefs(c).getString("calendar_file", null)?.let(Uri::parse)
    fun calendarFileName(c: Context): String? = prefs(c).getString("calendar_file_name", null)

    fun selectCalendar(c: Context, id: Long? = null, file: Uri? = null, name: String? = null) {
        val previous = calendarFile(c)
        val editor = prefs(c).edit()
            .putString("calendar_file", file?.toString())
            .putString("calendar_file_name", name)
            .putBoolean("calendar", file != null || CalendarRepository.permitted(c))
        if (id == null) editor.remove("calendar_id") else editor.putLong("calendar_id", id)
        editor.apply()
        if (previous != null && previous != file) {
            runCatching { c.contentResolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    fun canReadCalendar(c: Context) = calendarFile(c) != null || CalendarRepository.permitted(c)
    fun weather(c: Context): JSONObject? = try {
        JSONObject(prefs(c).getString("weather","") ?: "")
    } catch (_: Exception) { null }
    fun weatherAt(c: Context) = prefs(c).getLong("weather_at",0)
    fun saveWeather(c: Context, city: WeatherCity, json: JSONObject) {
        if (ExtrasStore.city(c) == city) prefs(c).edit().putString("weather",json.toString())
            .putLong("weather_at",System.currentTimeMillis()).apply()
    }
}

internal object WeatherRepository {
    private fun get(url: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        try {
            if (conn.responseCode != 200) error("Weather HTTP "+conn.responseCode)
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally { conn.disconnect() }
    }
    fun cities(query: String, language: String): List<WeatherCity> {
        val encoded = URLEncoder.encode(query,"UTF-8")
        val lang = URLEncoder.encode(language,"UTF-8")
        val results = get("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=10&language=$lang&format=json").optJSONArray("results")
            ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val j = results.getJSONObject(i)
            val label = listOf(j.optString("name"),j.optString("admin1"),j.optString("country")).filter { it.isNotBlank() }.distinct().joinToString(", ")
            val lat=j.optDouble("latitude")
            val lon=j.optDouble("longitude")
            if (lat.isFinite() && lon.isFinite()) WeatherCity(label,lat,lon) else null
        }
    }
    fun fetch(city: WeatherCity): JSONObject =
        get("https://api.open-meteo.com/v1/forecast?latitude="+city.lat+"&longitude="+city.lon+
            "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_min,temperature_2m_max&timezone=auto&forecast_days=1")
    fun display(context: Context, json: JSONObject): WeatherDisplay {
        val current = json.getJSONObject("current")
        val condition = WeatherCondition.fromCode(current.getInt("weather_code"), current.optInt("is_day", 1) == 1)
        val temperature = context.getString(R.string.tl_temperature, current.getDouble("temperature_2m").roundToInt())
        val details = if (ExtrasStore.minMax(context)) {
            val daily = json.optJSONObject("daily")
            val low = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
            val high = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
            if (low != null && high != null && low.isFinite() && high.isFinite()) {
                context.getString(R.string.tl_minmax_values, low.roundToInt(), high.roundToInt())
            } else null
        } else null
        return WeatherDisplay(temperature, details, condition)
    }
}

internal data class WeatherDisplay(val temperature: String, val details: String?, val condition: WeatherCondition)

internal class HomeExtras(private val b: FragmentHomeBinding) {
    private val context=b.root.context
    private val appContext=context.applicationContext
    private val handler=Handler(Looper.getMainLooper())
    private val calendarExecutor = Executors.newSingleThreadExecutor()
    private val weatherExecutor = Executors.newSingleThreadExecutor()
    private var active = false
    private var generation = 0
    private var weatherRefreshing = false
    private var lastAttempt = 0L
    private var calendarRefreshing = false
    private var calendarRefreshPending = false
    private var observingCalendar = false
    private var calendarScope: CalendarScope? = null
    private var lastCalendarRefresh = 0L
    private var events = emptyList<DayEvent>()
    private var calendarFailed = false
    // Accessed by the calendar executor. Re-read the selected file on resume or after midnight.
    private var fileCache: FileEvents? = null
    private var index = 0
    private var x = 0f
    private var y = 0f
    private var showAllEvents = false
    private var rotationInterval = DEFAULT_CALENDAR_ROTATION_SECONDS * 1000L
    private var lastRotation = 0L
    private var renderedEvents: List<DayEvent>? = null
    private val rotateEvent = Runnable { advance(1) }
    private val refreshFromProvider = Runnable { refreshCalendar() }
    private val calendarObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(refreshFromProvider)
            if (active) handler.postDelayed(refreshFromProvider, 400L)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            refreshCalendar()
            refreshWeather()
            updateWeatherControls()
            handler.postDelayed(this, CALENDAR_POLL_INTERVAL)
        }
    }
    init {
        with(b.weatherSlot) {
            tlWeatherDetails.setTextSize(TypedValue.COMPLEX_UNIT_PX, tlWeather.textSize * 0.67f)
            tlWeatherRefresh.setOnClickListener { refreshWeather(manual = true) }
        }
        with(b.calendarSlot) {
            tlCalendar.setTextSize(TypedValue.COMPLEX_UNIT_PX, tlCalendar.textSize * 0.82f)
            val metrics = tlCalendar.paint.fontMetricsInt
            root.layoutParams = root.layoutParams.apply {
                height = maxOf(height, metrics.bottom - metrics.top + tlCalendar.paddingTop + tlCalendar.paddingBottom)
            }
        }
        b.calendarSlot.tlCalendar.setOnClickListener {
            events.getOrNull(index)?.let { CalendarRepository.open(context, it) }
        }
        b.calendarSlot.tlCalendar.setOnTouchListener { v,event ->
            if (events.isEmpty()) return@setOnTouchListener false
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x=event.x;y=event.y;true }
                MotionEvent.ACTION_UP -> {
                    val dx=event.x-x;val dy=event.y-y
                    val threshold=48*context.resources.displayMetrics.density
                    if(abs(dx)>threshold && abs(dx)>abs(dy)) advance(if(dx<0)1 else -1)
                    else if(abs(dx)<threshold && abs(dy)<threshold)v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }
    fun start() {
        if (active) return
        active = true
        generation++
        lastAttempt = 0L
        showAllEvents = ExtrasStore.showAllEvents(context)
        rotationInterval = ExtrasStore.calendarRotationSeconds(context) * 1000L
        lastRotation = SystemClock.uptimeMillis()
        val scope = updateCalendarScope(System.currentTimeMillis())
        if (scope != null && scope.file == null && CalendarRepository.permitted(appContext)) {
            observingCalendar = runCatching {
                appContext.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, calendarObserver)
            }.isSuccess
        }
        showWeather()
        renderEvent()
        handler.post(tick)
    }

    fun stop() {
        active = false
        generation++
        if (observingCalendar) {
            appContext.contentResolver.unregisterContentObserver(calendarObserver)
            observingCalendar = false
        }
        handler.removeCallbacksAndMessages(null)
        calendarRefreshing = false
        calendarRefreshPending = false
        weatherRefreshing = false
    }

    fun close() {
        stop()
        calendarExecutor.shutdownNow()
        weatherExecutor.shutdownNow()
    }

    private data class CalendarScope(val file: Uri?, val id: Long?, val day: CalendarDay)

    private fun updateCalendarScope(now: Long): CalendarScope? {
        val scope = if (ExtrasStore.calendar(appContext)) {
            CalendarScope(ExtrasStore.calendarFile(appContext), ExtrasStore.selectedCalendar(appContext), CalendarDay.containing(now))
        } else null
        if (scope != calendarScope) {
            calendarScope = scope
            events = emptyList()
            index = 0
            lastCalendarRefresh = 0L
            calendarFailed = false
            renderEvent()
        }
        return scope
    }

    private fun refreshCalendar() {
        if (!active) return
        if (calendarRefreshing) {
            calendarRefreshPending = true
            return
        }
        val now = System.currentTimeMillis()
        val scope = updateCalendarScope(now) ?: return
        calendarRefreshing = true
        val token = generation
        calendarExecutor.execute {
            val result = runCatching { calendarEvents(scope, now, token) }
            handler.post {
                if (!active || token != generation) return@post
                calendarRefreshing = false
                calendarFailed = result.isFailure
                val next = result.getOrDefault(emptyList())
                val current = events.getOrNull(index)
                index = next.calendarEventIndex(events, index, now, lastCalendarRefresh)
                events = next
                lastCalendarRefresh = now
                if (current?.sameOccurrenceAs(events.getOrNull(index)) != true) lastRotation = SystemClock.uptimeMillis()
                renderEvent()
                if (calendarRefreshPending) {
                    calendarRefreshPending = false
                    refreshCalendar()
                }
            }
        }
    }

    private data class FileEvents(val scope: CalendarScope, val generation: Int, val events: List<DayEvent>)

    private fun calendarEvents(scope: CalendarScope, now: Long, token: Int): List<DayEvent> {
        val file = scope.file
        if (file == null) {
            return if (CalendarRepository.permitted(appContext))
                CalendarRepository.today(appContext, now, scope.id)
            else emptyList()
        }
        fileCache?.takeIf { it.scope == scope && it.generation == token }?.let { return it.events.orderedFor(now) }
        val input = appContext.contentResolver.openInputStream(file) ?: error("iCalendar file unavailable")
        val events = input.use { IcsCalendar.today(it, now, appContext.getString(R.string.tl_untitled)) }
        fileCache = FileEvents(scope, token, events)
        return events
    }

    private fun refreshWeather(manual: Boolean = false) {
        if (!active || weatherRefreshing) return
        val city = ExtrasStore.city(appContext) ?: return
        val now = System.currentTimeMillis()
        val cacheIsFresh = now - ExtrasStore.weatherAt(appContext) < 30 * 60 * 1000L
        if (!manual && (cacheIsFresh || now - lastAttempt < 5 * 60 * 1000L)) return
        weatherRefreshing = true
        lastAttempt = now
        updateWeatherControls()
        val token = generation
        weatherExecutor.execute {
            val result = runCatching { WeatherRepository.fetch(city) }
            result.onSuccess { ExtrasStore.saveWeather(appContext, city, it) }
            handler.post {
                if (active && token == generation) {
                    weatherRefreshing = false
                    showWeather()
                    if (manual && result.isFailure) context.showToast(R.string.tl_weather_refresh_error)
                }
            }
        }
    }

    private fun showWeather() {
        val data = if (ExtrasStore.city(context) != null) ExtrasStore.weather(context) else null
        val display = data?.let { runCatching { WeatherRepository.display(context, it) }.getOrNull() }
        with(b.weatherSlot) {
            tlWeather.text = display?.temperature
            tlWeatherIcon.setImageResource(display?.condition?.icon ?: 0)
            tlWeatherCurrent.contentDescription = display?.let {
                context.getString(it.condition.description) + ". " + it.temperature
            }
            tlWeatherDetails.text = display?.details
            tlWeatherDetails.visibility = if (display?.details == null) View.INVISIBLE else View.VISIBLE
            root.visibility = if (display == null) View.GONE else View.VISIBLE
        }
        updateWeatherControls()
    }

    private fun updateWeatherControls() = with(b.weatherSlot) {
        val stale = root.visibility == View.VISIBLE &&
            System.currentTimeMillis() - ExtrasStore.weatherAt(context) > 60 * 60 * 1000L
        tlWeatherRefresh.visibility = if (stale) View.VISIBLE else View.INVISIBLE
        tlWeatherRefresh.isEnabled = !weatherRefreshing
        tlWeatherRefresh.alpha = if (weatherRefreshing) 0.45f else 1f
        tlWeatherSecondary.visibility = if (stale || tlWeatherDetails.visibility == View.VISIBLE) View.VISIBLE else View.GONE
    }

    private fun advance(step: Int) {
        if (events.isEmpty()) return
        index = nextCalendarIndex(index, step, events.size)
        lastRotation = SystemClock.uptimeMillis()
        renderEvent()
    }

    private fun eventLabel(event: DayEvent): String =
        if (event.allDay) event.title else {
            val time = DateFormat.getTimeFormat(context).format(Date(event.begin))
            context.getString(R.string.tl_event_with_time, time, event.title)
        }

    private fun renderEvent() {
        val enabled = ExtrasStore.calendar(context)
        val permitted = enabled && ExtrasStore.canReadCalendar(context)
        val message = when {
            !enabled -> null
            !permitted -> context.getString(R.string.tl_calendar_access_needed)
            calendarFailed -> context.getString(R.string.tl_calendar_unavailable)
            else -> null
        }
        val hasEvents = permitted && !calendarFailed && events.isNotEmpty()
        val displayList = hasEvents && showAllEvents
        val event = if (hasEvents && !displayList) events.getOrNull(index) else null
        with(b.calendarSlot) {
            root.visibility = when {
                !enabled -> View.GONE
                message == null && !hasEvents -> View.INVISIBLE
                else -> View.VISIBLE
            }
            tlCalendar.visibility = if (displayList) View.GONE else View.VISIBLE
            tlCalendar.text = message ?: event?.let(::eventLabel)
            tlCalendar.isClickable = event?.canOpen == true
            tlCalendar.isFocusable = event?.canOpen == true
            tlCalendarScroll.visibility = if (displayList) View.VISIBLE else View.GONE
            if (displayList) renderEventList()
        }
        handler.removeCallbacks(rotateEvent)
        if (active && hasEvents && !displayList && events.size > 1) {
            handler.postAtTime(rotateEvent, lastRotation + rotationInterval)
        }
    }

    private fun renderEventList() {
        if (renderedEvents == events) return
        renderedEvents = events
        with(b.calendarSlot) {
            tlCalendarItems.removeAllViews()
            fun addLabel(label: String, event: DayEvent? = null) {
                val item = TextView(context).apply {
                    setTextAppearance(R.style.TextSmall)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, tlCalendar.textSize)
                    isSingleLine = true
                    gravity = Gravity.CENTER_VERTICAL
                    text = label
                    if (event?.canOpen == true) {
                        isFocusable = true
                        setOnClickListener { CalendarRepository.open(context, event) }
                    }
                }
                tlCalendarItems.addView(item, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ))
            }
            events.forEachIndexed { index, event ->
                if (index > 0) addLabel("\u00a0 | \u00a0")
                addLabel(eventLabel(event), event)
            }
        }
    }
}
