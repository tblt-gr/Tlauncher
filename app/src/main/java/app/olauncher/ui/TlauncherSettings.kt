package app.olauncher.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import app.olauncher.R
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentSettingsBinding
import app.olauncher.helper.dpToPx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal class TlauncherSettings(
    private val fragment: SettingsFragment,
    private val binding: FragmentSettingsBinding,
    private val requestCalendarPermission: () -> Unit,
    private val openCalendarFile: () -> Unit,
    private val openWeatherAppPicker: () -> Unit,
) {
    private val context = binding.root.context
    private val prefs = Prefs(context)
    private var citySearch: AlertDialog? = null
    private var cityPicker: AlertDialog? = null
    private var weatherAppDialog: AlertDialog? = null
    private var calendarCheck: Job? = null
    private var calendarSources: AlertDialog? = null
    private var calendarDisplayDialog: AlertDialog? = null

    init {
        binding.weatherCityRow.setOnClickListener { showCitySearch() }
        binding.weatherAppRow.setOnClickListener { chooseWeatherApp() }
        binding.weatherMinMax.setOnCheckedChangeListener { _, checked -> ExtrasStore.setMinMax(context, checked) }
        binding.calendarSourceRow.setOnClickListener { showCalendarSources() }
        (binding.calendarDisplay.parent as View).setOnClickListener { showCalendarDisplay() }
        (binding.calendarInterval.parent as View).setOnClickListener { showCalendarInterval() }
        binding.calendarEnabled.setOnClickListener {
            val checked = binding.calendarEnabled.isChecked
            if (checked && !ExtrasStore.canReadCalendar(context)) {
                render()
                requestCalendarPermission()
            } else {
                ExtrasStore.setCalendar(context, checked)
                render()
            }
        }
        render()
    }

    fun render() {
        val city = ExtrasStore.city(context)
        binding.weatherCity.text = city?.label ?: context.getString(R.string.tl_off)
        binding.weatherMinMax.isChecked = ExtrasStore.minMax(context)
        binding.weatherApp.text = prefs.weatherApp?.let { prefs.getAppRenameLabel(it.packageName).ifBlank { it.label } }
            ?: context.getString(R.string.tl_weather_app_none)
        renderCalendarDisplay()
        val hasCalendarPermission = ExtrasStore.canReadCalendar(context)
        val calendarEnabled = ExtrasStore.calendar(context) && hasCalendarPermission
        binding.calendarEnabled.isChecked = calendarEnabled
        calendarCheck?.cancel()
        val file = ExtrasStore.calendarFile(context)
        binding.calendarHint.setText(when {
            !hasCalendarPermission -> R.string.tl_calendar_access_needed
            file != null -> R.string.tl_calendar_snapshot
            else -> R.string.tl_calendar_fossify_local
        })
        binding.calendarHint.isVisible = !hasCalendarPermission || calendarEnabled
        binding.calendarSource.text = if (file == null) context.getString(R.string.tl_android_calendars)
        else ExtrasStore.calendarFileName(context) ?: context.getString(R.string.tl_calendar_file)
        val selected = ExtrasStore.selectedCalendar(context)
        if (file == null && (calendarEnabled || selected != null)) {
            calendarCheck = fragment.viewLifecycleOwner.lifecycleScope.launch {
                val calendars = androidCalendars()
                val chosen = calendars.firstOrNull { it.id == selected }
                if (chosen != null) binding.calendarSource.text = chosen.name
                if (calendarEnabled && selected == null && calendars.none { it.visible }) {
                    binding.calendarHint.setText(R.string.tl_no_visible_calendars)
                    binding.calendarHint.isVisible = true
                } else if (calendarEnabled && selected != null && chosen == null) {
                    binding.calendarHint.setText(R.string.tl_calendar_unavailable)
                    binding.calendarHint.isVisible = true
                }
            }
        }
    }

    private fun renderCalendarDisplay() {
        val showAll = ExtrasStore.showAllEvents(context)
        binding.calendarDisplay.setText(if (showAll) R.string.tl_calendar_all else R.string.tl_calendar_rotate)
        (binding.calendarInterval.parent as View).isVisible = !showAll
        binding.calendarInterval.text = context.getString(
            R.string.tl_calendar_seconds, ExtrasStore.calendarRotationSeconds(context)
        )
    }

    private fun showCalendarDisplay() {
        val modes = arrayOf(context.getString(R.string.tl_calendar_rotate), context.getString(R.string.tl_calendar_all))
        calendarDisplayDialog?.dismiss()
        calendarDisplayDialog = AlertDialog.Builder(context)
            .setTitle(R.string.tl_calendar_display)
            .setSingleChoiceItems(modes, if (ExtrasStore.showAllEvents(context)) 1 else 0) { dialog, selected ->
                ExtrasStore.setShowAllEvents(context, selected == 1)
                renderCalendarDisplay()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCalendarInterval() {
        val container = LinearLayout(context).apply { setPadding(24.dpToPx(), 0, 24.dpToPx(), 0) }
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setText(ExtrasStore.calendarRotationSeconds(context).toString())
            selectAll()
        }
        container.addView(input, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        calendarDisplayDialog?.dismiss()
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.tl_calendar_interval)
            .setView(container)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        calendarDisplayDialog = dialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val seconds = input.text.toString().toIntOrNull()
            if (seconds == null || seconds !in CALENDAR_ROTATION_SECONDS) {
                input.error = context.getString(
                    R.string.tl_calendar_interval_error,
                    CALENDAR_ROTATION_SECONDS.first,
                    CALENDAR_ROTATION_SECONDS.last,
                )
            } else {
                ExtrasStore.setCalendarRotationSeconds(context, seconds)
                renderCalendarDisplay()
                dialog.dismiss()
            }
        }
    }

    private suspend fun androidCalendars(): List<AndroidCalendar> = withContext(Dispatchers.IO) {
        runCatching { CalendarRepository.calendars(context) }.getOrDefault(emptyList())
    }

    private fun showCalendarSources() {
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val calendars = androidCalendars()
            val choices = listOf(context.getString(R.string.tl_android_calendars)) +
                calendars.map { it.name } + context.getString(R.string.tl_pick_calendar_file)
            calendarSources?.dismiss()
            calendarSources = AlertDialog.Builder(context)
                .setTitle(R.string.tl_calendar_source)
                .setItems(choices.toTypedArray()) { _, which ->
                    if (which == choices.lastIndex) {
                        openCalendarFile()
                    } else {
                        ExtrasStore.selectCalendar(context, id = calendars.getOrNull(which - 1)?.id)
                        render()
                        if (!CalendarRepository.permitted(context)) requestCalendarPermission()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    fun importCalendar(uri: Uri) {
        binding.calendarSourceRow.isEnabled = false
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    val input = resolver.openInputStream(uri) ?: error("iCalendar file unavailable")
                    input.use { IcsCalendar.today(it, System.currentTimeMillis(), context.getString(R.string.tl_untitled)) }
                    runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    }.getOrNull()
                }
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ExtrasStore.selectCalendar(context, file = uri, name = name)
                render()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                binding.calendarHint.setText(R.string.tl_calendar_file_error)
                binding.calendarHint.isVisible = true
            } finally {
                binding.calendarSourceRow.isEnabled = true
            }
        }
    }

    private fun chooseWeatherApp() {
        if (prefs.weatherApp == null) {
            openWeatherAppPicker()
            return
        }
        weatherAppDialog?.dismiss()
        weatherAppDialog = AlertDialog.Builder(context)
            .setTitle(R.string.tl_weather_app)
            .setPositiveButton(R.string.tl_weather_app_choose) { _, _ -> openWeatherAppPicker() }
            .setNeutralButton(R.string.tl_weather_app_none) { _, _ ->
                prefs.weatherApp = null
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCitySearch() {
        val group = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dpToPx(), 8.dpToPx(), 24.dpToPx(), 0)
        }
        val input = EditText(context).apply {
            hint = context.getString(R.string.tl_city)
            isSingleLine = true
        }
        val source = TextView(context).apply { setText(R.string.tl_source) }
        group.addView(input)
        group.addView(source)

        val builder = AlertDialog.Builder(context)
            .setTitle(R.string.tl_weather_city)
            .setView(group)
            .setPositiveButton(R.string.tl_search, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (ExtrasStore.city(context) != null) {
            builder.setNeutralButton(R.string.tl_disable) { _, _ ->
                ExtrasStore.setCity(context, null)
                render()
            }
        }
        val dialog = builder.create()
        citySearch = dialog
        dialog.setOnShowListener {
            val search = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            search.setOnClickListener {
                val query = input.text.toString().trim()
                if (query.length < 2) {
                    input.error = context.getString(R.string.tl_city)
                    return@setOnClickListener
                }
                search.isEnabled = false
                fragment.viewLifecycleOwner.lifecycleScope.launch {
                    val cities = try {
                        withContext(Dispatchers.IO) { WeatherRepository.cities(query, Locale.getDefault().language) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (!dialog.isShowing) return@launch
                    search.isEnabled = true
                    if (cities.isNullOrEmpty()) {
                        input.error = context.getString(if (cities == null) R.string.tl_network else R.string.tl_no_city)
                        return@launch
                    }
                    cityPicker = AlertDialog.Builder(context)
                        .setTitle(R.string.tl_choose)
                        .setItems(cities.map { it.label }.toTypedArray()) { _, which ->
                            ExtrasStore.setCity(context, cities[which])
                            render()
                            dialog.dismiss()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
        }
        dialog.show()
    }

    fun close() {
        calendarCheck?.cancel()
        calendarSources?.dismiss()
        calendarDisplayDialog?.dismiss()
        weatherAppDialog?.dismiss()
        cityPicker?.dismiss()
        citySearch?.dismiss()
    }
}
