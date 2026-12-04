package app.olauncher.ui

import android.Manifest
import android.content.Context
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import app.olauncher.R
import java.util.Locale
import kotlin.concurrent.thread

internal object TlauncherSettings {
    fun install(fragment: SettingsFragment, parent: LinearLayout) {
        val c=fragment.requireContext()
        val section=LinearLayout(c).apply {
            orientation=LinearLayout.VERTICAL
            val p=(24*resources.displayMetrics.density).toInt()
            setPadding(p,p/2,p,p/2)
        }
        fun row():TextView=TextView(c,null,0,R.style.TextSmall).apply {
            val p=(12*resources.displayMetrics.density).toInt()
            setPadding(0,p,0,p)
            isClickable=true;isFocusable=true
            section.addView(this,LinearLayout.LayoutParams(-1,-2))
        }
        val weather=row()
        val calendar=row()
        fun refresh() {
            weather.text=c.getString(R.string.tl_weather)+" - "+(ExtrasStore.city(c)?.label?:c.getString(R.string.tl_off))
            calendar.text=c.getString(R.string.tl_calendar)+" - "+c.getString(if(ExtrasStore.calendar(c))R.string.tl_on else R.string.tl_off)
        }
        refresh()
        weather.setOnClickListener{ weatherDialog(fragment){refresh()} }
        calendar.setOnClickListener {
            val enabled=ExtrasStore.calendar(c)
            AlertDialog.Builder(c).setTitle(R.string.tl_calendar)
                .setMultiChoiceItems(arrayOf(c.getString(R.string.tl_calendar_enable)),booleanArrayOf(enabled)){_,_,checked->
                    ExtrasStore.setCalendar(c,checked)
                    if(checked && !CalendarRepository.permitted(c))fragment.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR),601)
                    refresh()
                }.setPositiveButton(android.R.string.ok,null).show()
        }
        parent.addView(section,1)
    }
    private fun weatherDialog(fragment:SettingsFragment,changed:()->Unit) {
        val c=fragment.requireContext()
        val group=LinearLayout(c).apply {
            orientation=LinearLayout.VERTICAL
            val p=(24*resources.displayMetrics.density).toInt()
            setPadding(p,p/2,p,p/2)
        }
        val input=EditText(c).apply { hint=c.getString(R.string.tl_city);isSingleLine=true }
        val minMax=CheckBox(c).apply { setText(R.string.tl_minmax);isChecked=ExtrasStore.minMax(c) }
        val source=TextView(c).apply { setText(R.string.tl_source) }
        group.addView(input);group.addView(minMax);group.addView(source)
        minMax.setOnCheckedChangeListener{_,checked->ExtrasStore.setMinMax(c,checked);changed()}
        val dialog=AlertDialog.Builder(c).setTitle(R.string.tl_weather).setView(group)
            .setPositiveButton(R.string.tl_search,null)
            .setNeutralButton(R.string.tl_disable){_,_->ExtrasStore.setCity(c,null);changed()}
            .setNegativeButton(android.R.string.cancel,null).create()
        dialog.setOnShowListener {
            val search=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            search.setOnClickListener {
                val query=input.text.toString().trim()
                if(query.length<2){input.error=c.getString(R.string.tl_city);return@setOnClickListener}
                search.isEnabled=false
                thread {
                    val result=runCatching{WeatherRepository.cities(query,Locale.getDefault().language)}
                    fragment.activity?.runOnUiThread {
                        if(!fragment.isAdded||!dialog.isShowing)return@runOnUiThread
                        search.isEnabled=true
                        val cities=result.getOrNull()
                        if(cities==null){Toast.makeText(c,R.string.tl_network,Toast.LENGTH_SHORT).show();return@runOnUiThread}
                        if(cities.isEmpty()){input.error=c.getString(R.string.tl_no_city);return@runOnUiThread}
                        AlertDialog.Builder(c).setTitle(R.string.tl_choose)
                            .setItems(cities.map{it.label}.toTypedArray()){_,which->
                                ExtrasStore.setCity(c,cities[which]);changed();dialog.dismiss()
                            }.setNegativeButton(android.R.string.cancel,null).show()
                    }
                }
            }
        }
        dialog.show()
    }
}
