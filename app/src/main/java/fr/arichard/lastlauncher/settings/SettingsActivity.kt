package fr.arichard.lastlauncher.settings

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import fr.arichard.lastlauncher.BuildConfig
import fr.arichard.lastlauncher.LauncherApp
import fr.arichard.lastlauncher.R
import fr.arichard.lastlauncher.apps.AppRepository
import fr.arichard.lastlauncher.calendar.CalendarFeed
import fr.arichard.lastlauncher.gesture.DrawnGestures
import fr.arichard.lastlauncher.gesture.GestureAction
import fr.arichard.lastlauncher.gesture.GestureBinding
import fr.arichard.lastlauncher.lock.LockService
import fr.arichard.lastlauncher.notify.NotifListener
import fr.arichard.lastlauncher.predict.PredictionEngine
import fr.arichard.lastlauncher.ui.AppPickerDialog
import fr.arichard.lastlauncher.ui.GestureTrailView
import fr.arichard.lastlauncher.update.UpdateManager
import fr.arichard.lastlauncher.weather.WeatherProvider
import java.util.concurrent.Executors

/**
 * Settings, organised as a root list of domains with one subscreen each. Long-pressing
 * a home-screen element deep-links straight into its domain via [open].
 */
class SettingsActivity : AppCompatActivity(),
    PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val fragment = fragmentForScreen(intent.getStringExtra(EXTRA_SCREEN))
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, fragment)
                .commit()
        }
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat, pref: Preference,
    ): Boolean {
        // Map keys ("screen_general" → GeneralFragment) to direct constructors instead
        // of reflectively instantiating pref.fragment: R8 strips classes that are only
        // referenced by name strings in XML, which crashed release builds here.
        if (pref.fragment == null) return false
        val fragment = fragmentForScreen(pref.key.removePrefix("screen_"))
        supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .addToBackStack(null)
            .commit()
        return true
    }

    private fun fragmentForScreen(screen: String?): PreferenceFragmentCompat = when (screen) {
        SCREEN_GENERAL -> GeneralFragment()
        SCREEN_CLOCK_WEATHER -> ClockWeatherFragment()
        SCREEN_SUGGESTIONS -> SuggestionsFragment()
        SCREEN_AGENDA -> AgendaFragment()
        SCREEN_GESTURES -> GesturesFragment()
        SCREEN_APPEARANCE -> AppearanceFragment()
        SCREEN_APPS -> AppsFragment()
        SCREEN_NOTIFICATIONS -> NotificationsFragment()
        SCREEN_UPDATES -> UpdatesFragment()
        else -> RootFragment()
    }

    companion object {
        private const val EXTRA_SCREEN = "screen"
        const val SCREEN_GENERAL = "general"
        const val SCREEN_CLOCK_WEATHER = "clock_weather"
        const val SCREEN_SUGGESTIONS = "suggestions"
        const val SCREEN_AGENDA = "agenda"
        const val SCREEN_GESTURES = "gestures"
        const val SCREEN_APPEARANCE = "appearance"
        const val SCREEN_APPS = "apps"
        const val SCREEN_NOTIFICATIONS = "notifications"
        const val SCREEN_UPDATES = "updates"
        private const val KEY_DRAWN_ADD = "drawn_gesture_add"

        /** Opens the settings, optionally straight onto one domain's subscreen. */
        fun open(context: Context, screen: String? = null) {
            context.startActivity(
                Intent(context, SettingsActivity::class.java).apply {
                    screen?.let { putExtra(EXTRA_SCREEN, it) }
                }
            )
        }
    }

    /** Shared plumbing for every settings screen. */
    abstract class BaseFragment : PreferenceFragmentCompat() {

        protected val repo: AppRepository
            get() = (requireContext().applicationContext as LauncherApp).repo

        protected val prefs: Prefs get() = Prefs(requireContext())

        protected fun putString(key: String, value: String) {
            preferenceManager.sharedPreferences?.edit()?.putString(key, value)?.apply()
        }

        /** Multi-choice app picker bound to a package-name set. */
        protected fun pickAppsByPackage(
            title: CharSequence, current: Collection<String>, onSave: (List<String>) -> Unit,
        ) {
            val apps = repo.apps
            if (apps.isEmpty()) return
            val items = apps.map { AppPickerDialog.Item(it.label, repo.icon(it)) }
            val checked = BooleanArray(apps.size) { apps[it].packageName in current }
            AppPickerDialog.multiChoice(requireContext(), title, items, checked) {
                onSave(apps.indices.filter { checked[it] }.map { apps[it].packageName })
            }
        }

        protected fun icon(res: Int) =
            androidx.core.content.ContextCompat.getDrawable(requireContext(), res)

        /** Single-choice picker of an app component with a "default" first row. */
        protected fun pickComponentWithDefault(
            title: CharSequence, defaultLabel: String, currentKey: String,
            onSave: (String) -> Unit,
        ) {
            val apps = repo.apps
            val items = listOf(AppPickerDialog.Item(defaultLabel, null)) +
                apps.map { AppPickerDialog.Item(it.label, repo.icon(it)) }
            val checkedIndex = apps.indexOfFirst { it.componentKey == currentKey } + 1
            AppPickerDialog.singleChoice(requireContext(), title, items, checkedIndex) { which ->
                onSave(if (which == 0) "" else apps[which - 1].componentKey)
            }
        }
    }

    class RootFragment : BaseFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)
            findPreference<Preference>("no_trio_apps")?.setOnPreferenceClickListener {
                pickAppsByPackage(getString(R.string.pref_no_trio), prefs.noTrioApps) {
                    prefs.noTrioApps = it.toSet()
                }
                true
            }

            findPreference<Preference>("insights")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), InsightsActivity::class.java))
                true
            }
        }
    }

    class GeneralFragment : BaseFragment() {

        // The ROLE_HOME dialog is silently dropped when launched with a plain
        // startActivity — it only shows through the activity-result API.
        private var roleLaunchTime = 0L
        private val roleRequest = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) {
            updateDefaultLauncherState()
            // An instant "canceled" means Android suppressed the dialog (denied
            // twice before): the settings page is the only remaining path.
            if (!isDefaultLauncher() &&
                System.currentTimeMillis() - roleLaunchTime < 400
            ) {
                openHomeSettings()
            }
        }

        private val importRequest = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri -> if (uri != null) runImport(uri) }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_general, rootKey)
            findPreference<Preference>("default_launcher")?.setOnPreferenceClickListener {
                requestDefaultLauncher()
                true
            }
            findPreference<Preference>("backup_export")?.setOnPreferenceClickListener { pref ->
                pref.isEnabled = false
                fr.arichard.lastlauncher.backup.ConfigBackupIO.export(requireContext()) { file ->
                    if (!isAdded) return@export
                    pref.isEnabled = true
                    if (file == null) {
                        Toast.makeText(
                            requireContext(), R.string.backup_export_failed, Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            requireContext(),
                            requireContext().packageName + ".fileprovider",
                            file,
                        )
                        startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND)
                                    .setType("application/json")
                                    .putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                getString(R.string.pref_backup_export),
                            )
                        )
                    }
                }
                true
            }
            findPreference<Preference>("backup_import")?.setOnPreferenceClickListener {
                importRequest.launch(arrayOf("application/json"))
                true
            }
        }

        private fun runImport(uri: android.net.Uri) {
            val pref = findPreference<Preference>("backup_import")
            pref?.isEnabled = false
            fr.arichard.lastlauncher.backup.ConfigBackupIO.import(requireContext(), uri) { outcome ->
                if (!isAdded) return@import
                pref?.isEnabled = true
                when (outcome) {
                    is fr.arichard.lastlauncher.backup.ConfigBackupIO.ImportOutcome.Failed ->
                        Toast.makeText(
                            requireContext(), R.string.backup_import_failed, Toast.LENGTH_SHORT
                        ).show()
                    is fr.arichard.lastlauncher.backup.ConfigBackupIO.ImportOutcome.Success -> {
                        Toast.makeText(
                            requireContext(), R.string.backup_import_done, Toast.LENGTH_LONG
                        ).show()
                        if (outcome.result.unmatchedCalendarCount > 0) {
                            Toast.makeText(
                                requireContext(),
                                getString(
                                    R.string.backup_import_calendars_note,
                                    outcome.result.unmatchedCalendarCount,
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
        }

        override fun onResume() {
            super.onResume()
            updateDefaultLauncherState()
        }

        private fun isDefaultLauncher(): Boolean {
            val context = context ?: return false
            if (Build.VERSION.SDK_INT >= 29) {
                return context.getSystemService(RoleManager::class.java)
                    ?.isRoleHeld(RoleManager.ROLE_HOME) == true
            }
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            return context.packageManager
                .resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == context.packageName
        }

        private fun updateDefaultLauncherState() {
            findPreference<Preference>("default_launcher")?.summary =
                if (isDefaultLauncher()) getString(R.string.default_launcher_done)
                else getString(R.string.pref_default_launcher_summary)
        }

        private fun requestDefaultLauncher() {
            val context = requireContext()
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val rm = context.getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                        if (rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                            Toast.makeText(
                                context, R.string.default_launcher_done, Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            roleLaunchTime = System.currentTimeMillis()
                            roleRequest.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                        }
                        return
                    }
                }
                openHomeSettings()
            } catch (e: Exception) {
                openHomeSettings()
            }
        }

        private fun openHomeSettings() {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (e: Exception) {
                context?.let { Toast.makeText(it, e.message, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    class ClockWeatherFragment : BaseFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_clock_weather, rootKey)

            findPreference<Preference>("clock_tap")?.let { pref ->
                updateClockTapSummary(pref)
                pref.setOnPreferenceClickListener {
                    pickComponentWithDefault(
                        pref.title ?: "", getString(R.string.clock_tap_default),
                        prefs.clockTapTarget,
                    ) { value ->
                        putString(Prefs.KEY_CLOCK_TAP, value)
                        updateClockTapSummary(pref)
                    }
                    true
                }
            }

            findPreference<SwitchPreferenceCompat>("weather_enabled")
                ?.setOnPreferenceChangeListener { _, newValue ->
                    if (newValue == true &&
                        !WeatherProvider.hasLocationPermission(requireContext())
                    ) {
                        requestPermissions(
                            arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), 42
                        )
                        Toast.makeText(
                            requireContext(), R.string.weather_needs_location, Toast.LENGTH_SHORT
                        ).show()
                    }
                    true
                }

            findPreference<Preference>("weather_tap")?.let { pref ->
                updateWeatherTapSummary(pref)
                pref.setOnPreferenceClickListener {
                    pickComponentWithDefault(
                        pref.title ?: "", getString(R.string.weather_tap_default),
                        prefs.weatherTapTarget,
                    ) { value ->
                        putString(Prefs.KEY_WEATHER_TAP, value)
                        updateWeatherTapSummary(pref)
                    }
                    true
                }
            }
        }

        private fun updateClockTapSummary(pref: Preference) {
            pref.summary = repo.byComponentKey(prefs.clockTapTarget)?.label
                ?: getString(R.string.clock_tap_default)
        }

        private fun updateWeatherTapSummary(pref: Preference) {
            pref.summary = repo.byComponentKey(prefs.weatherTapTarget)?.label
                ?: getString(R.string.weather_tap_default)
        }
    }

    class SuggestionsFragment : BaseFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_suggestions, rootKey)

            findPreference<SwitchPreferenceCompat>("ssid_signal")
                ?.setOnPreferenceChangeListener { _, newValue ->
                    if (newValue == true &&
                        requireContext().checkSelfPermission(
                            android.Manifest.permission.ACCESS_FINE_LOCATION
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        // Both together: on Android 12+ a request for FINE
                        // alone is silently dropped — no dialog, no grant.
                        requestPermissions(
                            arrayOf(
                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                            ),
                            44,
                        )
                        Toast.makeText(
                            requireContext(), R.string.ssid_needs_location, Toast.LENGTH_SHORT
                        ).show()
                    }
                    true
                }

            findPreference<Preference>("favorites")?.setOnPreferenceClickListener {
                pickAppsByPackage(getString(R.string.pref_favorites), prefs.favorites) {
                    prefs.favorites = it
                    prefs.onboardingDone = true
                }
                true
            }

            findPreference<Preference>("boosted_apps")?.setOnPreferenceClickListener {
                pickAppsByPackage(getString(R.string.pref_boosted), prefs.boostedApps) {
                    prefs.boostedApps = it.toSet()
                }
                true
            }

            findPreference<Preference>("insights")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), InsightsActivity::class.java))
                true
            }

            findPreference<Preference>("export_data")?.setOnPreferenceClickListener { pref ->
                pref.isEnabled = false
                PredictionEngine.exportData(requireContext()) { file ->
                    if (!isAdded) return@exportData
                    pref.isEnabled = true
                    if (file == null) {
                        Toast.makeText(
                            requireContext(), R.string.export_failed, Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            requireContext(),
                            requireContext().packageName + ".fileprovider",
                            file,
                        )
                        startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND)
                                    .setType("application/json")
                                    .putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                getString(R.string.pref_export_data),
                            )
                        )
                    }
                }
                true
            }

            findPreference<Preference>("reset_learning")?.setOnPreferenceClickListener {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.pref_reset_learning)
                    .setMessage(R.string.reset_learning_confirm)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        PredictionEngine.clearHistory(requireContext()) {
                            context?.let {
                                Toast.makeText(
                                    it, R.string.reset_learning_done, Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
                true
            }
        }
    }

    class AgendaFragment : BaseFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_agenda, rootKey)

            findPreference<SwitchPreferenceCompat>("agenda_enabled")
                ?.setOnPreferenceChangeListener { _, newValue ->
                    if (newValue == true &&
                        !CalendarFeed.hasPermission(requireContext())
                    ) {
                        requestPermissions(
                            arrayOf(android.Manifest.permission.READ_CALENDAR), 43
                        )
                        Toast.makeText(
                            requireContext(), R.string.agenda_needs_permission, Toast.LENGTH_SHORT
                        ).show()
                    }
                    true
                }

            findPreference<Preference>("agenda_calendars")?.setOnPreferenceClickListener {
                pickCalendars()
                true
            }
        }

        /** Multi-choice over the device's calendars; unchecked ones are excluded. */
        private fun pickCalendars() {
            val context = requireContext()
            if (!CalendarFeed.hasPermission(context)) {
                Toast.makeText(context, R.string.agenda_needs_permission, Toast.LENGTH_SHORT)
                    .show()
                return
            }
            CalendarFeed.calendars(context) { calendars ->
                if (!isAdded || calendars.isEmpty()) return@calendars
                val excluded = prefs.agendaExcludedCalendars
                val items = calendars.map { AppPickerDialog.Item(it.name, null) }
                val checked = BooleanArray(calendars.size) {
                    calendars[it].id.toString() !in excluded
                }
                AppPickerDialog.multiChoice(
                    requireContext(), getString(R.string.pref_agenda_calendars), items, checked
                ) {
                    prefs.agendaExcludedCalendars = calendars.indices
                        .filter { !checked[it] }
                        .map { calendars[it].id.toString() }
                        .toSet()
                }
            }
        }
    }

    class GesturesFragment : BaseFragment() {

        private val gestureKeys = listOf(
            Prefs.KEY_GESTURE_LR_1, Prefs.KEY_GESTURE_LR_2,
            Prefs.KEY_GESTURE_RL_1, Prefs.KEY_GESTURE_RL_2,
        )

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_gestures, rootKey)

            for (key in gestureKeys) {
                findPreference<Preference>(key)?.let { pref ->
                    updateGestureSummary(pref, key)
                    pref.setOnPreferenceClickListener {
                        val current = GestureBinding.decode(prefs.gestureBinding(key)).action
                        pickBinding(pref.title ?: "", current) { picked ->
                            putString(key, picked.encode())
                            updateGestureSummary(pref, key)
                        }
                        true
                    }
                }
            }

            // Swipes, drawn gestures, or both. Only a switch: each side keeps its own
            // bindings under its own keys, whatever the mode.
            findPreference<ListPreference>(Prefs.KEY_GESTURE_MODE)?.let { pref ->
                pref.summary = modeSummary(prefs.gestureMode)
                pref.setOnPreferenceChangeListener { _, value ->
                    pref.summary = modeSummary(value as String)
                    refreshDrawnGestures(value)
                    true
                }
            }
            findPreference<Preference>(KEY_DRAWN_ADD)?.setOnPreferenceClickListener {
                recordShape(replacing = null) { code ->
                    pickBinding(
                        DrawnGestures.arrows(code), GestureAction.NONE, allowNone = false,
                    ) { saveDrawn(code, it) }
                }
                true
            }
            refreshDrawnGestures(prefs.gestureMode)

            findPreference<SwitchPreferenceCompat>("double_tap_lock")
                ?.setOnPreferenceChangeListener { _, newValue ->
                    if (newValue == true && !LockService.isRunning) promptEnableLockService()
                    true
                }
        }

        private fun modeSummary(mode: String): String = getString(
            when (mode) {
                DrawnGestures.MODE_SWIPES -> R.string.gesture_mode_swipes_summary
                DrawnGestures.MODE_DRAWN -> R.string.gesture_mode_drawn_summary
                else -> R.string.gesture_mode_both_summary
            }
        )

        private fun updateGestureSummary(pref: Preference, key: String) {
            pref.summary = bindingSummary(GestureBinding.decode(prefs.gestureBinding(key)))
        }

        private fun bindingSummary(spec: GestureBinding): String = when (spec.action) {
            GestureAction.OPEN_APP -> {
                val app = spec.appKey?.let { repo.byComponentKey(it) }
                if (app != null) getString(R.string.gesture_open_app_named, app.label)
                else getString(GestureAction.NONE.labelRes)
            }
            GestureAction.APP_DRAWER ->
                getString(R.string.drawer_action_named, prefs.drawer(spec.drawerIndex).name)
            else -> getString(spec.action.labelRes)
        }

        /** Action picker shared by the swipe slots and the drawn gestures. */
        private fun pickBinding(
            title: CharSequence, current: GestureAction, allowNone: Boolean = true,
            onPicked: (GestureBinding) -> Unit,
        ) {
            val actions = GestureAction.entries.filter { allowNone || it != GestureAction.NONE }
            val items = actions.map {
                AppPickerDialog.Item(
                    getString(it.labelRes),
                    if (it.iconRes != 0) icon(it.iconRes) else null
                )
            }
            AppPickerDialog.singleChoice(
                requireContext(), title, items, actions.indexOf(current)
            ) { which ->
                when (val action = actions[which]) {
                    GestureAction.OPEN_APP -> pickGestureApp(onPicked)
                    GestureAction.APP_DRAWER -> pickGestureDrawer(onPicked)
                    else -> onPicked(GestureBinding(action))
                }
            }
        }

        private fun pickGestureApp(onPicked: (GestureBinding) -> Unit) {
            val apps = repo.apps
            if (apps.isEmpty()) return
            val items = apps.map { AppPickerDialog.Item(it.label, repo.icon(it)) }
            AppPickerDialog.singleChoice(
                requireContext(), getString(R.string.gesture_open_app), items, -1
            ) { which ->
                onPicked(GestureBinding(GestureAction.OPEN_APP, apps[which].componentKey))
            }
        }

        private fun pickGestureDrawer(onPicked: (GestureBinding) -> Unit) {
            val drawers = prefs.drawers()
            if (drawers.size == 1) {
                onPicked(GestureBinding(GestureAction.APP_DRAWER, "0"))
                return
            }
            val items = drawers.map { AppPickerDialog.Item(it.name, null) }
            AppPickerDialog.singleChoice(
                requireContext(), getString(R.string.drawer_pick_for_gesture), items, -1
            ) { which ->
                onPicked(GestureBinding(GestureAction.APP_DRAWER, drawers[which].index.toString()))
            }
        }

        // ---------------------------------------------------- drawn gestures

        /** Rebuilds the list: one row per drawn gesture, above the "add" row. */
        private fun refreshDrawnGestures(mode: String) {
            val category = findPreference<PreferenceCategory>("drawn_gestures_category") ?: return
            for (i in category.preferenceCount - 1 downTo 0) {
                val pref = category.getPreference(i)
                if (pref.key != KEY_DRAWN_ADD) category.removePreference(pref)
            }
            var position = 0
            for ((code, encoded) in DrawnGestures.decode(prefs.drawnGestures)) {
                val action = bindingSummary(GestureBinding.decode(encoded))
                category.addPreference(
                    Preference(requireContext()).apply {
                        isPersistent = false
                        order = position++
                        title = DrawnGestures.arrows(code)
                        // A one-stroke shape IS a swipe: it only fires when swipes are off.
                        summary = if (code.length == 1 && mode == DrawnGestures.MODE_BOTH) {
                            getString(R.string.drawn_single_stroke_note, action)
                        } else {
                            action
                        }
                        setOnPreferenceClickListener {
                            editDrawn(code)
                            true
                        }
                    }
                )
            }
        }

        private fun storeDrawn(gestures: Map<String, String>) {
            prefs.drawnGestures = DrawnGestures.encode(gestures)
            refreshDrawnGestures(prefs.gestureMode)
        }

        private fun saveDrawn(code: String, binding: GestureBinding) {
            val gestures = DrawnGestures.decode(prefs.drawnGestures)
            gestures[code] = binding.encode()
            storeDrawn(gestures)
        }

        private fun editDrawn(code: String) {
            val options = arrayOf(
                getString(R.string.drawn_change_action),
                getString(R.string.drawn_redraw),
                getString(R.string.drawn_delete),
            )
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(DrawnGestures.arrows(code))
                .setItems(options) { _, which ->
                    val gestures = DrawnGestures.decode(prefs.drawnGestures)
                    val encoded = gestures[code] ?: return@setItems
                    when (which) {
                        0 -> pickBinding(
                            DrawnGestures.arrows(code), GestureBinding.decode(encoded).action,
                            allowNone = false,
                        ) { saveDrawn(code, it) }
                        1 -> recordShape(replacing = code) { drawn ->
                            // Same action, new shape, same place in the list.
                            val redrawn = LinkedHashMap<String, String>()
                            for ((key, value) in DrawnGestures.decode(prefs.drawnGestures)) {
                                when (key) {
                                    code -> redrawn[drawn] = value
                                    drawn -> {} // the shape it now takes over
                                    else -> redrawn[key] = value
                                }
                            }
                            storeDrawn(redrawn)
                        }
                        else -> {
                            gestures.remove(code)
                            storeDrawn(gestures)
                        }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        /**
         * The recorder: a pad to draw on. The drawing is read as its sequence of
         * straight strokes and the pad answers with that clean shape — the proposal;
         * drawing again replaces it, "Use it" hands the shape's code to [onDone].
         */
        private fun recordShape(replacing: String?, onDone: (String) -> Unit) {
            val context = requireContext()
            val dp = resources.displayMetrics.density
            val existing = DrawnGestures.decode(prefs.drawnGestures)
            val mode = prefs.gestureMode
            val label = TextView(context).apply {
                gravity = Gravity.CENTER
                textSize = 15f
                minLines = 3
                setText(R.string.drawn_pad_hint)
            }
            val pad = GestureTrailView(context).apply {
                interactive = true
                setColor(context.getColor(prefs.accentColorRes))
                background = GradientDrawable().apply {
                    cornerRadius = 16 * dp
                    setColor(0x14808080)
                    setStroke(dp.toInt().coerceAtLeast(1), 0x66808080)
                }
            }
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val side = (20 * dp).toInt()
                setPadding(side, (8 * dp).toInt(), side, 0)
                addView(label)
                addView(
                    pad,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, (280 * dp).toInt()
                    ).apply { topMargin = (8 * dp).toInt() }
                )
            }
            var code = ""
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.drawn_draw_title)
                .setView(box)
                .setPositiveButton(R.string.drawn_use) { _, _ ->
                    if (code.isNotEmpty()) onDone(code)
                }
                .setNegativeButton(R.string.cancel, null)
                .create()
            pad.onProgress = { strokes, finished ->
                val drawn = DrawnGestures.code(strokes)
                val valid = DrawnGestures.isValid(drawn)
                val arrows = DrawnGestures.arrows(drawn)
                label.text = when {
                    strokes.isEmpty() -> getString(
                        if (finished) R.string.drawn_pad_too_short else R.string.drawn_pad_hint
                    )
                    !valid -> getString(R.string.drawn_pad_too_long, DrawnGestures.MAX_STROKES)
                    !finished -> arrows
                    else -> {
                        val taken = existing[drawn].takeIf { drawn != replacing }
                        val note = when {
                            taken != null -> getString(
                                R.string.drawn_pad_replaces,
                                bindingSummary(GestureBinding.decode(taken)),
                            )
                            drawn.length == 1 && mode == DrawnGestures.MODE_BOTH ->
                                getString(R.string.drawn_pad_single_note)
                            else -> getString(R.string.drawn_pad_retry)
                        }
                        getString(R.string.drawn_pad_recognized, arrows) + "\n" + note
                    }
                }
                code = if (finished && valid) drawn else ""
                if (finished) {
                    if (valid) pad.showIdeal(drawn) else pad.clear()
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = code.isNotEmpty()
            }
            dialog.show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
        }

        private fun promptEnableLockService() {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.lock_needs_service_title)
                .setMessage(R.string.lock_needs_service_message)
                .setPositiveButton(R.string.open_settings) { _, _ ->
                    LockService.openAccessibilitySettings(requireContext())
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    class AppearanceFragment : BaseFragment() {
        private val executor = Executors.newSingleThreadExecutor()

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_appearance, rootKey)
            findPreference<Preference>(Prefs.KEY_ICON_PACK)?.setOnPreferenceClickListener {
                pickIconPack()
                true
            }
        }

        override fun onResume() {
            super.onResume()
            refreshIconPackSummary()
        }

        override fun onDestroy() {
            executor.shutdown()
            super.onDestroy()
        }

        private fun refreshIconPackSummary() {
            val pref = findPreference<Preference>(Prefs.KEY_ICON_PACK) ?: return
            val pkg = prefs.iconPackPackage
            if (pkg.isEmpty()) {
                pref.summary = getString(R.string.pref_icon_pack_none)
                return
            }
            val appContext = requireContext().applicationContext
            executor.execute {
                val label = fr.arichard.lastlauncher.apps.IconPacks.labelOf(appContext, pkg)
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    pref.summary = label ?: getString(R.string.pref_icon_pack_missing)
                }
            }
        }

        private fun pickIconPack() {
            val appContext = requireContext().applicationContext
            executor.execute {
                val packs = fr.arichard.lastlauncher.apps.IconPacks.installed(appContext)
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    if (packs.isEmpty()) {
                        Toast.makeText(
                            requireContext(), R.string.pref_icon_pack_empty, Toast.LENGTH_SHORT
                        ).show()
                    }
                    val items = listOf(
                        AppPickerDialog.Item(getString(R.string.pref_icon_pack_none), icon(R.drawable.ic_apps))
                    ) + packs.map { AppPickerDialog.Item(it.label, it.icon) }
                    val current = prefs.iconPackPackage
                    val checked = packs.indexOfFirst { it.packageName == current } + 1
                    AppPickerDialog.singleChoice(
                        requireContext(), getString(R.string.pref_icon_pack), items, checked,
                    ) { which ->
                        prefs.iconPackPackage = if (which == 0) "" else packs[which - 1].packageName
                        repo.syncIconPack()
                        refreshIconPackSummary()
                    }
                }
            }
        }
    }

    class AppsFragment : BaseFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_apps, rootKey)

            findPreference<Preference>("hidden_apps")?.setOnPreferenceClickListener {
                pickAppsByPackage(getString(R.string.pref_hidden_apps), prefs.hiddenApps) {
                    prefs.hiddenApps = it.toSet()
                }
                true
            }

            findPreference<Preference>("drawers")?.setOnPreferenceClickListener {
                showDrawersDialog()
                true
            }

            findPreference<Preference>("park_pick")?.setOnPreferenceClickListener {
                pickParkedApps()
                true
            }
        }

        /** Manual park selection: multi-choice in multi mode, single pick otherwise. */
        private fun pickParkedApps() {
            val apps = repo.apps
            if (apps.isEmpty()) return
            if (prefs.parkMulti) {
                val current = prefs.parkedApps()
                val items = apps.map { AppPickerDialog.Item(it.label, repo.icon(it)) }
                val checked = BooleanArray(apps.size) { apps[it].componentKey in current }
                AppPickerDialog.multiChoice(
                    requireContext(), getString(R.string.pref_park_pick), items, checked
                ) {
                    prefs.setParkedApps(
                        apps.indices.filter { checked[it] }.map { apps[it].componentKey }
                    )
                }
            } else {
                pickComponentWithDefault(
                    getString(R.string.pref_park_pick), getString(R.string.park_pick_none),
                    prefs.parkedApps().firstOrNull() ?: "",
                ) { key ->
                    prefs.setParkedApps(if (key.isEmpty()) emptyList() else listOf(key))
                }
            }
        }

        /** Lists the configured drawers; pick one to edit, or add a new one. */
        private fun showDrawersDialog() {
            val drawers = prefs.drawers()
            val labels = drawers.map {
                AppPickerDialog.Item(it.name, icon(R.drawable.ic_apps))
            } + AppPickerDialog.Item("＋ " + getString(R.string.drawer_add), icon(R.drawable.ic_edit))
            AppPickerDialog.singleChoice(
                requireContext(), getString(R.string.pref_drawers), labels, -1
            ) { which ->
                if (which < drawers.size) editDrawer(drawers[which].index)
                else promptText(getString(R.string.drawer_add_title), "") { name ->
                    val index = prefs.addDrawer(name)
                    if (index >= 0) editDrawer(index)
                }
            }
        }

        private fun editDrawer(index: Int) {
            val drawer = prefs.drawer(index)
            val actions = mutableListOf(
                AppPickerDialog.Item(getString(R.string.drawer_edit_apps), icon(R.drawable.ic_apps)),
                AppPickerDialog.Item(getString(R.string.drawer_rename), icon(R.drawable.ic_edit)),
            )
            if (prefs.drawers().size > 1) {
                actions.add(
                    AppPickerDialog.Item(getString(R.string.drawer_delete), icon(R.drawable.ic_delete))
                )
            }
            AppPickerDialog.singleChoice(requireContext(), drawer.name, actions, -1) { which ->
                when (which) {
                    0 -> pickDrawerApps(index)
                    1 -> promptText(getString(R.string.drawer_rename), drawer.name) { name ->
                        prefs.saveDrawer(index, name, drawer.apps)
                    }
                    2 -> prefs.deleteDrawer(index)
                }
            }
        }

        private fun pickDrawerApps(index: Int) {
            val apps = repo.apps
            val drawer = prefs.drawer(index)
            val items = apps.map { AppPickerDialog.Item(it.label, repo.icon(it)) }
            val checked = BooleanArray(apps.size) { apps[it].componentKey in drawer.apps }
            AppPickerDialog.multiChoice(requireContext(), drawer.name, items, checked) {
                prefs.saveDrawer(
                    index, drawer.name,
                    apps.indices.filter { checked[it] }.map { apps[it].componentKey }
                )
            }
        }

        private fun promptText(title: String, initial: String, onOk: (String) -> Unit) {
            val context = requireContext()
            val input = android.widget.EditText(context).apply {
                setText(initial)
                setSingleLine()
                setHint(R.string.drawer_name_hint)
            }
            val pad = (20 * resources.displayMetrics.density).toInt()
            val container = android.widget.FrameLayout(context).apply {
                setPadding(pad, pad / 2, pad, 0)
                addView(input)
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(container)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    onOk(input.text.toString().trim())
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    class NotificationsFragment : BaseFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_notifications, rootKey)
            findPreference<Preference>("notif_access")?.setOnPreferenceClickListener {
                NotifListener.requestAccess(requireContext())
                true
            }
        }

        override fun onResume() {
            super.onResume()
            // Access is granted on another screen; refresh the summary on return.
            findPreference<Preference>("notif_access")?.let { pref ->
                pref.summary = if (NotifListener.hasAccess(requireContext())) {
                    getString(R.string.pref_notif_access_on)
                } else {
                    getString(R.string.pref_notif_access_summary)
                }
            }
        }
    }

    class UpdatesFragment : BaseFragment() {

        private val executor = Executors.newSingleThreadExecutor()

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs_updates, rootKey)
            findPreference<Preference>("version")?.summary = BuildConfig.VERSION_NAME
            findPreference<Preference>("whats_new")?.setOnPreferenceClickListener {
                val text = fr.arichard.lastlauncher.update.ReleaseNotes.all(requireContext())
                    .joinToString("\n\n") { (v, items) ->
                        getString(R.string.release_notes_version, v) + "\n" + items.joinToString("\n")
                    }
                com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.release_notes_title)
                    .setMessage(text)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                true
            }
            findPreference<Preference>(Prefs.KEY_BETA_UPDATES)?.setOnPreferenceChangeListener { _, _ ->
                // Whatever the other channel had found or downloaded no longer applies.
                val appContext = requireContext().applicationContext
                executor.execute { UpdateManager.onChannelChanged(appContext) }
                true
            }
            findPreference<Preference>("check_now")?.setOnPreferenceClickListener { pref ->
                checkForUpdatesNow(pref)
                true
            }
        }

        override fun onDestroy() {
            executor.shutdown()
            super.onDestroy()
        }

        private fun checkForUpdatesNow(pref: Preference) {
            val context = requireContext()
            pref.summary = getString(R.string.update_checking)
            pref.isEnabled = false
            executor.execute {
                val result = UpdateManager.check(context, allowDownload = true)
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    pref.isEnabled = true
                    pref.summary = when (result.status) {
                        UpdateManager.Status.UP_TO_DATE ->
                            getString(R.string.update_up_to_date, result.version)
                        UpdateManager.Status.UPDATE_READY -> {
                            UpdateManager.install(context, result.version!!)
                            getString(R.string.update_found, result.version)
                        }
                        UpdateManager.Status.UPDATE_DEFERRED ->
                            getString(R.string.update_deferred, result.version)
                        UpdateManager.Status.ERROR ->
                            getString(R.string.update_error, result.detail ?: "?")
                    }
                }
            }
        }
    }
}
