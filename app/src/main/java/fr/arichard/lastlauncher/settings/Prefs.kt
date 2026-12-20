package fr.arichard.lastlauncher.settings

import android.content.Context
import androidx.preference.PreferenceManager
import fr.arichard.lastlauncher.R
import fr.arichard.lastlauncher.calendar.Agenda
import fr.arichard.lastlauncher.gesture.DrawnGestures

/** Typed access to the app's settings. All defaults live here. */
class Prefs(context: Context) {

    private val sp = PreferenceManager.getDefaultSharedPreferences(context)

    val keyboardAlways: Boolean get() = sp.getBoolean(KEY_KEYBOARD_ALWAYS, true)
    val predictions: Boolean get() = sp.getBoolean(KEY_PREDICTIONS, true)
    val btSignal: Boolean get() = sp.getBoolean(KEY_BT_SIGNAL, true)

    /** Per-network place signal: hash the joined Wi-Fi's name (needs fine location). */
    val ssidSignal: Boolean get() = sp.getBoolean(KEY_SSID_SIGNAL, true)

    /** Random device-local salt for hashing Wi-Fi names; created on first use, so
     *  the hashes are reproducible only by this very install. */
    val ssidSalt: String
        get() {
            sp.getString(KEY_SSID_SALT, null)?.let { return it }
            val salt = java.util.UUID.randomUUID().toString()
            sp.edit().putString(KEY_SSID_SALT, salt).apply()
            return salt
        }
    val doubleTapLock: Boolean get() = sp.getBoolean(KEY_DOUBLE_TAP_LOCK, true)
    val swipeDownNotifications: Boolean get() = sp.getBoolean(KEY_SWIPE_DOWN, true)
    val showGestureHints: Boolean get() = sp.getBoolean(KEY_GESTURE_HINTS, true)

    /** Raw encoded binding for an edge-swipe slot; see GestureBinding. */
    fun gestureBinding(key: String): String =
        sp.getString(key, GESTURE_DEFAULTS[key]) ?: "none"

    /** How hand-drawn gestures and the classic swipes share the home screen
     *  (DrawnGestures.MODE_*). Switching never touches either side's bindings. */
    val gestureMode: String
        get() = sp.getString(KEY_GESTURE_MODE, DrawnGestures.MODE_BOTH) ?: DrawnGestures.MODE_BOTH

    /** The hand-drawn gestures, encoded by [DrawnGestures.encode]. */
    var drawnGestures: String
        get() = sp.getString(KEY_DRAWN_GESTURES, "") ?: ""
        set(value) = sp.edit().putString(KEY_DRAWN_GESTURES, value).apply()
    val haptics: Boolean get() = sp.getBoolean(KEY_HAPTICS, true)
    val animations: Boolean get() = sp.getBoolean(KEY_ANIMATIONS, true)
    val showClock: Boolean get() = sp.getBoolean(KEY_SHOW_CLOCK, true)

    /** Shrink the clock line while the keyboard is up, so the agenda and the trio keep their room. */
    val clockCompactWithKeyboard: Boolean get() = sp.getBoolean(KEY_CLOCK_COMPACT_KEYBOARD, true)
    val showStatusLine: Boolean get() = sp.getBoolean(KEY_SHOW_STATUS_LINE, true)

    /** Which status-line tokens are enabled (battery/network/alarm/launches/storage). */
    val statusTokens: Set<String>
        get() = sp.getStringSet(KEY_STATUS_TOKENS, null)
            ?: fr.arichard.lastlauncher.ui.StatusLine.DEFAULT_TOKENS
    val accent: String get() = sp.getString(KEY_ACCENT, "cyan") ?: "cyan"

    /** Installed icon-pack package, or empty for the system icons. */
    var iconPackPackage: String
        get() = sp.getString(KEY_ICON_PACK, "") ?: ""
        set(value) = sp.edit().putString(KEY_ICON_PACK, value).apply()

    /** Color resource of the chosen accent. */
    val accentColorRes: Int
        get() = when (accent) {
            "purple" -> R.color.accent_purple
            "green" -> R.color.accent_green
            "amber" -> R.color.accent_amber
            "pink" -> R.color.accent_pink
            else -> R.color.accent_cyan
        }

    /** Wallpaper dim, 0–80 percent. */
    val dim: Int get() = sp.getInt(KEY_DIM, 25)

    val autoUpdate: Boolean get() = sp.getBoolean(KEY_AUTO_UPDATE, true)
    /** Early versions: also take GitHub pre-releases (see UpdateManager). */
    val betaUpdates: Boolean get() = sp.getBoolean(KEY_BETA_UPDATES, false)
    var lastUpdateCheck: Long
        get() = sp.getLong(KEY_LAST_UPDATE_CHECK, 0)
        set(value) = sp.edit().putLong(KEY_LAST_UPDATE_CHECK, value).apply()
    var updateDeferred: Boolean
        get() = sp.getBoolean(KEY_UPDATE_DEFERRED, false)
        set(value) = sp.edit().putBoolean(KEY_UPDATE_DEFERRED, value).apply()

    /** App opened by tapping the clock; empty = the system clock app. */
    val clockTapTarget: String get() = sp.getString(KEY_CLOCK_TAP, "") ?: ""

    // ------------------------------------------------------------------ weather

    /** Show a weather chip by the clock (needs location + network). Off by default. */
    val weatherEnabled: Boolean get() = sp.getBoolean(KEY_WEATHER_ENABLED, false)

    /** "c" or "f" — display units for the weather temperature. */
    val weatherUnits: String get() = sp.getString(KEY_WEATHER_UNITS, "c") ?: "c"

    /** What the chip shows: "icon_temp", "temp", or "icon". */
    val weatherStyle: String get() = sp.getString(KEY_WEATHER_STYLE, "icon_temp") ?: "icon_temp"

    /** App opened when the weather chip is tapped; empty = a weather web search. */
    val weatherTapTarget: String get() = sp.getString(KEY_WEATHER_TAP, "") ?: ""

    /** Show the weather beside the clock instead of under the date. */
    val weatherBesideClock: Boolean get() = sp.getBoolean(KEY_WEATHER_BESIDE_CLOCK, false)

    /** Tint the clock's glow by the current weather (static styling, zero battery). */
    val weatherClockStyle: Boolean get() = sp.getBoolean(KEY_WEATHER_CLOCK_STYLE, true)

    /** Ticker layout: title and message on two lines (else one compact line). */
    val tickerTwoLines: Boolean get() = sp.getBoolean(KEY_TICKER_TWO_LINES, true)

    /** Seconds each ticker message stays before fading to the next. */
    val tickerSeconds: Int get() = sp.getInt(KEY_TICKER_SECONDS, 4).coerceIn(2, 12)

    /** Apps the user pinned to appear more often in the guessed trio. */
    var boostedApps: Set<String>
        get() = sp.getStringSet(KEY_BOOSTED_APPS, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_BOOSTED_APPS, value).apply()

    /** Apps that stay in search and the lists but never appear in the suggestion trio. */
    var noTrioApps: Set<String>
        get() = sp.getStringSet(KEY_NO_TRIO_APPS, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_NO_TRIO_APPS, value).apply()

    /** Show the "What's new" popup after an update. */
    var showReleaseNotes: Boolean
        get() = sp.getBoolean(KEY_SHOW_RELEASE_NOTES, true)
        set(value) = sp.edit().putBoolean(KEY_SHOW_RELEASE_NOTES, value).apply()

    /** Version whose notes were last shown (device-local, not backed up). */
    var lastSeenVersion: String?
        get() = sp.getString(KEY_LAST_SEEN_VERSION, null)
        set(value) = sp.edit().putString(KEY_LAST_SEEN_VERSION, value).apply()

    val weatherHasCache: Boolean get() = sp.contains(KEY_WEATHER_TEMP)
    val weatherTempC: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong(KEY_WEATHER_TEMP, 0))
    val weatherCode: Int get() = sp.getInt(KEY_WEATHER_CODE, 0)
    val weatherLastFetch: Long get() = sp.getLong(KEY_WEATHER_FETCH, 0)

    fun saveWeather(tempC: Double, code: Int) {
        sp.edit()
            .putLong(KEY_WEATHER_TEMP, java.lang.Double.doubleToRawLongBits(tempC))
            .putInt(KEY_WEATHER_CODE, code)
            .putLong(KEY_WEATHER_FETCH, System.currentTimeMillis())
            .apply()
    }

    // ------------------------------------------------------------ app drawers

    /** One configurable slide-out drawer: a name plus its apps (empty = every app). */
    data class Drawer(val index: Int, val name: String, val apps: List<String>)

    /** All configured drawers; always at least one. Migrates the legacy single list. */
    fun drawers(): List<Drawer> {
        migrateLegacyDrawer()
        val count = sp.getInt(KEY_DRAWER_COUNT, 1).coerceIn(1, MAX_DRAWERS)
        return (0 until count).map { drawer(it) }
    }

    /** A single drawer; out-of-range indexes fall back to drawer 0. */
    fun drawer(index: Int): Drawer {
        migrateLegacyDrawer()
        val count = sp.getInt(KEY_DRAWER_COUNT, 1).coerceIn(1, MAX_DRAWERS)
        val i = if (index in 0 until count) index else 0
        val name = sp.getString("$KEY_DRAWER_NAME_PREFIX$i", null) ?: "Drawer ${i + 1}"
        val apps = (sp.getString("$KEY_DRAWER_APPS_PREFIX$i", "") ?: "")
            .split(',').filter { it.isNotEmpty() }
        return Drawer(i, name, apps)
    }

    fun saveDrawer(index: Int, name: String, apps: List<String>) {
        sp.edit()
            .putString("$KEY_DRAWER_NAME_PREFIX$index", name.trim().ifEmpty { "Drawer ${index + 1}" })
            .putString("$KEY_DRAWER_APPS_PREFIX$index", apps.distinct().joinToString(","))
            .apply()
    }

    /** Appends a drawer and returns its index, or -1 when the cap is reached. */
    fun addDrawer(name: String): Int {
        val count = drawers().size
        if (count >= MAX_DRAWERS) return -1
        saveDrawer(count, name, emptyList())
        sp.edit().putInt(KEY_DRAWER_COUNT, count + 1).apply()
        return count
    }

    /** Removes a drawer (never the last one) and compacts the ones after it. */
    fun deleteDrawer(index: Int) {
        val list = drawers().filter { it.index != index }
        if (list.isEmpty()) return
        val editor = sp.edit()
        list.forEachIndexed { i, d ->
            editor.putString("$KEY_DRAWER_NAME_PREFIX$i", d.name)
            editor.putString("$KEY_DRAWER_APPS_PREFIX$i", d.apps.joinToString(","))
        }
        editor.remove("$KEY_DRAWER_NAME_PREFIX${list.size}")
        editor.remove("$KEY_DRAWER_APPS_PREFIX${list.size}")
        editor.putInt(KEY_DRAWER_COUNT, list.size)
        editor.apply()
    }

    /** One-time move of the pre-1.4 single drawer list into drawer 0. */
    private fun migrateLegacyDrawer() {
        val legacy = sp.getString(KEY_DRAWER_APPS, null) ?: return
        sp.edit()
            .putString("${KEY_DRAWER_APPS_PREFIX}0", legacy)
            .remove(KEY_DRAWER_APPS)
            .apply()
    }

    // --------------------------------------------------------------- agenda

    /** Upcoming calendar events on the home screen (needs READ_CALENDAR). */
    val agendaEnabled: Boolean get() = sp.getBoolean(KEY_AGENDA_ENABLED, true)

    /** How many days ahead the stream covers. */
    val agendaDays: Int
        get() = (sp.getString(KEY_AGENDA_DAYS, "7") ?: "7").toIntOrNull()?.coerceIn(1, 31) ?: 7

    /** Tapping an event: unfold inline (default) or jump to the calendar app. */
    val agendaTapOpensApp: Boolean
        get() = (sp.getString(KEY_AGENDA_TAP, "inline") ?: "inline") == "app"

    /** Keep the stream hidden until a swipe bound to the Agenda action summons it. */
    val agendaOnGesture: Boolean get() = sp.getBoolean(KEY_AGENDA_ON_GESTURE, false)

    /** Visible lines before the stream scrolls (its height, in effect). */
    val agendaLines: Int
        get() = (sp.getString(KEY_AGENDA_LINES, "6") ?: "6").toIntOrNull()?.coerceIn(3, 12) ?: 6

    /** Stream text size in sp. */
    val agendaTextSizeSp: Float
        get() = when (sp.getString(KEY_AGENDA_TEXT_SIZE, "medium")) {
            "small" -> 11f
            "large" -> 13.5f
            else -> 12f
        }

    /** Include all-day events (birthdays, holidays…) in the stream. */
    val agendaShowAllDay: Boolean get() = sp.getBoolean(KEY_AGENDA_ALL_DAY, true)

    /** How today's all-day events share the spotlight with the next timed event. */
    val agendaAllDayHighlight: Agenda.AllDayHighlight
        get() = when (sp.getString(KEY_AGENDA_ALL_DAY_HIGHLIGHT, "both")) {
            "distinct" -> Agenda.AllDayHighlight.DISTINCT
            "smart" -> Agenda.AllDayHighlight.SMART
            else -> Agenda.AllDayHighlight.BOTH
        }

    /** Live countdown next to the highlighted event. */
    val agendaShowCountdown: Boolean get() = sp.getBoolean(KEY_AGENDA_COUNTDOWN, true)

    /** Calendar ids hidden from the stream (empty = show every calendar). */
    var agendaExcludedCalendars: Set<String>
        get() = sp.getStringSet(KEY_AGENDA_EXCLUDED, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_AGENDA_EXCLUDED, value).apply()

    var calendarPermissionAsked: Boolean
        get() = sp.getBoolean(KEY_CAL_PERM_ASKED, false)
        set(value) = sp.edit().putBoolean(KEY_CAL_PERM_ASKED, value).apply()

    // -------------------------------------------------------- notifications

    /** Show unread-count bubbles on app icons (needs notification access). */
    val notifBadges: Boolean get() = sp.getBoolean(KEY_NOTIF_BADGES, true)

    /** Home-screen ticker cycling through unread messages. Opt-in (privacy). */
    val messageTicker: Boolean get() = sp.getBoolean(KEY_MESSAGE_TICKER, false)

    /**
     * Now-playing row with transport controls while a media session is live
     * (needs the same notification access as badges). The playing app also
     * steps out of the suggestion trio while the row covers it.
     */
    val musicWidget: Boolean get() = sp.getBoolean(KEY_MUSIC_WIDGET, true)

    /** Ordered go-to apps: cold-start suggestions and the static mode's content. */
    var favorites: List<String>
        get() = (sp.getString(KEY_FAVORITES, "") ?: "")
            .split(',').filter { it.isNotEmpty() }
        set(value) = sp.edit().putString(KEY_FAVORITES, value.distinct().joinToString(",")).apply()

    /** True once the starter-picks prompt has been answered (or declined). */
    var onboardingDone: Boolean
        get() = sp.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) = sp.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    var hiddenApps: Set<String>
        get() = sp.getStringSet(KEY_HIDDEN_APPS, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_HIDDEN_APPS, value).apply()

    var btPermissionAsked: Boolean
        get() = sp.getBoolean(KEY_BT_PERM_ASKED, false)
        set(value) = sp.edit().putBoolean(KEY_BT_PERM_ASKED, value).apply()

    /** Precise location (to read the Wi-Fi name) was requested once from the home screen. */
    var wifiNamePermissionAsked: Boolean
        get() = sp.getBoolean(KEY_WIFI_NAME_PERM_ASKED, false)
        set(value) = sp.edit().putBoolean(KEY_WIFI_NAME_PERM_ASKED, value).apply()

    /** Persisted command-bar mode id (smart/apps/settings/ask). */
    var searchModeId: String
        get() = sp.getString(KEY_SEARCH_MODE, "smart") ?: "smart"
        set(value) = sp.edit().putString(KEY_SEARCH_MODE, value).apply()

    /** Last app launched from the launcher; feeds the app-to-app transition signal. */
    var lastLaunchedPkg: String?
        get() = sp.getString(KEY_LAST_LAUNCHED, null)
        set(value) = sp.edit().putString(KEY_LAST_LAUNCHED, value).apply()

    /** When the last launch happened; drives the "just used" suggestion penalty. */
    var lastLaunchedTs: Long
        get() = sp.getLong(KEY_LAST_LAUNCHED_TS, 0)
        set(value) = sp.edit().putLong(KEY_LAST_LAUNCHED_TS, value).apply()

    /** Encoded hit-rate calibration state (predict.Calibration); observability only. */
    var calibration: String?
        get() = sp.getString(KEY_CALIBRATION, null)
        set(value) = sp.edit().putString(KEY_CALIBRATION, value).apply()

    // ---------------------------------------------------------- new-app spotlight

    val newAppSpotEnabled: Boolean get() = sp.getBoolean(KEY_NEW_APP_ENABLED, true)

    /** Which edge the spotlight sits on: "left" or "right". */
    val newAppSide: String get() = sp.getString(KEY_NEW_APP_SIDE, "right") ?: "right"

    /** How long a fresh install keeps shining, in hours. */
    val newAppHours: Int get() = sp.getInt(KEY_NEW_APP_HOURS, 24).coerceIn(1, 72)

    /** Freshly installed apps still within the spotlight window, newest first. */
    fun newApps(now: Long = System.currentTimeMillis()): List<String> {
        val cutoff = now - newAppHours * 3_600_000L
        val entries = readNewApps()
        val live = entries.filter { it.second >= cutoff }
        if (live.size != entries.size) writeNewApps(live)
        return live.sortedByDescending { it.second }.map { it.first }
    }

    fun addNewApp(pkg: String, now: Long = System.currentTimeMillis()) {
        val kept = readNewApps().filter { it.first != pkg }
        writeNewApps((kept + (pkg to now)).takeLast(MAX_NEW_APPS))
    }

    private fun readNewApps(): List<Pair<String, Long>> =
        (sp.getString(KEY_NEW_APPS, "") ?: "")
            .split(',')
            .mapNotNull {
                val sep = it.lastIndexOf('|')
                if (sep <= 0) null
                else it.substring(0, sep) to (it.substring(sep + 1).toLongOrNull() ?: 0L)
            }

    private fun writeNewApps(entries: List<Pair<String, Long>>) {
        sp.edit().putString(
            KEY_NEW_APPS, entries.joinToString(",") { "${it.first}|${it.second}" }
        ).apply()
    }

    // ------------------------------------------------------------- park slot

    /** The drop-to-pin slot on the opposite side of the new-app spotlight. */
    val parkEnabled: Boolean get() = sp.getBoolean(KEY_PARK_ENABLED, true)

    /** How long a dropped app stays parked. */
    val parkHours: Int get() = sp.getInt(KEY_PARK_HOURS, 4).coerceIn(1, 24)

    /** Advanced: several parked apps rotating in place (else last drop replaces). */
    val parkMulti: Boolean get() = sp.getBoolean(KEY_PARK_MULTI, false)

    /** Parked component keys still within their window, newest first. */
    fun parkedApps(now: Long = System.currentTimeMillis()): List<String> {
        val cutoff = now - parkHours * 3_600_000L
        val entries = readParked()
        val live = entries.filter { it.second >= cutoff }
        if (live.size != entries.size) writeParked(live)
        return live.sortedByDescending { it.second }.map { it.first }
    }

    /** Drops [componentKey] into the slot (replacing, or joining in multi mode). */
    fun addParkedApp(componentKey: String, now: Long = System.currentTimeMillis()) {
        val kept =
            if (parkMulti) readParked().filter { it.first != componentKey }
            else emptyList()
        writeParked((kept + (componentKey to now)).takeLast(MAX_PARKED))
    }

    /** Unpins one app (dragged out of the slot to a remove band). */
    fun removeParkedApp(componentKey: String) {
        writeParked(readParked().filter { it.first != componentKey })
    }

    /** Manual selection from settings: all entries restart their window now. */
    fun setParkedApps(keys: List<String>, now: Long = System.currentTimeMillis()) {
        writeParked(keys.distinct().takeLast(MAX_PARKED).map { it to now })
    }

    private fun readParked(): List<Pair<String, Long>> =
        (sp.getString(KEY_PARKED, "") ?: "")
            .split(',')
            .mapNotNull {
                val sep = it.lastIndexOf('|')
                if (sep <= 0) null
                else it.substring(0, sep) to (it.substring(sep + 1).toLongOrNull() ?: 0L)
            }

    private fun writeParked(entries: List<Pair<String, Long>>) {
        sp.edit().putString(
            KEY_PARKED, entries.joinToString(",") { "${it.first}|${it.second}" }
        ).apply()
    }

    fun hideApp(pkg: String) {
        hiddenApps = hiddenApps + pkg
    }

    fun unhideApp(pkg: String) {
        hiddenApps = hiddenApps - pkg
    }

    // ------------------------------------------------------------ config backup

    /** Every stored preference, verbatim — used only by [fr.arichard.lastlauncher.backup.ConfigBackup]
     *  to build the exported file. Values are whatever [android.content.SharedPreferences.getAll]
     *  returns: Boolean, Int, Long, Float, String, or Set<String>. */
    fun rawAll(): Map<String, Any?> = sp.all

    /** Bulk-writes raw preference values in the same shapes [rawAll] returns —
     *  used only by [fr.arichard.lastlauncher.backup.ConfigBackup] to apply a restored backup. */
    fun rawRestore(values: Map<String, Any?>) {
        val editor = sp.edit()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        editor.apply()
    }

    companion object {
        const val KEY_KEYBOARD_ALWAYS = "keyboard_always"
        const val KEY_PREDICTIONS = "predictions"
        const val KEY_BT_SIGNAL = "bt_signal"
        const val KEY_SSID_SIGNAL = "ssid_signal"
        const val KEY_SSID_SALT = "ssid_salt"
        const val KEY_DOUBLE_TAP_LOCK = "double_tap_lock"
        const val KEY_SWIPE_DOWN = "swipe_down_notifications"
        const val KEY_GESTURE_HINTS = "show_gesture_hints"

        // Edge-swipe slots, in CLI notation: LR = left→right (>), RL = right→left (<).
        const val KEY_GESTURE_LR_1 = "gesture_lr_1"
        const val KEY_GESTURE_LR_2 = "gesture_lr_2"
        const val KEY_GESTURE_RL_1 = "gesture_rl_1"
        const val KEY_GESTURE_RL_2 = "gesture_rl_2"

        const val KEY_GESTURE_MODE = "gesture_mode"
        const val KEY_DRAWN_GESTURES = "drawn_gestures"

        val GESTURE_DEFAULTS = mapOf(
            KEY_GESTURE_LR_1 to "quick_settings",
            KEY_GESTURE_LR_2 to "assistant",
            KEY_GESTURE_RL_1 to "camera",
            KEY_GESTURE_RL_2 to "flashlight",
        )
        const val KEY_HAPTICS = "haptics"
        const val KEY_ANIMATIONS = "animations"
        const val KEY_SHOW_CLOCK = "show_clock"
        const val KEY_SHOW_STATUS_LINE = "show_status_line"
        const val KEY_STATUS_TOKENS = "status_tokens"
        const val KEY_ACCENT = "accent"
        const val KEY_ICON_PACK = "icon_pack"
        const val KEY_DIM = "dim"
        const val KEY_AUTO_UPDATE = "auto_update"
        const val KEY_BETA_UPDATES = "beta_updates"
        const val KEY_LAST_UPDATE_CHECK = "last_update_check"
        const val KEY_UPDATE_DEFERRED = "update_deferred"
        const val KEY_HIDDEN_APPS = "hidden_apps"
        const val KEY_CLOCK_TAP = "clock_tap_app"
        const val KEY_CLOCK_COMPACT_KEYBOARD = "clock_compact_keyboard"
        const val KEY_WEATHER_ENABLED = "weather_enabled"
        const val KEY_WEATHER_UNITS = "weather_units"
        const val KEY_WEATHER_STYLE = "weather_style"
        const val KEY_WEATHER_TAP = "weather_tap_app"
        const val KEY_WEATHER_BESIDE_CLOCK = "weather_beside_clock"
        const val KEY_WEATHER_CLOCK_STYLE = "weather_clock_style"
        const val KEY_TICKER_TWO_LINES = "ticker_two_lines"
        const val KEY_TICKER_SECONDS = "ticker_seconds"
        const val KEY_BOOSTED_APPS = "boosted_apps"
        const val KEY_NO_TRIO_APPS = "no_trio_apps"
        const val KEY_SHOW_RELEASE_NOTES = "show_release_notes"
        const val KEY_LAST_SEEN_VERSION = "last_seen_version"
        const val KEY_WEATHER_TEMP = "weather_temp_c"
        const val KEY_WEATHER_CODE = "weather_code"
        const val KEY_WEATHER_FETCH = "weather_last_fetch"
        const val KEY_FAVORITES = "favorite_apps"
        const val KEY_DRAWER_APPS = "drawer_apps" // legacy single drawer, migrated
        const val KEY_DRAWER_COUNT = "drawer_count"
        const val KEY_DRAWER_NAME_PREFIX = "drawer_name_"
        const val KEY_DRAWER_APPS_PREFIX = "drawer_apps_"
        const val MAX_DRAWERS = 5
        const val KEY_NOTIF_BADGES = "notif_badges"
        const val KEY_MESSAGE_TICKER = "message_ticker"
        const val KEY_MUSIC_WIDGET = "music_widget"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_BT_PERM_ASKED = "bt_permission_asked"
        const val KEY_WIFI_NAME_PERM_ASKED = "wifi_name_permission_asked"
        const val KEY_LAST_LAUNCHED = "last_launched_pkg"
        const val KEY_LAST_LAUNCHED_TS = "last_launched_ts"
        const val KEY_CALIBRATION = "predict_calibration"
        const val KEY_NEW_APP_ENABLED = "new_app_spot_enabled"
        const val KEY_NEW_APP_SIDE = "new_app_side"
        const val KEY_NEW_APP_HOURS = "new_app_hours"
        const val KEY_NEW_APPS = "new_apps"
        const val MAX_NEW_APPS = 10
        const val KEY_PARK_ENABLED = "park_enabled"
        const val KEY_PARK_HOURS = "park_hours"
        const val KEY_PARK_MULTI = "park_multi"
        const val KEY_PARKED = "parked_apps"
        const val MAX_PARKED = 5
        const val KEY_SEARCH_MODE = "search_mode"
        const val KEY_AGENDA_ENABLED = "agenda_enabled"
        const val KEY_AGENDA_ON_GESTURE = "agenda_on_gesture"
        const val KEY_AGENDA_LINES = "agenda_lines"
        const val KEY_AGENDA_TEXT_SIZE = "agenda_text_size"
        const val KEY_AGENDA_ALL_DAY = "agenda_all_day"
        const val KEY_AGENDA_ALL_DAY_HIGHLIGHT = "agenda_all_day_highlight"
        const val KEY_AGENDA_COUNTDOWN = "agenda_countdown"
        const val KEY_AGENDA_DAYS = "agenda_days"
        const val KEY_AGENDA_TAP = "agenda_tap"
        const val KEY_AGENDA_EXCLUDED = "agenda_excluded_calendars"
        const val KEY_CAL_PERM_ASKED = "calendar_permission_asked"
    }
}
