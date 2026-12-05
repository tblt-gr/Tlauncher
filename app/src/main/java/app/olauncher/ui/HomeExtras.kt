package app.olauncher.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import app.olauncher.R
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentHomeBinding
import app.olauncher.helper.getColorFromAttr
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
    private fun prefs(c: Context) = c.getSharedPreferences("tlauncher_extras", Context.MODE_PRIVATE)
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
        val text = buildString {
            append(context.getString(R.string.tl_temperature, current.getDouble("temperature_2m").roundToInt()))
            if (ExtrasStore.minMax(context)) {
                val daily = json.optJSONObject("daily")
                val low = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
                val high = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
                if (low != null && high != null && low.isFinite() && high.isFinite()) {
                    appendLine()
                    append(context.getString(R.string.tl_minmax_values, low.roundToInt(), high.roundToInt()))
                }
            }
            if (System.currentTimeMillis() - ExtrasStore.weatherAt(context) > 60 * 60 * 1000L) {
                appendLine()
                append(context.getString(R.string.tl_cached))
            }
        }
        return WeatherDisplay(text, condition)
    }
}

internal data class WeatherDisplay(val text: String, val condition: WeatherCondition)

internal class HomeExtras(private val b: FragmentHomeBinding,private val prefs: Prefs) {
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
    private var lastChange = 0L
    private val basePadding = b.homeAppsLayout.paddingTop
    private val calendarHeight = b.tlCalendar.run {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * 0.9f)
        val metrics = paint.fontMetricsInt
        val slotHeight = maxOf(minHeight, metrics.bottom - metrics.top + paddingTop + paddingBottom)
        layoutParams = layoutParams.apply { height = slotHeight }
        slotHeight
    }
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position() }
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
            handler.postDelayed(this, CALENDAR_POLL_INTERVAL)
        }
    }
    init {
        TextViewCompat.setCompoundDrawableTintList(
            b.tlWeather, ColorStateList.valueOf(context.getColorFromAttr(R.attr.primaryColor))
        )
        b.root.addOnLayoutChangeListener(layoutListener)
        b.dateTimeLayout.addOnLayoutChangeListener(layoutListener)
        b.tvScreenTime.addOnLayoutChangeListener(layoutListener)
        b.tlWeather.addOnLayoutChangeListener(layoutListener)
        b.tlCalendar.addOnLayoutChangeListener(layoutListener)
        b.tlCalendar.setOnClickListener { events.getOrNull(index)?.let { CalendarRepository.open(context,it) } }
        b.tlCalendar.setOnTouchListener { v,event ->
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
        b.root.removeOnLayoutChangeListener(layoutListener)
        b.dateTimeLayout.removeOnLayoutChangeListener(layoutListener)
        b.tvScreenTime.removeOnLayoutChangeListener(layoutListener)
        b.tlWeather.removeOnLayoutChangeListener(layoutListener)
        b.tlCalendar.removeOnLayoutChangeListener(layoutListener)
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
                index = next.calendarEventIndex(events, index, now, lastCalendarRefresh, lastChange)
                events = next
                lastCalendarRefresh = now
                if (current?.sameOccurrenceAs(events.getOrNull(index)) != true) lastChange = now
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

    private fun refreshWeather() {
        if (weatherRefreshing) return
        val city = ExtrasStore.city(appContext) ?: return
        val now = System.currentTimeMillis()
        if (now - ExtrasStore.weatherAt(appContext) < 30 * 60 * 1000L || now - lastAttempt < 5 * 60 * 1000L) return
        weatherRefreshing = true
        lastAttempt = now
        val token = generation
        weatherExecutor.execute {
            runCatching { WeatherRepository.fetch(city) }.onSuccess { ExtrasStore.saveWeather(appContext, city, it) }
            handler.post {
                if (active && token == generation) {
                    weatherRefreshing = false
                    showWeather()
                }
            }
        }
    }

    private fun showWeather() {
        val data = if (ExtrasStore.city(context) != null) ExtrasStore.weather(context) else null
        val display = data?.let { runCatching { WeatherRepository.display(context, it) }.getOrNull() }
        b.tlWeather.apply {
            text = display?.text.orEmpty()
            setCompoundDrawablesWithIntrinsicBounds(0, 0, display?.condition?.icon ?: 0, 0)
            contentDescription = display?.let { context.getString(it.condition.description) + ". " + it.text }
            visibility = if (display == null) View.GONE else View.VISIBLE
        }
        position()
    }
    private fun advance(step:Int) {
        if(events.isEmpty())return
        index=(index+step+events.size)%events.size
        lastChange=System.currentTimeMillis()
        renderEvent()
    }
    private fun renderEvent() {
        val enabled = ExtrasStore.calendar(context)
        val permitted = enabled && ExtrasStore.canReadCalendar(context)
        val event = if (permitted) events.getOrNull(index) else null
        b.tlCalendar.apply {
            isClickable = event?.canOpen == true
            isFocusable = event?.canOpen == true
            text = when {
                !enabled -> null
                !permitted -> context.getString(R.string.tl_calendar_access_needed)
                calendarFailed -> context.getString(R.string.tl_calendar_unavailable)
                event == null -> null
                else -> {
                    val time = if (event.allDay) context.getString(R.string.tl_all_day)
                    else DateFormat.getTimeFormat(context).format(Date(event.begin))
                    context.getString(R.string.tl_event_with_time, time, event.title)
                }
            }
            visibility = when {
                !enabled -> View.GONE
                text.isNullOrEmpty() -> View.INVISIBLE
                else -> View.VISIBLE
            }
        }
        position()
    }
    private fun position() {
        if(b.root.width==0)return
        val density=context.resources.displayMetrics.density
        fun dp(n:Int)=(n*density).roundToInt()
        val dateBottom=if(b.dateTimeLayout.visibility==View.VISIBLE)b.dateTimeLayout.bottom else dp(56)
        val screenVisible=b.tvScreenTime.visibility==View.VISIBLE
        val screenBottom=if(screenVisible)b.tvScreenTime.bottom else dp(56)
        val center=prefs.homeAlignment==Gravity.CENTER || prefs.homeAlignment==Gravity.CENTER_HORIZONTAL
        val weatherTop=if(center)maxOf(dateBottom,screenBottom)+dp(4)else screenBottom+dp(4)
        val weatherGravity=if(prefs.homeAlignment==Gravity.END)Gravity.START else Gravity.END
        b.tlWeather.maxWidth=if(center)(b.root.width-dp(48)).coerceAtLeast(0)else ((b.root.width-dp(48))/2).coerceAtLeast(0)
        place(b.tlWeather,weatherTop,weatherGravity,dp(24))
        val weatherBottom=if(b.tlWeather.visibility==View.VISIBLE)weatherTop+b.tlWeather.measuredHeight else 0
        val headerBottom=maxOf(dateBottom,screenBottom,weatherBottom)
        val eventTop=headerBottom+dp(8)
        place(b.tlCalendar,eventTop,Gravity.START,dp(24))
        val calendarReserved = b.tlCalendar.visibility != View.GONE
        val end = if (calendarReserved) eventTop + calendarHeight else headerBottom
        val padding = if (b.tlWeather.visibility == View.VISIBLE || calendarReserved)
            maxOf(basePadding, end + dp(8))
        else basePadding
        if(b.homeAppsLayout.paddingTop!=padding)b.homeAppsLayout.setPadding(b.homeAppsLayout.paddingLeft,padding,b.homeAppsLayout.paddingRight,b.homeAppsLayout.paddingBottom)
    }
    private fun place(view:View,top:Int,gravity:Int,margin:Int) {
        val lp=view.layoutParams as FrameLayout.LayoutParams
        if(lp.topMargin==top && lp.gravity==(Gravity.TOP or gravity) && lp.marginStart==margin && lp.marginEnd==margin)return
        lp.topMargin=top;lp.gravity=Gravity.TOP or gravity;lp.marginStart=margin;lp.marginEnd=margin
        view.layoutParams=lp
    }
}
