package app.olauncher.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.olauncher.R
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentHomeBinding
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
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
            "&current=temperature_2m,weather_code&daily=temperature_2m_min,temperature_2m_max&timezone=auto&forecast_days=1")
    fun label(c: Context, json: JSONObject): String {
        val current = json.getJSONObject("current")
        val temp = current.getDouble("temperature_2m").roundToInt()
        val condition = when(current.getInt("weather_code")) {
            0 -> R.string.tl_clear
            1,2 -> R.string.tl_partly
            3 -> R.string.tl_cloud
            45,48 -> R.string.tl_fog
            in 51..57 -> R.string.tl_drizzle
            in 61..67, in 80..82 -> R.string.tl_rain
            in 71..77,85,86 -> R.string.tl_snow
            in 95..99 -> R.string.tl_storm
            else -> R.string.tl_unknown
        }
        var result = "$temp°C · "+c.getString(condition)
        if (ExtrasStore.minMax(c)) {
            val daily=json.optJSONObject("daily")
            val min=daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
            val max=daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
            if (min != null && max != null && min.isFinite() && max.isFinite()) result += "\n"+min.roundToInt()+"° / "+max.roundToInt()+"°"
        }
        if (System.currentTimeMillis()-ExtrasStore.weatherAt(c)>60*60*1000L) result += "\n"+c.getString(R.string.tl_cached)
        return result
    }
}

internal data class DayEvent(val id: Long,val begin: Long,val end: Long,val title: String,val allDay: Boolean) {
    fun ongoing(now: Long) = !allDay && begin <= now && end > now
}
internal object CalendarRepository {
    fun permitted(c: Context) = ContextCompat.checkSelfPermission(c,Manifest.permission.READ_CALENDAR)==PackageManager.PERMISSION_GRANTED
    fun today(c: Context): List<DayEvent> {
        if (!permitted(c)) return emptyList()
        val local = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
        }
        val start = local.timeInMillis
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear();set(local.get(Calendar.YEAR),local.get(Calendar.MONTH),local.get(Calendar.DAY_OF_MONTH))
        }
        val utcStart=utc.timeInMillis
        utc.add(Calendar.DAY_OF_MONTH,1)
        val utcEnd=utc.timeInMillis
        local.add(Calendar.DAY_OF_MONTH,1)
        val end=local.timeInMillis
        val uri=CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this,minOf(start,utcStart))
            ContentUris.appendId(this,maxOf(end,utcEnd))
        }.build()
        val columns=arrayOf("event_id","begin","end","title","allDay","eventStatus")
        val now=System.currentTimeMillis()
        val events=mutableListOf<DayEvent>()
        c.contentResolver.query(uri,columns,"visible=1",null,"begin ASC")?.use { cursor ->
            while(cursor.moveToNext()) {
                if (!cursor.isNull(5) && cursor.getInt(5)==CalendarContract.Events.STATUS_CANCELED) continue
                val b=cursor.getLong(1);val e=cursor.getLong(2);val all=cursor.getInt(4)!=0
                val include=if(all) b<utcEnd && e>utcStart else b<end && e>start && e>now
                if(include) events.add(DayEvent(cursor.getLong(0),b,e,cursor.getString(3)?.takeIf{it.isNotBlank()}?:c.getString(R.string.tl_untitled),all))
            }
        }
        return events.distinctBy{it.id to it.begin}.sortedWith(compareBy<DayEvent>{if(it.ongoing(now))0 else if(it.allDay)1 else 2}.thenBy{it.begin})
    }
    fun open(c: Context,event: DayEvent) {
        val uri=ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,event.id)
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW,uri).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,event.begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,event.end))
        } catch (_: Exception) { Toast.makeText(c,R.string.tl_open_error,Toast.LENGTH_SHORT).show() }
    }
}

internal class HomeExtras(private val b: FragmentHomeBinding,private val prefs: Prefs) {
    private val context=b.root.context
    private val appContext=context.applicationContext
    private val handler=Handler(Looper.getMainLooper())
    private val executor=Executors.newSingleThreadExecutor()
    private var active=false
    private var generation=0
    private var busy=false
    private var lastAttempt=0L
    private var events=emptyList<DayEvent>()
    private var index=0
    private var x=0f
    private var y=0f
    private var lastChange=0L
    private val basePadding=b.homeAppsLayout.paddingTop
    private val layoutListener=View.OnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> position() }
    private val tick=object:Runnable {
        override fun run() {
            if(!active)return
            refresh()
            handler.postDelayed(this,30_000L)
        }
    }
    init {
        b.root.addOnLayoutChangeListener(layoutListener)
        b.dateTimeLayout.addOnLayoutChangeListener(layoutListener)
        b.tvScreenTime.addOnLayoutChangeListener(layoutListener)
        b.tlWeather.addOnLayoutChangeListener(layoutListener)
        b.tlCalendar.addOnLayoutChangeListener(layoutListener)
        b.tlCalendar.setOnClickListener { events.getOrNull(index)?.let { CalendarRepository.open(context,it) } }
        b.tlCalendar.setOnTouchListener { v,event ->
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
        if(active)return
        active=true;generation++;lastAttempt=0L;events=emptyList();index=0
        showWeather();renderEvent()
        handler.post(tick)
    }
    fun stop() { active=false;generation++;handler.removeCallbacksAndMessages(null);busy=false }
    fun close() {
        stop()
        executor.shutdownNow()
        b.root.removeOnLayoutChangeListener(layoutListener)
        b.dateTimeLayout.removeOnLayoutChangeListener(layoutListener)
        b.tvScreenTime.removeOnLayoutChangeListener(layoutListener)
        b.tlWeather.removeOnLayoutChangeListener(layoutListener)
        b.tlCalendar.removeOnLayoutChangeListener(layoutListener)
    }
    private fun refresh() {
        if(busy)return
        busy=true
        val token=generation
        val city=ExtrasStore.city(appContext)
        val now=System.currentTimeMillis()
        val due=city!=null && now-ExtrasStore.weatherAt(appContext)>=30*60*1000L && now-lastAttempt>=5*60*1000L
        if(due)lastAttempt=now
        executor.execute {
            val next=if(ExtrasStore.calendar(appContext))runCatching{CalendarRepository.today(appContext)}.getOrDefault(emptyList())else emptyList()
            handler.post {
                if(active && token==generation) {
                    val current=events.getOrNull(index)
                    val newlyOngoing=next.firstOrNull{it.ongoing(now)&&events.none{old->old.id==it.id&&old.begin==it.begin&&old.ongoing(now-30_000L)}}
                    events=next
                    val retained=events.indexOfFirst{current != null && it.id==current.id && it.begin==current.begin}
                    index=when {
                        newlyOngoing!=null -> events.indexOf(newlyOngoing)
                        retained>=0 && now-lastChange>=30_000L && events.isNotEmpty() -> (retained+1)%events.size
                        retained>=0 -> retained
                        else -> 0
                    }
                    if(current!=events.getOrNull(index))lastChange=now
                    renderEvent()
                }
            }
            if(due && city!=null)runCatching{WeatherRepository.fetch(city)}.onSuccess{ExtrasStore.saveWeather(appContext,city,it)}
            handler.post { if(active&&token==generation){busy=false;showWeather()} }
        }
    }
    private fun showWeather() {
        val data=if(ExtrasStore.city(context)!=null)ExtrasStore.weather(context)else null
        val label=data?.let{runCatching{WeatherRepository.label(context,it)}.getOrNull()}
        b.tlWeather.text=label.orEmpty()
        b.tlWeather.contentDescription=label?.let{it+". "+context.getString(R.string.tl_source)}
        b.tlWeather.visibility=if(label==null)View.GONE else View.VISIBLE
        position()
    }
    private fun advance(step:Int) {
        if(events.isEmpty())return
        index=(index+step+events.size)%events.size
        lastChange=System.currentTimeMillis()
        renderEvent()
    }
    private fun renderEvent() {
        val event=events.getOrNull(index)
        b.tlCalendar.visibility=if(event==null)View.GONE else View.VISIBLE
        b.tlCalendar.text=event?.let{
            val time=if(it.allDay)context.getString(R.string.tl_all_day)else DateFormat.getTimeFormat(context).format(Date(it.begin))
            "$time - "+it.title
        }.orEmpty()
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
        val end=if(b.tlCalendar.visibility==View.VISIBLE)eventTop+maxOf(b.tlCalendar.measuredHeight,dp(32))else headerBottom
        val padding=if(b.tlWeather.visibility==View.VISIBLE||b.tlCalendar.visibility==View.VISIBLE)maxOf(basePadding,end+dp(8))else basePadding
        if(b.homeAppsLayout.paddingTop!=padding)b.homeAppsLayout.setPadding(b.homeAppsLayout.paddingLeft,padding,b.homeAppsLayout.paddingRight,b.homeAppsLayout.paddingBottom)
    }
    private fun place(view:View,top:Int,gravity:Int,margin:Int) {
        val lp=view.layoutParams as FrameLayout.LayoutParams
        if(lp.topMargin==top && lp.gravity==(Gravity.TOP or gravity) && lp.marginStart==margin && lp.marginEnd==margin)return
        lp.topMargin=top;lp.gravity=Gravity.TOP or gravity;lp.marginStart=margin;lp.marginEnd=margin
        view.layoutParams=lp
    }
}
