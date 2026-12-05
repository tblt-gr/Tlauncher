package app.olauncher.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import app.olauncher.ui.ExtrasStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal data class SettingsBackup(
    val launcher: Map<String, Any>,
    val widgets: Map<String, Any>,
)

internal object SettingsBackups {
    private const val FORMAT = "tlauncher.settings"
    private const val VERSION = 1
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val CALENDAR_FILE = "calendar_file"
    private const val CALENDAR_FILE_NAME = "calendar_file_name"

    private enum class Kind { BOOLEAN, INT, LONG, FLOAT, STRING, STRING_SET }

    private val internalLauncherKeys = setOf(
        "FIRST_OPEN", "FIRST_SETTINGS_OPEN", "FIRST_HIDE", "SHOW_HINT_COUNTER",
        "SCREEN_TIME_LAST_UPDATED", "LAUNCHER_RECREATE_TIMESTAMP", "HIDDEN_APPS_UPDATED",
        "FIRST_OPEN_TIME", "DAILY_WALLPAPER", "DAILY_WALLPAPER_URL",
    )
    private val launcherBooleans = setOf(
        "LOCK_MODE", "AUTO_SHOW_KEYBOARD", "HOME_BOTTOM_ALIGNMENT", "STATUS_BAR",
        "SWIPE_LEFT_ENABLED", "SWIPE_RIGHT_ENABLED", "BOLD_FONT", "HIDE_SET_DEFAULT_LAUNCHER",
        "HOME_BUTTON_SHOW_RECENTS",
    )
    private val launcherInts = setOf(
        "HOME_APPS_NUM", "HOME_ALIGNMENT", "HEADER_ALIGNMENT", "DRAWER_ALIGNMENT",
        "APP_LABEL_ALIGNMENT", "DATE_TIME_VISIBILITY", "APP_THEME",
    )
    private val shortcutFlags = Regex("IS_SHORTCUT_(?:[1-9]|10|SWIPE_LEFT|SWIPE_RIGHT)")
    private val widgetKinds = mapOf(
        "city" to Kind.STRING,
        "minmax" to Kind.BOOLEAN,
        "calendar" to Kind.BOOLEAN,
        "calendar_id" to Kind.LONG,
        CALENDAR_FILE to Kind.STRING,
        CALENDAR_FILE_NAME to Kind.STRING,
        "calendar_show_all" to Kind.BOOLEAN,
        "calendar_rotation_seconds" to Kind.INT,
    )

    private fun launcherKind(key: String): Kind? = when {
        key in internalLauncherKeys -> null
        key in launcherBooleans || shortcutFlags.matches(key) -> Kind.BOOLEAN
        key in launcherInts -> Kind.INT
        key == "TEXT_SIZE_SCALE" -> Kind.FLOAT
        key == "HIDDEN_APPS" -> Kind.STRING_SET
        else -> Kind.STRING // App assignments, package renames and shortcut renames.
    }

    private fun launcherPrefs(context: Context) =
        context.getSharedPreferences(Prefs.FILE_NAME, Context.MODE_PRIVATE)

    private fun widgetPrefs(context: Context) =
        context.getSharedPreferences(ExtrasStore.FILE_NAME, Context.MODE_PRIVATE)

    fun export(context: Context, uri: Uri) {
        val document = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("launcher", encode(launcherPrefs(context)) { launcherKind(it) != null })
            .put("widgets", encode(widgetPrefs(context), widgetKinds::containsKey))
        val bytes = document.toString(2).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES)
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Backup unavailable")
        output.use { it.write(bytes) }
    }

    fun read(context: Context, uri: Uri): SettingsBackup {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Backup unavailable")
        val document = input.use { JSONObject(readText(it)) }
        require(document.opt("format") == FORMAT && document.opt("version") == VERSION)
        return SettingsBackup(
            decode(document.getJSONObject("launcher"), ::launcherKind),
            decode(document.getJSONObject("widgets"), widgetKinds::get),
        )
    }

    // SharedPreferences are atomic per file. Roll back both stores if either write fails.
    @Synchronized
    fun restore(context: Context, backup: SettingsBackup): Boolean {
        val launcher = launcherPrefs(context)
        val widgets = widgetPrefs(context)
        val originalLauncher = launcher.all
        val originalWidgets = widgets.all
        val restoredWidgets = backup.widgets.toMutableMap()
        val previousFile = (originalWidgets[CALENDAR_FILE] as? String)?.let(Uri::parse)
        val selectedFile = (restoredWidgets[CALENDAR_FILE] as? String)?.let(Uri::parse)
        val selectFileAgain = selectedFile != null && !hasDocumentPermission(context, selectedFile)
        if (selectFileAgain) {
            restoredWidgets.remove(CALENDAR_FILE)
            restoredWidgets.remove(CALENDAR_FILE_NAME)
            restoredWidgets["calendar"] = false
        }

        val deviceSettings = originalLauncher.filterKeys(internalLauncherKeys::contains)
        try {
            if (!replace(launcher, deviceSettings + backup.launcher) || !replace(widgets, restoredWidgets)) {
                throw IOException("Settings could not be saved")
            }
        } catch (error: Exception) {
            runCatching { replace(launcher, originalLauncher) }
            runCatching { replace(widgets, originalWidgets) }
            throw error
        }

        if (previousFile != null && previousFile.toString() != restoredWidgets[CALENDAR_FILE]) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    previousFile,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        return selectFileAgain
    }

    private fun hasDocumentPermission(context: Context, uri: Uri): Boolean =
        uri.scheme == "content" && context.contentResolver.persistedUriPermissions.any {
            it.isReadPermission && it.uri == uri
        }

    private fun encode(preferences: SharedPreferences, include: (String) -> Boolean) = JSONObject().apply {
        preferences.all.toSortedMap().forEach { (key, value) ->
            if (value != null && include(key)) put(key, if (value is Set<*>) JSONArray(value.sortedBy { it.toString() }) else value)
        }
    }

    private fun decode(objectValues: JSONObject, kindFor: (String) -> Kind?): Map<String, Any> = buildMap {
        for (key in objectValues.keys()) {
            val kind = kindFor(key) ?: continue
            require(key.isNotBlank())
            val raw = objectValues.get(key)
            val value = when (kind) {
                Kind.BOOLEAN -> raw as? Boolean
                Kind.INT -> raw as? Int
                Kind.LONG -> when (raw) {
                    is Int -> raw.toLong()
                    is Long -> raw
                    else -> null
                }
                Kind.FLOAT -> (raw as? Number)?.toFloat()?.takeIf { it in 0.5f..2f }
                Kind.STRING -> raw as? String
                Kind.STRING_SET -> (raw as? JSONArray)?.let { array ->
                    List(array.length()) { index ->
                        requireNotNull(array.get(index) as? String)
                    }.toSet()
                }
            }
            put(key, requireNotNull(value))
        }
    }

    private fun replace(preferences: SharedPreferences, values: Map<String, *>): Boolean {
        val editor = preferences.edit().clear()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
            }
        }
        return editor.commit()
    }

    private fun readText(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_BYTES)
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }
}
