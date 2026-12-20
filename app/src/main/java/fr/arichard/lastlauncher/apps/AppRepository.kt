package fr.arichard.lastlauncher.apps

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import fr.arichard.lastlauncher.settings.Prefs
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * In-memory catalog of every launchable app. Loaded once on startup, refreshed when
 * packages change; the UI thread only ever reads immutable snapshots, so the home
 * screen never blocks on the PackageManager.
 */
class AppRepository(private val context: Context) {

    @Volatile
    var apps: List<AppEntry> = emptyList()
        private set

    /** Prediction base scores (pkg -> score) used to rank equal search matches. */
    @Volatile
    var usageBoost: Map<String, Double> = emptyMap()

    private val iconCache = ConcurrentHashMap<String, Drawable>()
    private val iconLoads = ConcurrentHashMap.newKeySet<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val iconNotify = Runnable { listeners.forEach { it() } }
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "app-repo").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Package of the pack last applied to [iconCache]; empty = system icons. */
    @Volatile
    private var appliedPack: String = ""

    @Volatile
    private var loadedPack: LoadedIconPack? = null

    @Volatile
    private var loadedDay: Int = 0

    /** Bumped whenever [iconCache] is cleared, so a load that started earlier cannot refill it. */
    @Volatile
    private var iconGeneration: Int = 0

    fun addListener(listener: () -> Unit) = listeners.add(listener)
    fun removeListener(listener: () -> Unit) = listeners.remove(listener)

    /** Reloads the app list in the background and notifies listeners on the main thread. */
    fun load() {
        executor.execute {
            try {
                reload()
            } catch (e: Exception) {
                Log.w(TAG, "App list load failed", e)
            }
        }
    }

    /**
     * Re-reads the chosen icon pack when the preference changed (settings picker,
     * backup import). No-op when the same pack is already applied.
     */
    fun syncIconPack() {
        executor.execute {
            try {
                val wanted = Prefs(context).iconPackPackage
                val packMissing = wanted.isNotEmpty() && loadedPack == null
                if (wanted == appliedPack && !packMissing) return@execute
                applyPack(wanted)
                rewarmIcons()
            } catch (e: Exception) {
                Log.w(TAG, "Icon pack sync failed", e)
            }
        }
    }

    /** Calendar packs change drawable at local midnight. */
    fun refreshCalendarIcons() {
        executor.execute {
            try {
                val pack = loadedPack ?: return@execute
                if (!pack.hasCalendars) return@execute
                val day = LocalDate.now().dayOfMonth
                if (day == loadedDay) return@execute
                loadedDay = day
                rewarmIcons()
            } catch (e: Exception) {
                Log.w(TAG, "Calendar icon refresh failed", e)
            }
        }
    }

    private fun reload() {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val list = resolved.mapNotNull { ri ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            if (ai.packageName == context.packageName) return@mapNotNull null
            AppEntry(ai.packageName, ai.name, ri.loadLabel(pm).toString())
        }.distinctBy { it.componentKey }
            .sortedBy { it.normalizedLabel }
        apps = list
        applyPack(Prefs(context).iconPackPackage)
        iconGeneration++
        iconCache.clear()
        mainHandler.post { listeners.forEach { it() } }
        warmIcons(list)
        mainHandler.post { listeners.forEach { it() } }
    }

    private fun applyPack(wanted: String) {
        appliedPack = wanted
        loadedPack = IconPacks.load(context, wanted)
        loadedDay = LocalDate.now().dayOfMonth
    }

    private fun rewarmIcons() {
        iconGeneration++
        iconCache.clear()
        mainHandler.post { listeners.forEach { it() } }
        warmIcons(apps)
        mainHandler.post { listeners.forEach { it() } }
    }

    private fun warmIcons(list: List<AppEntry>) {
        for (entry in list) {
            if (!iconCache.containsKey(entry.componentKey)) loadIcon(entry)
        }
    }

    /**
     * A drawable the caller may bind to one view, or null while the load is in
     * flight. Each call returns its own instance: one Drawable cannot be shown
     * by two ImageViews at once.
     */
    fun icon(entry: AppEntry): Drawable? {
        iconCache[entry.componentKey]?.let { return copyIcon(it) }
        if (iconLoads.add(entry.componentKey)) {
            executor.execute {
                try {
                    loadIcon(entry)
                } finally {
                    iconLoads.remove(entry.componentKey)
                }
            }
        }
        return null
    }

    /** Loads (and caches) an icon; call from the repo executor only. */
    private fun loadIcon(entry: AppEntry): Drawable? {
        iconCache[entry.componentKey]?.let { return it }
        val generation = iconGeneration
        return try {
            val pm = context.packageManager
            val system = pm.getActivityIcon(
                android.content.ComponentName(entry.packageName, entry.activityName)
            )
            val pack = loadedPack
            val icon = if (pack != null) pack.resolve(entry, system, loadedDay) else system
            if (generation != iconGeneration) return null
            iconCache[entry.componentKey] = icon
            mainHandler.removeCallbacks(iconNotify)
            mainHandler.post(iconNotify)
            icon
        } catch (e: Exception) {
            Log.w(TAG, "Icon load failed for ${entry.componentKey}", e)
            null
        }
    }

    private fun copyIcon(icon: Drawable): Drawable =
        icon.constantState?.newDrawable(context.resources)?.mutate() ?: icon

    fun visibleApps(hidden: Set<String>): List<AppEntry> =
        apps.filter { it.packageName !in hidden }

    fun byPackage(pkg: String): AppEntry? = apps.firstOrNull { it.packageName == pkg }

    fun byComponentKey(key: String): AppEntry? = apps.firstOrNull { it.componentKey == key }

    /**
     * Ranks apps against [query]: prefix > word prefix > initials > substring >
     * subsequence; ties broken by how often the user opens the app.
     */
    fun search(query: String, hidden: Set<String>): List<AppEntry> {
        val q = AppEntry.normalize(query)
        if (q.isEmpty()) return visibleApps(hidden)
        val boost = usageBoost
        return apps.asSequence()
            .filter { it.packageName !in hidden }
            .mapNotNull { entry ->
                val score = matchScore(entry, q)
                if (score <= 0) null else Triple(entry, score, boost[entry.packageName] ?: 0.0)
            }
            .sortedWith(
                compareByDescending<Triple<AppEntry, Int, Double>> { it.second }
                    .thenByDescending { it.third }
                    .thenBy { it.first.normalizedLabel }
            )
            .map { it.first }
            .toList()
    }

    private fun matchScore(entry: AppEntry, q: String): Int {
        val n = entry.normalizedLabel
        return when {
            n.startsWith(q) -> 100
            n.split(' ', '-', '.').any { it.startsWith(q) } -> 80
            entry.initials.startsWith(q) -> 65
            n.contains(q) -> 50
            entry.packageTokens.any { it.startsWith(q) } -> 45
            isSubsequence(q, n) -> 20
            else -> 0
        }
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.length > haystack.length) return false
        var i = 0
        for (c in haystack) {
            if (i < needle.length && needle[i] == c) i++
        }
        return i == needle.length
    }

    private companion object {
        const val TAG = "AppRepository"
    }
}
