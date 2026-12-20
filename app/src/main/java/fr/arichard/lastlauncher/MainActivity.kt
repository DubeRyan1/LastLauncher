package fr.arichard.lastlauncher

import android.Manifest
import android.app.ActivityOptions
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.util.TypedValue
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import fr.arichard.lastlauncher.apps.AppEntry
import fr.arichard.lastlauncher.apps.AppRepository
import fr.arichard.lastlauncher.calendar.Agenda
import fr.arichard.lastlauncher.calendar.CalendarFeed
import fr.arichard.lastlauncher.command.CommandProcessor
import fr.arichard.lastlauncher.command.SearchMode
import fr.arichard.lastlauncher.databinding.ActivityMainBinding
import fr.arichard.lastlauncher.gesture.DrawnGestures
import fr.arichard.lastlauncher.gesture.GestureAction
import fr.arichard.lastlauncher.gesture.GestureBinding
import fr.arichard.lastlauncher.lock.LockService
import fr.arichard.lastlauncher.notify.MediaWatch
import fr.arichard.lastlauncher.notify.NotifListener
import fr.arichard.lastlauncher.predict.AmbientState
import fr.arichard.lastlauncher.predict.Calibration
import fr.arichard.lastlauncher.predict.ContextSignals
import fr.arichard.lastlauncher.predict.PredictionEngine
import fr.arichard.lastlauncher.settings.InsightsActivity
import fr.arichard.lastlauncher.settings.Prefs
import fr.arichard.lastlauncher.settings.SettingsActivity
import fr.arichard.lastlauncher.ui.AppAdapter
import fr.arichard.lastlauncher.ui.AppPickerDialog
import fr.arichard.lastlauncher.ui.WheelDrawer
import fr.arichard.lastlauncher.ui.StatusLine
import fr.arichard.lastlauncher.update.UpdateManager
import fr.arichard.lastlauncher.weather.WeatherProvider
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * The home screen. One page, three predicted apps, a type-to-launch command bar and
 * a handful of gestures — nothing else to manage.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var repo: AppRepository
    private lateinit var adapter: AppAdapter

    private var allAppsOpen = false
    private var searchMode = SearchMode.SMART
    private var pendingUpdateVersion: String? = null
    private val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "main-io") }
    private val repoListener: () -> Unit = { onAppsChanged() }
    private val notifListener: () -> Unit = { onNotificationsChanged() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = Prefs(this)
        repo = (application as LauncherApp).repo

        setupInsets()
        setupColumn()
        setupGestures()
        setupSearch()
        setupSuggestionClicks()
        setupDrawer()
        binding.updatePill.setOnClickListener {
            haptic(binding.updatePill)
            pendingUpdateVersion?.let { v -> UpdateManager.install(this, v) }
        }
        binding.clock.setOnClickListener { launchClockTarget() }
        binding.weather.setOnClickListener { launchWeatherTarget() }
        binding.starterPill.setOnClickListener {
            haptic(binding.starterPill)
            showStarterPicker()
        }
        setupContextualLongPress()
        setupDragWatcher()
        setupAgenda()
        setupMusic()
        setupPark()
        repo.addListener(repoListener)
        NotifListener.addListener(notifListener)
    }

    private var releaseNotesDialog: androidx.appcompat.app.AlertDialog? = null

    /** After an update: one dialog listing every unseen version (skipped ones included). */
    private fun showReleaseNotesIfUpdated() {
        if (releaseNotesDialog?.isShowing == true) return
        val notes = fr.arichard.lastlauncher.update.ReleaseNotes.pending(this)
        if (notes.isEmpty()) {
            fr.arichard.lastlauncher.update.ReleaseNotes.markSeen(this)
            return
        }
        val view = layoutInflater.inflate(R.layout.dialog_release_notes, null)
        val text = android.text.SpannableStringBuilder()
        notes.forEachIndexed { index, (version, items) ->
            if (index > 0) text.append("\n\n")
            val start = text.length
            text.append(getString(R.string.release_notes_version, version))
            text.setSpan(
                android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, text.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            items.forEach { text.append("\n").append(it) }
        }
        view.findViewById<TextView>(R.id.release_notes_text).text = text
        val checkbox = view.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(
            R.id.release_notes_show_checkbox
        )
        checkbox.isChecked = true
        releaseNotesDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.release_notes_title)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener {
                if (!isChangingConfigurations) {
                    prefs.showReleaseNotes = checkbox.isChecked
                    fr.arichard.lastlauncher.update.ReleaseNotes.markSeen(this)
                }
            }
            .show()
    }

    /** Long-pressing a home-screen element jumps straight to its settings domain. */
    private fun setupContextualLongPress() {
        fun View.opensSettings(screen: String) {
            setOnLongClickListener {
                haptic(this)
                SettingsActivity.open(this@MainActivity, screen)
                true
            }
        }
        binding.clock.opensSettings(SettingsActivity.SCREEN_CLOCK_WEATHER)
        binding.date.opensSettings(SettingsActivity.SCREEN_CLOCK_WEATHER)
        binding.weather.opensSettings(SettingsActivity.SCREEN_CLOCK_WEATHER)
        binding.statusLine.opensSettings(SettingsActivity.SCREEN_APPEARANCE)
        binding.ticker.opensSettings(SettingsActivity.SCREEN_NOTIFICATIONS)
        binding.searchBar.opensSettings(SettingsActivity.SCREEN_GENERAL)
        // Deliberately NOT on suggestionsBlock: a long-clickable row would swallow
        // every touch starting on it, killing the paging swipe there — and a slow
        // swipe attempt used to long-press into Settings instead of switching apps.
        // (Suggestions settings stay reachable from the main Settings list.)
    }

    override fun onDestroy() {
        repo.removeListener(repoListener)
        NotifListener.removeListener(notifListener)
        ioExecutor.shutdown()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        applyAppearance()
        repo.syncIconPack()
        repo.refreshCalendarIcons()
        loadDrawnGestures()
        resetToHome()
        updateStarterPill()
        refreshSuggestions()
        // One permission dialog per resume: a request made while another is
        // pending comes back cancelled, and its "asked" flag would be burnt.
        val askedBefore = prefs.btPermissionAsked to prefs.calendarPermissionAsked
        maybeRequestBluetoothPermission()
        maybeRequestCalendarPermission()
        if (askedBefore == (prefs.btPermissionAsked to prefs.calendarPermissionAsked)) {
            maybeRequestWifiNamePermission()
            // Not on top of a permission request: the notes stay pending until a clean resume.
            showReleaseNotesIfUpdated()
        }
        checkForUpdate()
        setupStatusLine()
        NotifListener.ensureBound(this)
        startTicker()
        refreshWeather()
        refreshAgenda()
        registerAgendaObserver()
        MediaWatch.start(this) { renderMusic() }
        updateNewAppSpot()
    }

    override fun onPause() {
        super.onPause()
        stopHints()
        stopTicker()
        stopNewAppSpot()
        unregisterStatusReceiver()
        unregisterAgendaObserver()
        MediaWatch.stop()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // Home pressed while already home is a toggle: bar closed → summon it,
        // keyboard up; bar open (typing, all-apps, or just the keyboard) → back to
        // the clean state. The activity is PAUSED (not resumed) while onNewIntent
        // runs even when it was in front, so the test for "was already home" is
        // STARTED (visible); returning from an app arrives stopped, keyboard-free.
        val searchWasOpen = allAppsOpen || binding.searchInput.text.isNotEmpty() || imeVisible
        resetToHome()
        if (!searchWasOpen &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        ) {
            focusSearch(show = true)
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun onBackPressed() {
        // A launcher never finishes; back just closes overlays.
        if (anyDrawerOpen) {
            closeDrawers(animate = true)
        } else if (agendaShownByGesture) {
            agendaShownByGesture = false
            renderAgenda()
        } else if (allAppsOpen || binding.searchInput.text.isNotEmpty()) {
            resetToHome()
        }
    }

    // ---------------------------------------------------------------- setup

    // Live IME state; also feeds the home-press toggle ("is the bar open?").
    private var imeVisible = false

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            binding.content.setPadding(
                binding.content.paddingLeft, bars.top,
                binding.content.paddingRight, bars.bottom
            )
            // Whatever summons the keyboard takes over from the drawers.
            val nowVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (nowVisible && !imeVisible && anyDrawerOpen) closeDrawers(animate = true)
            val changed = nowVisible != imeVisible
            imeVisible = nowVisible
            if (changed) {
                // Same layout pass as the padding change: the clock makes room
                // before the column is measured, not a frame later.
                applyClockCompaction()
                // The floating slots and hints anchor to the trio, which the
                // keyboard shifts: re-place them once the insets settle.
                binding.root.post {
                    updateNewAppSpot()
                    placeHints()
                }
            }
            insets
        }
    }

    /**
     * Keyboard-up geometry. The column loses about half the screen to the IME, so:
     * the agenda yields height to the trio inside the column's own measure pass
     * (HomeColumn); the results panel clips its rows itself (its parents disable
     * clipChildren for the trio glow, so a long list painted past the panel over
     * the status line); and whenever the middle area moves — keyboard up or down,
     * agenda growing or shrinking — the hints and floating slots re-anchor to
     * the trio. That live re-anchoring is also what keeps the slots from freezing
     * a keyboard shift into their margin.
     */
    private fun setupColumn() {
        binding.results.clipToOutline = true
        binding.content.flex = binding.middle
        binding.content.yielder = binding.agenda
        binding.content.flexMin = {
            val block = binding.suggestionsBlock
            block.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val lp = block.layoutParams as android.view.ViewGroup.MarginLayoutParams
            block.measuredHeight + lp.bottomMargin + (8 * resources.displayMetrics.density).toInt()
        }
        binding.middle.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) {
                // Posted: layout params must not change mid-layout.
                binding.root.post {
                    placeHints()
                    repositionSlots()
                }
            }
        }
    }

    /**
     * The gesture hints center on the SCREEN — except with the keyboard up, when
     * the screen center is exactly where the trio's labels land. They then sit on
     * the trio's icon line, width-capped to the free margin beside the trio, so
     * they read as its flanking labels instead of colliding with it.
     */
    private fun placeHints() {
        val root = binding.root
        if (root.height == 0) return
        val density = resources.displayMetrics.density
        var shift = 0f
        var maxWidth = (HINT_MAX_WIDTH_DP * density).toInt()
        if (imeVisible && binding.suggestLeft.height > 0) {
            val loc = IntArray(2)
            binding.suggestLeft.getLocationInWindow(loc)
            val rootLoc = IntArray(2)
            root.getLocationInWindow(rootLoc)
            // Icon circle center: 60 dp frame at the top of the side column.
            val iconCenter = loc[1] - rootLoc[1] + 30 * density
            shift = iconCenter - root.height / 2f
            val blockWidth = binding.suggestionsBlock.width
            if (blockWidth > 0) {
                val free = ((root.width - blockWidth) / 2 - 8 * density).toInt()
                maxWidth = maxWidth.coerceAtMost(free.coerceAtLeast((60 * density).toInt()))
            }
        }
        for (hint in listOf(binding.hintLeft, binding.hintRight)) {
            hint.translationY = shift
            if (hint.maxWidth != maxWidth) hint.maxWidth = maxWidth // setter relayouts unconditionally
        }
    }

    /** True while the keyboard is up and the setting asks the clock line to make room. */
    private fun clockCompact(): Boolean = imeVisible && prefs.clockCompactWithKeyboard

    /**
     * Shrinks the clock line while typing (setting, on by default): the 64 sp
     * digits drop to 44 sp and lose most of their top margin, and the weather
     * chip beside them keeps its half-of-the-clock proportion. Static styling —
     * the IME's own slide covers the change.
     */
    private fun applyClockCompaction() {
        val compact = clockCompact()
        binding.clock.setTextSize(
            TypedValue.COMPLEX_UNIT_SP, if (compact) CLOCK_SP_COMPACT else CLOCK_SP
        )
        val lp = binding.clockRow.layoutParams as android.widget.LinearLayout.LayoutParams
        val wantTop = ((if (compact) 10 else 28) * resources.displayMetrics.density).toInt()
        if (lp.topMargin != wantTop) {
            lp.topMargin = wantTop
            binding.clockRow.layoutParams = lp
        }
        sizeWeatherChip()
    }

    // Manual swipe tracking so we know the finger count, which GestureDetector hides.
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var maxPointers = 1

    // Suggestion-swipe capture lives at dispatch level: the paging gesture must work
    // wherever it starts in the band — including ON the suggestion icons, which
    // consume touches and made row-level swipes die silently in the view hierarchy.
    private var suggDispatchCandidate = false
    private var suggDispatchClaimed = false
    private var musicDispatchCandidate = false
    private var musicDispatchClaimed = false

    // A swipe on a floating slot that holds several apps turns it to the next one.
    // The slots overlap the suggestion band, so they are tested first and win.
    private var slotDispatchCandidate = SLOT_NONE
    private var slotDispatchClaimed = false
    private var slotDispatchFired = false

    /** Whether the DOWN at ([x], [y]) landed on [view] (window coordinates). */
    private fun downInView(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val rootLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        val left = (loc[0] - rootLoc[0]).toFloat()
        val top = (loc[1] - rootLoc[1]).toFloat()
        return x >= left && x <= left + view.width && y >= top && y <= top + view.height
    }

    /** Claims the stream for a dispatch-level gesture: cancels whatever view was
     *  tracking a tap or long-press under the finger. */
    private fun claimDispatchGesture(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                downTime = ev.eventTime
                maxPointers = 1
                suggSwipeActive = false
                suggDispatchClaimed = false
                musicDispatchClaimed = false
                slotDispatchClaimed = false
                slotDispatchFired = false
                slotDispatchCandidate = slotUnder(ev.x, ev.y)
                val edge = 40 * resources.displayMetrics.density
                suggDispatchCandidate = slotDispatchCandidate == SLOT_NONE &&
                    binding.suggestionsBlock.visibility == View.VISIBLE &&
                    downInSuggestions() &&
                    ev.x > edge && ev.x < binding.root.width - edge // edges = drawer pulls
                musicDispatchCandidate = downInView(binding.musicRow, ev.x, ev.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = maxOf(maxPointers, ev.pointerCount)
                suggDispatchCandidate = false // two-finger swipes run gesture actions
                musicDispatchCandidate = false
                if (!slotDispatchClaimed) slotDispatchCandidate = SLOT_NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                // Any direction counts on a slot: it is a small round target, and
                // leaving the touch slop already rules out a tap or a long-press lift.
                if (slotDispatchCandidate != SLOT_NONE && !slotDispatchClaimed &&
                    kotlin.math.hypot(dx, dy) > slop * 1.5f
                ) {
                    slotDispatchClaimed = true
                    claimDispatchGesture(ev)
                }
                if (slotDispatchClaimed) {
                    if (!slotDispatchFired &&
                        kotlin.math.hypot(dx, dy) >= SLOT_SWIPE_DP * resources.displayMetrics.density
                    ) {
                        slotDispatchFired = true
                        // Left / up = next, right / down = back — the trio's convention.
                        val forward = if (abs(dx) >= abs(dy)) dx < 0 else dy < 0
                        turnSlot(slotDispatchCandidate, forward)
                    }
                    return true
                }
                if (musicDispatchCandidate && !musicDispatchClaimed &&
                    abs(dx) > slop * 1.5f && abs(dx) > abs(dy) * 1.2f
                ) {
                    musicDispatchClaimed = true
                    claimDispatchGesture(ev)
                }
                if (musicDispatchClaimed) return true
                if (suggDispatchCandidate && !suggDispatchClaimed &&
                    abs(dx) > slop * 1.5f && abs(dx) > abs(dy) * 1.2f
                ) {
                    suggDispatchClaimed = true
                    claimDispatchGesture(ev)
                }
                if (suggDispatchClaimed) {
                    updateSuggestionSwipe(ev)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (slotDispatchClaimed) {
                    slotDispatchClaimed = false
                    slotDispatchCandidate = SLOT_NONE
                    return true
                }
                if (musicDispatchClaimed) {
                    musicDispatchClaimed = false
                    val dx = ev.x - downX
                    if (ev.actionMasked == MotionEvent.ACTION_UP &&
                        abs(dx) >= MUSIC_SKIP_PX * resources.displayMetrics.density
                    ) {
                        haptic(binding.musicRow)
                        // Swipe left = next track, swipe right = previous.
                        if (dx < 0) MediaWatch.next() else MediaWatch.previous()
                    }
                    return true
                }
                if (suggDispatchClaimed) {
                    suggDispatchClaimed = false
                    finishSuggestionSwipe(
                        ev.x - downX, ev.x, ev.y,
                        confirmed = ev.actionMasked == MotionEvent.ACTION_UP,
                    )
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun setupGestures() {
        // Double-tap and long-press still come from GestureDetector; swipes are tracked
        // manually below to distinguish one- from two-finger horizontal gestures.
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (prefs.doubleTapLock) lockScreen()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                // A tap on the open home area dismisses whatever drawers are out.
                if (anyDrawerOpen) {
                    haptic(binding.root)
                    closeDrawers(animate = true)
                    return true
                }
                return false
            }

            override fun onLongPress(e: MotionEvent) {
                haptic(binding.root)
                SettingsActivity.open(this@MainActivity)
            }
        })
        binding.root.isClickable = true
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val edgeZone = 40 * resources.displayMetrics.density
        binding.root.setOnTouchListener { v, event ->
            // ACTION_DOWN must be handled before the detector sees it: a pending drawer pull
            // disables long-press so a hesitant edge grab doesn't open Settings instead.
            // (downX/downY/downTime/maxPointers are recorded in dispatchTouchEvent, which
            // sees every stream — including the ones the suggestion icons consume.)
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                drawerDragging = false
                drawerCandidateSide = drawerEdgeCandidate(event.x, v.width, edgeZone)
                // A hesitant start to a drawer pull or a suggestion swipe (claimed at
                // dispatch level) must not fire the long-press Settings shortcut.
                detector.setIsLongpressEnabled(
                    drawerCandidateSide == 0 && !suggDispatchCandidate
                )
                beginDrawn(event)
                if (drawerCandidateSide != 0) {
                    velocityTracker = android.view.VelocityTracker.obtain()
                    velocityTracker?.addMovement(event)
                }
            }
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // The drawer is a one-finger pull; a second finger cancels the
                    // candidacy — but never mid-drag, or release would settle the
                    // wrong side.
                    if (!drawerDragging) drawerCandidateSide = 0
                    // A drawn gesture is a one-finger shape: a second finger drops it.
                    if (drawnTracking) {
                        drawnTracking = false
                        binding.gestureTrail.clear()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    // Before the drawer logic: a shape in progress keeps a drawer from arming.
                    updateDrawn(event, touchSlop)
                    updateDrawerDrag(event, touchSlop)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.performClick()
                    val drawn = finishDrawn(event)
                    if (drawn) {
                        // The shape owned this touch: no swipe action on top of it.
                    } else if (drawerDragging) {
                        val vx = velocityTracker?.let {
                            it.addMovement(event)
                            it.computeCurrentVelocity(1000)
                            it.xVelocity
                        } ?: 0f
                        drawerForSide(drawerCandidateSide).settle(vx)
                        drawerDragging = false
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        handleSwipe(event.x - downX, event.y - downY, event.eventTime - downTime)
                    }
                    velocityTracker?.recycle()
                    velocityTracker = null
                    drawerCandidateSide = 0
                }
            }
            true
        }
    }

    /**
     * Which side (if any) an edge touch could pull the drawer from. The interactive pull
     * is a one-finger gesture, so it engages when APP_DRAWER is bound to either slot of
     * that edge's direction — the finger count only matters for the fling path.
     */
    private fun drawerEdgeCandidate(x: Float, width: Int, edgeZone: Float): Int {
        // Drawn-only mode: the edges belong to the shapes, no swipe pulls a drawer.
        if (prefs.gestureMode == DrawnGestures.MODE_DRAWN) return 0
        // Only that edge's own drawer being open blocks a fresh pull; the other side
        // stays independently pullable (both drawers can be open at once).
        if (x < edgeZone && !binding.leftDrawer.isVisibleAtAll) {
            edgeDrawerIndex(Prefs.KEY_GESTURE_LR_1, Prefs.KEY_GESTURE_LR_2)?.let {
                drawerCandidateIndex = it
                return -1
            }
        }
        if (x > width - edgeZone && !binding.rightDrawer.isVisibleAtAll) {
            edgeDrawerIndex(Prefs.KEY_GESTURE_RL_1, Prefs.KEY_GESTURE_RL_2)?.let {
                drawerCandidateIndex = it
                return 1
            }
        }
        return 0
    }

    /** Drawer index bound to one of [keys], or null when none targets a drawer. */
    private fun edgeDrawerIndex(vararg keys: String): Int? = keys.firstNotNullOfOrNull {
        val spec = GestureBinding.decode(prefs.gestureBinding(it))
        if (spec.action == GestureAction.APP_DRAWER) spec.drawerIndex else null
    }

    private fun updateDrawerDrag(event: MotionEvent, touchSlop: Int) {
        // Not an edge grab: a one-finger horizontal drag from anywhere still becomes
        // a live, finger-tracking pull when that direction's slot opens a drawer —
        // starting near the middle must feel the same as starting at the edge, not
        // "nothing moves, then it animates open at release".
        if (drawerCandidateSide == 0 && !drawerDragging && maxPointers == 1 &&
            prefs.gestureMode != DrawnGestures.MODE_DRAWN && !drawnHoldsDrawers
        ) {
            val dx = event.x - downX
            val dy = event.y - downY
            val bandDown = binding.suggestionsBlock.visibility == View.VISIBLE &&
                downInSuggestions() // that zone belongs to the suggestion swipe
            if (!bandDown && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                val key = if (dx > 0) Prefs.KEY_GESTURE_LR_1 else Prefs.KEY_GESTURE_RL_1
                val spec = GestureBinding.decode(prefs.gestureBinding(key))
                val side = if (dx > 0) -1 else 1
                if (spec.action == GestureAction.APP_DRAWER &&
                    !drawerForSide(side).isVisibleAtAll
                ) {
                    drawerCandidateSide = side
                    drawerCandidateIndex = spec.drawerIndex
                    if (velocityTracker == null) {
                        velocityTracker = android.view.VelocityTracker.obtain()
                        velocityTracker?.addMovement(event)
                    }
                }
            }
        }
        if (drawerCandidateSide == 0) return
        val dx = event.x - downX
        if (!drawerDragging) {
            if (abs(dx) < touchSlop || abs(dx) <= abs(event.y - downY)) return
            // Must pull inward: left edge drags right, right edge drags left.
            val inward = (drawerCandidateSide < 0 && dx > 0) || (drawerCandidateSide > 0 && dx < 0)
            if (!inward) { drawerCandidateSide = 0; return }
            drawerDragging = true
            drawerForSide(drawerCandidateSide)
                .bind(drawerContents(drawerCandidateIndex), drawerCandidateIndex)
        }
        val drawer = drawerForSide(drawerCandidateSide)
        // Inward finger travel maps straight to the open amount.
        drawer.dragBy(if (drawerCandidateSide < 0) dx else -dx)
    }

    private fun handleSwipe(
        dx: Float, dy: Float, dtMs: Long,
        fingers: Int = maxPointers.coerceIn(1, 2),
        fromDrawer: Boolean = false,
    ) {
        if (dtMs > 700) return
        val density = resources.displayMetrics.density
        val minDist = 90 * density
        if (abs(dx) > abs(dy) && abs(dx) > minDist) {
            // Across the suggestions row, a horizontal swipe pages the proposed trio.
            // (Not for swipes forwarded by a drawer: those never started on the row.)
            if (!fromDrawer &&
                binding.suggestionsBlock.visibility == View.VISIBLE && downInSuggestions()
            ) {
                cycleSuggestions(if (dx < 0) 1 else -1)
                return
            }
            // A one-finger swipe matching an open drawer's closing motion closes it and
            // stops there; two-finger swipes always run their bound action instead.
            if (fingers == 1 && dx > 0 && binding.rightDrawer.isVisibleAtAll) {
                binding.rightDrawer.close(animate = true)
                return
            }
            if (fingers == 1 && dx < 0 && binding.leftDrawer.isVisibleAtAll) {
                binding.leftDrawer.close(animate = true)
                return
            }
            // Drawn-only mode: the four swipe slots are off (their bindings are kept).
            if (prefs.gestureMode == DrawnGestures.MODE_DRAWN) return
            // Otherwise the bound action runs even while that side's drawer is open: a
            // drawer action swaps the wheel in place, a system action leaves it open.
            val key = when {
                dx > 0 && fingers == 1 -> Prefs.KEY_GESTURE_LR_1
                dx > 0 -> Prefs.KEY_GESTURE_LR_2
                fingers == 1 -> Prefs.KEY_GESTURE_RL_1
                else -> Prefs.KEY_GESTURE_RL_2
            }
            // A left→right swipe pulls the drawer from the left, and vice versa.
            runGesture(GestureBinding.decode(prefs.gestureBinding(key)), drawerSide = if (dx > 0) -1 else 1)
        } else if (abs(dy) > abs(dx) && abs(dy) > minDist) {
            // Vertical stays fixed: up = all apps, down = notifications (one finger)
            // or quick settings (two fingers) — same as pulling the shade down with
            // one vs. two fingers in the system status bar.
            if (dy < 0) {
                haptic(binding.root)
                openAllApps()
            } else if (prefs.swipeDownNotifications) {
                haptic(binding.root)
                if (fingers >= 2) {
                    if (!LockService.openQuickSettings()) LockService.openNotificationShade(this)
                } else {
                    LockService.openNotificationShade(this)
                }
            }
        }
    }

    /**
     * True when the gesture started in the suggestion-paging band: the row itself
     * (including the icons — dispatch-level capture makes those work) plus a
     * reach margin above it. Anchored to the row, NOT to a screen fraction:
     * anything higher keeps running the bound one-finger `>`/`>>` gestures.
     * Two-finger swipes and edge pulls are excluded upstream.
     */
    private fun downInSuggestions(): Boolean {
        val loc = IntArray(2)
        binding.suggestionsBlock.getLocationInWindow(loc)
        val rootLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        val blockTop = (loc[1] - rootLoc[1]).toFloat()
        val top = blockTop - 72 * resources.displayMetrics.density
        return downY >= top && downY <= blockTop + binding.suggestionsBlock.height
    }

    // ------------------------------------------------------ drawn gestures

    // Hand-drawn gestures (gesture/DrawnGestures): a one-finger shape of straight
    // strokes traced on the empty home. They share the root's touch stream with the
    // classic swipes according to prefs.gestureMode:
    //  - "both": a straight swipe keeps its classic meaning; the touch becomes a
    //    drawn gesture ("engaged") once the path has TURNED and its strokes so far
    //    begin one of the user's shapes. From then on it never falls back to a swipe.
    //  - "drawn": every path is a drawn gesture, single strokes included; the swipe
    //    slots and drawer pulls are off. A lone up/down stroke nobody bound keeps
    //    its built-in meaning (all apps / notifications).
    //  - "swipes": this whole block is inert.
    private var drawnMap: Map<String, String> = emptyMap() // shape code → encoded binding
    private var drawnTracking = false // this touch is being recorded as a possible shape
    private var drawnEngaged = false  // "both" mode: the shape took the touch over
    private var drawnHoldsDrawers = false // the path reads as a shape: no drawer arms under it

    private fun loadDrawnGestures() {
        drawnMap = DrawnGestures.decode(prefs.drawnGestures)
        binding.gestureTrail.setColor(accentColor())
        binding.gestureTrail.clear()
    }

    private fun beginDrawn(event: MotionEvent) {
        val mode = prefs.gestureMode
        drawnEngaged = false
        drawnHoldsDrawers = false
        drawnTracking = mode != DrawnGestures.MODE_SWIPES &&
            (mode == DrawnGestures.MODE_DRAWN || drawnMap.isNotEmpty()) &&
            // The suggestion band keeps its own swipe.
            !(binding.suggestionsBlock.visibility == View.VISIBLE && downInSuggestions())
        if (drawnTracking) binding.gestureTrail.begin(event.x, event.y)
    }

    /** What releasing the shape [code] now would run, or null. */
    private fun drawnLabel(code: String, drawnOnly: Boolean): String? {
        drawnMap[code]?.let { return bindingLabel(it) }
        if (!drawnOnly) return null
        return when {
            code == "U" -> getString(R.string.cmd_all_apps)
            code == "D" && prefs.swipeDownNotifications -> getString(R.string.cmd_notifications)
            else -> null
        }
    }

    private fun updateDrawn(event: MotionEvent, touchSlop: Int) {
        if (!drawnTracking) return
        val trail = binding.gestureTrail
        for (h in 0 until event.historySize) {
            trail.add(event.getHistoricalX(h), event.getHistoricalY(h))
        }
        trail.add(event.x, event.y)
        val strokes = trail.recognize()
        val code = DrawnGestures.code(strokes)
        val drawnOnly = prefs.gestureMode == DrawnGestures.MODE_DRAWN
        val tooLong = strokes.size > DrawnGestures.MAX_STROKES
        val begins = !tooLong && DrawnGestures.hasPrefix(drawnMap.keys, code)
        if (!drawnOnly && !drawnEngaged && strokes.size >= 2 && begins) {
            // The path turned into the start of a shape: it is no longer a swipe. A
            // drawer that was following the finger lets go.
            drawnEngaged = true
            if (drawerDragging) {
                drawerForSide(drawerCandidateSide).close(animate = true)
                drawerDragging = false
            }
            drawerCandidateSide = 0
        }
        // A shape opening with a vertical stroke must not arm a drawer when it turns.
        drawnHoldsDrawers = drawnEngaged ||
            (begins && (strokes.size >= 2 || code == "U" || code == "D"))
        val visible = when {
            drawnOnly -> trail.isShowing || strokes.isNotEmpty() ||
                kotlin.math.hypot(event.x - downX, event.y - downY) > touchSlop
            drawnEngaged -> true
            // Not engaged yet: shown while it may still become a shape, unless a
            // drawer is tracking the finger (then the drawer is the feedback).
            else -> begins && !drawerDragging && drawerCandidateSide == 0
        }
        if (!visible) {
            trail.hide()
            return
        }
        val label = if (tooLong) null else drawnLabel(code, drawnOnly)
        val caption = when {
            strokes.isEmpty() || (!drawnOnly && !drawnEngaged) -> null
            tooLong -> "✕"
            label != null -> "${DrawnGestures.arrows(code)}  $label"
            begins -> "${DrawnGestures.arrows(code)} …"
            else -> "${DrawnGestures.arrows(code)} ✕"
        }
        trail.show(strokes.lastOrNull()?.startIndex ?: 0, caption, matched = label != null)
    }

    /**
     * The finger left the screen. Returns true when the touch belonged to a drawn
     * gesture (run or not) — the caller then skips the swipe handling.
     */
    private fun finishDrawn(event: MotionEvent): Boolean {
        val trail = binding.gestureTrail
        val engaged = drawnEngaged
        drawnEngaged = false
        drawnHoldsDrawers = false
        if (!drawnTracking || event.actionMasked != MotionEvent.ACTION_UP) {
            // Dropped mid-way (second finger, cancel): an engaged shape still ate the touch.
            drawnTracking = false
            trail.clear()
            return engaged
        }
        drawnTracking = false
        trail.add(event.x, event.y)
        val strokes = trail.recognize()
        val code = DrawnGestures.code(strokes)
        val drawnOnly = prefs.gestureMode == DrawnGestures.MODE_DRAWN
        if (!drawnOnly && !engaged) {
            trail.clear()
            return false // a classic swipe (or a tap)
        }
        if (drawnOnly) {
            val lone = strokes.size == 1
            val closesDrawer = lone &&
                ((code == "R" && binding.rightDrawer.isVisibleAtAll) ||
                    (code == "L" && binding.leftDrawer.isVisibleAtAll))
            val tooShort = lone &&
                strokes[0].length < DRAWN_LONE_STROKE_DP * resources.displayMetrics.density
            if (strokes.isEmpty() || closesDrawer || tooShort) {
                trail.clear()
                return false // handleSwipe: closes the drawer, or nothing
            }
        }
        val encoded = if (strokes.size <= DrawnGestures.MAX_STROKES) drawnMap[code] else null
        if (encoded == null) {
            trail.finish(success = false, animate = prefs.animations)
            // A lone stroke nobody bound keeps the built-in vertical swipes.
            return !(drawnOnly && strokes.size == 1)
        }
        trail.finish(success = true, animate = prefs.animations)
        runGesture(
            GestureBinding.decode(encoded),
            drawerSide = DrawnGestures.drawerSide(code, event.x < binding.root.width / 2f),
        )
        return true
    }

    private fun runGesture(bindingSpec: GestureBinding, drawerSide: Int = -1) {
        haptic(binding.root)
        when (bindingSpec.action) {
            GestureAction.NONE -> {}
            GestureAction.NOTIFICATIONS -> LockService.openNotificationShade(this)
            GestureAction.QUICK_SETTINGS ->
                if (!LockService.openQuickSettings()) LockService.openNotificationShade(this)
            GestureAction.LOCK -> lockScreen()
            GestureAction.FLASHLIGHT -> toggleFlashlight()
            GestureAction.ASSISTANT -> launchAssistant()
            GestureAction.ALL_APPS -> openAllApps()
            GestureAction.APP_DRAWER ->
                openDrawer(drawerSide, bindingSpec.drawerIndex, animate = true)
            GestureAction.SEARCH -> focusSearch(show = true)
            GestureAction.CAMERA -> startActivitySafely(
                Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            )
            GestureAction.DIALER -> startActivitySafely(Intent(Intent.ACTION_DIAL))
            GestureAction.AGENDA -> toggleAgenda()
            GestureAction.OPEN_APP ->
                bindingSpec.appKey?.let { key ->
                    repo.byComponentKey(key)?.let { launchApp(it, binding.root) }
                }
        }
    }

    // ------------------------------------------------------------- drawers

    // Two independent, non-modal wheel drawers. During an edge pull-in, these track the
    // finger for the side being dragged and which configured drawer it opens.
    private var drawerCandidateSide = 0  // edge the current touch could pull a drawer from
    private var drawerCandidateIndex = 0 // configured drawer bound to that edge
    private var drawerDragging = false
    private var velocityTracker: android.view.VelocityTracker? = null

    private fun setupDrawer() {
        for (drawer in listOf(binding.leftDrawer to -1, binding.rightDrawer to 1)) {
            val view = drawer.first
            view.onAppDropped = { key, from, to, position ->
                // Set back down where it was lifted: a long-press, not a reorder —
                // accept without touching the list; onDragEnded shows the menu.
                if (from == to && dragIsInPlace()) true
                else handleAppDrop(key, from, to, position)
            }
            view.onItemDragStarted = { entry, v -> onAppDragStarted(entry, v) }
            view.onDragMoved = { x, y -> trackDrag(x, y) }
            // Swipes the drawer doesn't own (inward, or multi-finger) still run their
            // bound action: `>>` from the left must work while the left drawer is out.
            view.onSwipe = { dx, dy, dtMs, fingers ->
                handleSwipe(dx, dy, dtMs, fingers.coerceIn(1, 2), fromDrawer = true)
            }
            view.init(
                side = drawer.second,
                iconOf = { entry -> repo.icon(entry) },
                badgeOf = { pkg -> badgeFor(pkg) },
                onClick = { entry, v -> view.close(animate = false); launchApp(entry, v) },
                onLongClick = { _, v -> haptic(v) }, // drag pickup feedback
                onClosed = { haptic(binding.root) },
                onOpened = { haptic(binding.root) }, // the wheel clicks into place
                onVisibleChanged = { visible ->
                    // The gesture hint on a drawer's side yields to the drawer.
                    val hint = if (drawer.second < 0) binding.hintLeft else binding.hintRight
                    if (visible) hint.visibility = View.INVISIBLE else startHints()
                    updateNewAppSpot()
                    renderAgenda() // the stream yields to open drawers too
                    // Drop the keyboard while a drawer is out so the command bar sits
                    // at the bottom instead of riding up into the wheel; bring it back
                    // once every drawer is gone.
                    if (visible) {
                        hideKeyboard()
                    } else if (!anyDrawerOpen && prefs.keyboardAlways && !allAppsOpen) {
                        focusSearch(show = true)
                    }
                },
            )
        }
        // The wheel occupies half the screen height, vertically centered.
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val half = binding.root.height / 2
            if (half <= 0) return@addOnLayoutChangeListener
            for (drawer in listOf(binding.leftDrawer, binding.rightDrawer)) {
                val lp = drawer.layoutParams as android.widget.FrameLayout.LayoutParams
                if (lp.height != half) {
                    lp.height = half
                    drawer.layoutParams = lp
                }
            }
        }
    }

    private fun drawerForSide(side: Int): WheelDrawer =
        if (side < 0) binding.leftDrawer else binding.rightDrawer

    private val anyDrawerOpen: Boolean
        get() = binding.leftDrawer.isVisibleAtAll || binding.rightDrawer.isVisibleAtAll

    private fun closeDrawers(animate: Boolean) {
        if (binding.leftDrawer.isVisibleAtAll) binding.leftDrawer.close(animate)
        if (binding.rightDrawer.isVisibleAtAll) binding.rightDrawer.close(animate)
    }

    private fun drawerContents(index: Int): List<AppEntry> {
        val keys = prefs.drawer(index).apps
        return if (keys.isEmpty()) repo.visibleApps(prefs.hiddenApps)
        else keys.mapNotNull { repo.byComponentKey(it) }
    }

    private fun openDrawer(side: Int, index: Int, animate: Boolean) {
        val drawer = drawerForSide(side)
        val anim = animate && prefs.animations
        if (anim && drawer.isVisibleAtAll && drawer.boundIndex != index) {
            // A different drawer already out on this side: classic close, then
            // classic open with the new content — not a silent in-place swap.
            drawer.swapTo(drawerContents(index), index)
        } else {
            drawer.bind(drawerContents(index), index)
            drawer.open(anim)
        }
    }

    /** Applies a drag & drop: reorder within a drawer, or move/copy into another. */
    private fun handleAppDrop(componentKey: String, from: Int, to: Int, position: Int): Boolean {
        val target = prefs.drawer(to)
        if (target.apps.isEmpty()) {
            // "All apps" drawers have no explicit order to edit.
            Toast.makeText(this, R.string.drawer_drop_needs_list, Toast.LENGTH_LONG).show()
            return false
        }
        val list = target.apps.toMutableList()
        val oldIndex = list.indexOf(componentKey)
        list.remove(componentKey)
        // Removing an earlier occurrence shifts the insertion point left by one.
        val insertAt = (if (oldIndex in 0 until position) position - 1 else position)
            .coerceIn(0, list.size)
        list.add(insertAt, componentKey)
        prefs.saveDrawer(to, target.name, list)
        if (from >= 0 && from != to) {
            val source = prefs.drawer(from)
            if (source.apps.isNotEmpty()) {
                prefs.saveDrawer(from, source.name, source.apps - componentKey)
            }
        }
        haptic(binding.root)
        refreshOpenDrawers()
        // Landing pop on the freshly inserted item.
        if (prefs.animations) {
            for (drawer in listOf(binding.leftDrawer, binding.rightDrawer)) {
                if (drawer.isVisibleAtAll && drawer.boundIndex == to) drawer.popItem(insertAt)
            }
        }
        return true
    }

    /** Re-reads the visible drawers' contents after a drag & drop mutation. */
    private fun refreshOpenDrawers() {
        for (drawer in listOf(binding.leftDrawer, binding.rightDrawer)) {
            if (drawer.isVisibleAtAll) {
                drawer.bind(drawerContents(drawer.boundIndex), drawer.boundIndex)
            }
        }
    }

    private fun setupSearch() {
        adapter = AppAdapter(
            repo,
            onAppClick = { entry, view -> launchApp(entry, view) },
            onAppLongClick = { entry, view -> startAppDrag(entry, view, fromDrawer = -1) },
            onCommand = { command -> runCommand(command) },
            badgeCount = { pkg -> badgeFor(pkg) },
        )
        searchMode = SearchMode.byId(prefs.searchModeId)
        binding.results.layoutManager = LinearLayoutManager(this).apply {
            // Best match sits at the bottom, right above the keyboard.
            reverseLayout = true
        }
        binding.results.adapter = adapter
        binding.results.itemAnimator = null

        binding.searchInput.doAfterTextChanged { text ->
            onQueryChanged(text?.toString().orEmpty())
        }
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                val query = binding.searchInput.text.toString().trim()
                when (val row = adapter.primaryRow()) {
                    is AppAdapter.AppRow -> launchApp(row.entry, binding.searchInput)
                    is AppAdapter.CommandRow -> runCommand(row.command)
                    // Nothing matched: only the assistant-oriented modes fall through to it.
                    null -> if (query.isNotEmpty() &&
                        (searchMode == SearchMode.SMART || searchMode == SearchMode.ASK)
                    ) launchAssistant(query)
                }
                true
            } else {
                false
            }
        }
        // Touching the command bar takes over from any open drawer.
        binding.searchInput.setOnClickListener { closeDrawers(animate = true) }
        // Left button is the mode wheel: tap to cycle, long-press for the assistant.
        binding.modeBtn.setOnClickListener { cycleMode() }
        binding.modeBtn.setOnLongClickListener { launchAssistant(); true }
        binding.allAppsBtn.setOnClickListener {
            haptic(binding.allAppsBtn)
            if (allAppsOpen) resetToHome() else openAllApps()
        }
    }

    private fun cycleMode() {
        searchMode = searchMode.next()
        prefs.searchModeId = searchMode.id
        haptic(binding.modeBtn)
        updateModeUi()
        Toast.makeText(
            this, getString(R.string.mode_switched, getString(searchMode.labelRes)),
            Toast.LENGTH_SHORT
        ).show()
        onQueryChanged(binding.searchInput.text.toString())
    }

    private fun updateModeUi() {
        binding.modeBtn.setImageResource(searchMode.iconRes)
        binding.modeBtn.setColorFilter(ColorUtils.setAlphaComponent(accentColor(), 0xCC))
        binding.searchInput.hint = getString(
            when (searchMode) {
                SearchMode.SMART -> R.string.search_hint
                SearchMode.APPS -> R.string.hint_apps_mode
                SearchMode.SETTINGS -> R.string.hint_settings_mode
                SearchMode.ASK -> R.string.hint_ask_mode
            }
        )
    }

    private fun setupSuggestionClicks() {
        binding.suggestMain.setOnClickListener { v -> suggestionAt(0)?.let { launchApp(it, v) } }
        binding.suggestLeft.setOnClickListener { v -> suggestionAt(1)?.let { launchApp(it, v) } }
        binding.suggestRight.setOnClickListener { v -> suggestionAt(2)?.let { launchApp(it, v) } }
        // Long-press lifts the app: move it to drop somewhere, or let go in place
        // for the menu (onDragEnded tells the two apart by travel).
        fun longPress(rank: Int, v: View): Boolean {
            val entry = suggestionAt(rank) ?: return true
            startAppDrag(entry, v, fromDrawer = -1)
            return true
        }
        binding.suggestMain.setOnLongClickListener { v -> longPress(0, v) }
        binding.suggestLeft.setOnLongClickListener { v -> longPress(1, v) }
        binding.suggestRight.setOnLongClickListener { v -> longPress(2, v) }
    }

    /**
     * Lifts an app into a system drag from any surface (trio, results, spotlight,
     * pin slot). Drop targets: open drawers, a drawer that opens as the finger
     * nears its edge, the pin slot, and — for drawer/pinned apps — the remove
     * bands at the top and bottom. Released where it was lifted = the app menu.
     */
    private fun startAppDrag(
        entry: AppEntry, sourceView: View, fromDrawer: Int, fromPark: Boolean = false,
    ) {
        haptic(sourceView)
        onAppDragStarted(entry, sourceView)
        sourceView.startDragAndDrop(
            WheelDrawer.appClipData(entry.componentKey),
            WheelDrawer.IconShadow(sourceView, 1.4f),
            WheelDrawer.DragPayload(entry.componentKey, fromDrawer, fromPark), 0
        )
    }

    // ------------------------------------------------------- drag lifecycle

    // The lifted app dims at its origin; a rejected drop flies the icon back home.
    private var dragSourceView: View? = null
    private var dragEntry: AppEntry? = null
    private var dragIcon: android.graphics.drawable.Drawable? = null
    private var dragLastX = 0f
    private var dragLastY = 0f
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragMaxTravel = 0f       // px; below the menu threshold = a long-press
    private var dragRemovable = false    // the payload came from a drawer list or the pin slot
    private var dragPayload: WheelDrawer.DragPayload? = null // what the drag in flight carries
    private var dragDropSeen = false     // a drop reached the root or the command bar
    private var dragOpenedLeft = false   // a drawer already auto-opened on that side this drag
    private var dragOpenedRight = false
    private var dragRejectedOverride = false // a consumed-but-refused drop (command bar)
    private var dragRevealedHome = false     // the results list stepped aside for this drag
    private var dragRevealPending = false    // ... and its fade-out has not landed yet

    private fun onAppDragStarted(entry: AppEntry, sourceView: View) {
        dragSourceView = sourceView
        dragEntry = entry
        dragIcon = repo.icon(entry)
        dragMaxTravel = 0f
        sourceView.animate().alpha(0.25f).setDuration(150).start()
    }

    private fun dragMenuThresholdPx(): Float = DRAG_MENU_DP * resources.displayMetrics.density

    /** True while the finger has not really left the lift point. */
    private fun dragIsInPlace(): Boolean = dragMaxTravel < dragMenuThresholdPx()

    /** Root-level drag watcher: tracks the finger and settles the ending. */
    private fun setupDragWatcher() {
        binding.root.setOnDragListener { _, event ->
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> {
                    dragInFlight = true
                    dragStartX = event.x
                    dragStartY = event.y
                    dragLastX = event.x
                    dragLastY = event.y
                    dragOpenedLeft = false
                    dragOpenedRight = false
                    dragRejectedOverride = false
                    dragRevealedHome = false
                    dragRevealPending = false
                    dragPayload = event.localState as? WheelDrawer.DragPayload
                    dragDropSeen = false
                    showRemoveBands(dragPayload)
                    // Any app drag reveals the park slot's drop circle.
                    updateParkSpot()
                    true
                }
                android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                    trackDrag(event.x, event.y)
                    true
                }
                android.view.DragEvent.ACTION_DROP -> {
                    dragDropSeen = true
                    val payload = event.localState as? WheelDrawer.DragPayload
                    payload != null && handleLooseDrop(payload, event.x, event.y)
                }
                android.view.DragEvent.ACTION_DRAG_ENDED -> {
                    // A finger carried all the way to the screen's top or bottom
                    // edge is over the status / navigation bar — another window:
                    // the system gives that drop to nobody and we only hear "ended,
                    // refused". The finger left through a remove band, so it removes.
                    val payload = dragPayload
                    val overshot = payload != null && !event.result && !dragDropSeen &&
                        dragRemovable && !dragIsInPlace() && inRemoveZone(dragLastY)
                    if (overshot) removeDragged(payload!!)
                    dragInFlight = false
                    dragPayload = null
                    finishHomeReveal()
                    binding.parkSpot.scaleX = 1f
                    binding.parkSpot.scaleY = 1f
                    hideRemoveBands()
                    updateParkSpot()
                    onDragEnded(overshot || (event.result && !dragRejectedOverride))
                    true
                }
                else -> true
            }
        }
        // The command bar is an EditText: left alone it would take any drop as
        // typed text. It joins the drag as a plain patch of home instead.
        binding.searchInput.setOnDragListener { v, event ->
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                    val (x, y) = toRootCoords(v, event.x, event.y)
                    trackDrag(x, y)
                    true
                }
                android.view.DragEvent.ACTION_DROP -> {
                    dragDropSeen = true
                    val payload = event.localState as? WheelDrawer.DragPayload
                    val (x, y) = toRootCoords(v, event.x, event.y)
                    if (payload == null || !handleLooseDrop(payload, x, y)) {
                        dragRejectedOverride = true
                    }
                    true // never let the text field see it
                }
                else -> true
            }
        }
    }

    private fun toRootCoords(v: View, x: Float, y: Float): Pair<Float, Float> {
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        val rootLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        return (loc[0] - rootLoc[0] + x) to (loc[1] - rootLoc[1] + y)
    }

    /** Every finger position during a drag funnels here (root, drawers, command bar). */
    private fun trackDrag(x: Float, y: Float) {
        dragLastX = x
        dragLastY = y
        dragMaxTravel = maxOf(
            dragMaxTravel,
            kotlin.math.hypot((x - dragStartX).toDouble(), (y - dragStartY).toDouble()).toFloat(),
        )
        revealHomeForDrag()
        parkAttract(x, y)
        removeAttract(y)
        autoOpenDrawerNear(x)
    }

    /**
     * An app lifted from the results list (all-apps, search) is headed for the
     * home screen's targets — the pin slot, the drawers — yet the list covers
     * them. The moment the finger really travels (past the long-press threshold,
     * so setting it back down still opens the menu over the list) the list fades
     * out and the home shows through: trio, slots, agenda, keyboard down. The
     * drop then lands on what the user sees. Once per drag; drawers stay as they
     * are (unlike resetToHome), an auto-opened one must not snap shut.
     */
    private fun revealHomeForDrag() {
        if (dragRevealedHome || binding.results.visibility != View.VISIBLE || dragIsInPlace()) {
            return
        }
        dragRevealedHome = true
        // The lifted row never comes back into view: undim it now, or the
        // recycled row would resurface dimmed in a later search.
        dragSourceView?.animate()?.cancel()
        dragSourceView?.alpha = 1f
        if (!prefs.animations) {
            showHomeContent()
            return
        }
        dragRevealPending = true
        binding.results.animate().alpha(0f).setDuration(150).withEndAction {
            finishHomeReveal()
            binding.suggestionsBlock.alpha = 0f
            binding.suggestionsBlock.animate().alpha(1f).setDuration(180).start()
        }.start()
    }

    /** Lands a pending reveal (fade done, or the drag ended mid-fade). */
    private fun finishHomeReveal() {
        if (!dragRevealPending) return
        dragRevealPending = false
        binding.results.animate().cancel()
        binding.results.alpha = 1f
        showHomeContent()
    }

    /**
     * Nearing a screen edge opens that side's drawer so the app can be dropped
     * into it — a closed drawer is otherwise an invisible target. Once per side
     * per drag, and only after the finger has actually travelled (a long-press
     * lifted next to an edge must not fling a drawer open).
     */
    private fun autoOpenDrawerNear(x: Float) {
        if (dragIsInPlace()) return
        val zone = DRAG_EDGE_OPEN_DP * resources.displayMetrics.density
        val side = when {
            x < zone -> -1
            x > binding.root.width - zone -> 1
            else -> return
        }
        if (side < 0 && dragOpenedLeft || side > 0 && dragOpenedRight) return
        if (drawerForSide(side).isVisibleAtAll) return
        val index = if (side < 0) edgeDrawerIndex(Prefs.KEY_GESTURE_LR_1, Prefs.KEY_GESTURE_LR_2)
        else edgeDrawerIndex(Prefs.KEY_GESTURE_RL_1, Prefs.KEY_GESTURE_RL_2)
        index ?: return
        if (side < 0) dragOpenedLeft = true else dragOpenedRight = true
        openDrawer(side, index, animate = true)
    }

    /**
     * A drop that no live target claimed, in root coordinates: the remove bands,
     * or a drawer that opened during this drag (GONE at drag start, so the system
     * never offers it the drop — the root forwards it). False = fly back home.
     */
    private fun handleLooseDrop(payload: WheelDrawer.DragPayload, x: Float, y: Float): Boolean {
        if (dragIsInPlace()) return false // set back down: onDragEnded shows the menu
        if (dragRemovable && inRemoveZone(y)) {
            removeDragged(payload)
            return true
        }
        for (drawer in listOf(binding.leftDrawer, binding.rightDrawer)) {
            if (drawer.isVisibleAtAll &&
                x >= drawer.left && x <= drawer.right && y >= drawer.top && y <= drawer.bottom
            ) {
                val rootLoc = IntArray(2)
                binding.root.getLocationInWindow(rootLoc)
                return drawer.acceptForwardedDrop(payload, y + rootLoc[1])
            }
        }
        return false
    }

    /** Takes the dragged app out of where it was lifted from. */
    private fun removeDragged(payload: WheelDrawer.DragPayload) {
        if (payload.fromPark) {
            prefs.removeParkedApp(payload.componentKey)
            updateParkSpot()
            // The unpinned app may return to the trio.
            if (suggestionPool.isNotEmpty()) {
                suggestionPage = 0
                applySuggestions(visibleSuggestionPool().take(3), animate = false)
            }
        } else if (payload.fromDrawer >= 0) {
            val source = prefs.drawer(payload.fromDrawer)
            if (source.apps.isNotEmpty()) {
                prefs.saveDrawer(source.index, source.name, source.apps - payload.componentKey)
            }
            refreshOpenDrawers()
        }
        haptic(binding.root)
    }

    // -------------------------------------------------------- remove bands

    private fun removeBands() = listOf(binding.removeTop, binding.removeBottom)

    private fun removeZonePx(): Float = REMOVE_ZONE_DP * resources.displayMetrics.density

    private fun inRemoveZone(y: Float): Boolean =
        y <= removeZonePx() || y >= binding.root.height - removeZonePx()

    /** Bands exist only for apps that have somewhere to be removed from. */
    private fun showRemoveBands(payload: WheelDrawer.DragPayload?) {
        dragRemovable = payload != null && (
            payload.fromPark ||
                (payload.fromDrawer >= 0 && prefs.drawer(payload.fromDrawer).apps.isNotEmpty())
            )
        if (!dragRemovable) return
        val text = getString(
            if (payload!!.fromPark) R.string.drag_unpin else R.string.drag_remove_from_drawer
        )
        for (band in removeBands()) {
            band.text = text
            band.background = removeBandDrawable(accentColor())
            band.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            band.alpha = 0f
            band.scaleX = 1f
            band.scaleY = 1f
            band.visibility = View.VISIBLE
        }
    }

    private fun hideRemoveBands() {
        dragRemovable = false
        for (band in removeBands()) band.visibility = View.GONE
    }

    /** The bands surface as the finger approaches an edge; inside the zone they light up. */
    private fun removeAttract(y: Float) {
        if (!dragRemovable) return
        val zone = removeZonePx()
        val reach = REMOVE_REACH_DP * resources.displayMetrics.density
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        val accent = accentColor()
        fun style(band: View, distance: Float) {
            val pull = (1f - (distance - zone) / (reach - zone)).coerceIn(0f, 1f)
            val engaged = distance <= zone
            band.alpha = pull
            val scale = if (engaged) 1.08f else 1f
            band.scaleX = scale
            band.scaleY = scale
            (band as android.widget.TextView).setTextColor(if (engaged) accent else secondary)
        }
        style(binding.removeTop, y)
        style(binding.removeBottom, binding.root.height - y)
    }

    /** Dashed accent pill, the remove-band sibling of the pin slot's ring. */
    private fun removeBandDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        val density = resources.displayMetrics.density
        cornerRadius = 18 * density
        setColor(ColorUtils.setAlphaComponent(color, 0x22))
        setStroke(
            (1.5f * density).toInt().coerceAtLeast(2),
            ColorUtils.setAlphaComponent(color, 0xAA),
            6 * density, 5 * density,
        )
    }

    private fun onDragEnded(success: Boolean) {
        val source = dragSourceView ?: return
        val entry = dragEntry
        dragSourceView = null
        dragEntry = null
        // Lifted and set straight back down: that was a long-press — the menu.
        if (entry != null && dragIsInPlace()) {
            source.animate().alpha(1f).setDuration(120).start()
            showAppMenu(entry, source)
            return
        }
        // A rejected drop deserves feedback too — the accepted path buzzes in
        // handleAppDrop, so without this a failed drop just feels dead.
        if (!success) haptic(binding.root)
        if (dragRevealedHome) {
            // The list the app came from stepped aside: a refused drop dissolves
            // where it was let go instead of flying back to a row that no longer shows.
            source.alpha = 1f
            if (!success && prefs.animations && dragIcon != null) dissolveGhost()
            return
        }
        if (success || !prefs.animations || dragIcon == null) {
            source.animate().alpha(1f).setDuration(150).start()
            return
        }
        // Rejected: fly a ghost of the icon from the drop point back to its origin.
        val ghost = binding.dragGhost
        val half = ghost.layoutParams.width / 2f
        val loc = IntArray(2)
        source.getLocationInWindow(loc)
        val rootLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        ghost.setImageDrawable(dragIcon)
        ghost.x = dragLastX - half
        ghost.y = dragLastY - half
        ghost.alpha = 1f
        ghost.visibility = View.VISIBLE
        ghost.animate()
            .x((loc[0] - rootLoc[0] + source.width / 2f) - half)
            .y((loc[1] - rootLoc[1] + source.height / 2f) - half)
            .setDuration(320)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                ghost.visibility = View.GONE
                source.animate().alpha(1f).setDuration(120).start()
            }
            .start()
    }

    /** The icon shrinks and fades at the drop point — a drop with nowhere to go. */
    private fun dissolveGhost() {
        val ghost = binding.dragGhost
        val half = ghost.layoutParams.width / 2f
        ghost.setImageDrawable(dragIcon)
        ghost.x = dragLastX - half
        ghost.y = dragLastY - half
        ghost.alpha = 1f
        ghost.scaleX = 1f
        ghost.scaleY = 1f
        ghost.visibility = View.VISIBLE
        ghost.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f)
            .setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                ghost.visibility = View.GONE
                ghost.scaleX = 1f
                ghost.scaleY = 1f
            }
            .start()
    }

    private var suggestions: List<AppEntry?> = listOf(null, null, null)

    private fun suggestionAt(rank: Int): AppEntry? = suggestions.getOrNull(rank)

    // "Corrected trio" feedback: every trio shown during a swipe burst — the one
    // the engine proposed first, then each page swiped to — and when the burst
    // last moved. A launch of an app the first trio didn't hold, within the
    // window = the engine was wrong; a swipe with no launch after = just playing.
    private val swipedTrios = ArrayList<List<String>>()
    private var lastTrioSwipeTs = 0L

    // ------------------------------------------------------------- behavior

    private fun onQueryChanged(raw: String) {
        val query = raw.trim()
        val mode = searchMode
        // Typing means the user moved on from the drawers.
        if (query.isNotEmpty() && anyDrawerOpen) closeDrawers(animate = true)
        // Empty with no active view is the home screen — suggestions + hints, mode-independent.
        if (query.isEmpty() && !allAppsOpen) {
            binding.results.visibility = View.GONE
            binding.suggestionsBlock.visibility = View.VISIBLE
            startHints()
            renderAgenda()
            renderMusic()
            return
        }

        // "All apps" is a dedicated affordance: it always lists (and filters) apps, whatever
        // the command-bar mode, and shows no command rows. Otherwise the mode governs.
        val listApps = allAppsOpen || mode == SearchMode.SMART || mode == SearchMode.APPS
        val apps = when {
            !listApps -> emptyList()
            query.isEmpty() -> repo.visibleApps(prefs.hiddenApps).reversed()
            else -> repo.search(query, prefs.hiddenApps)
        }
        // All-apps starts as a pure app list, but the moment the user types they're
        // searching: the smart rows (calculator, URL, assistant…) must work exactly
        // like they do when the bar was focused by a tap.
        val commands =
            if (allAppsOpen && query.isEmpty()) emptyList()
            else buildCommands(query, mode, apps.size)
        adapter.submit(apps, commands)

        binding.results.visibility = View.VISIBLE
        binding.suggestionsBlock.visibility = View.INVISIBLE
        binding.agenda.visibility = View.GONE
        binding.agendaHeader.visibility = View.GONE
        binding.musicRow.visibility = View.GONE
        binding.results.scrollToPosition(0)
        stopHints()
        binding.hintLeft.visibility = View.GONE
        binding.hintRight.visibility = View.GONE
        updateNewAppSpot()
    }

    /** Command rows for the current mode, including the "ask the assistant" row. */
    private fun buildCommands(
        query: String, mode: SearchMode, appMatches: Int,
    ): List<CommandProcessor.Command> {
        if (mode == SearchMode.ASK) {
            if (query.isEmpty()) return emptyList()
            return listOf(assistCommand(query))
        }
        val base = CommandProcessor.parse(
            query, mode, commandCatalog, R.drawable.ic_calc, R.drawable.ic_link
        )
        if (mode == SearchMode.SMART && query.isNotEmpty()) {
            // Route sentences/questions — or anything with no other match — to the assistant.
            val wantAssist = CommandProcessor.isNaturalLanguage(query) ||
                (appMatches == 0 && base.isEmpty())
            if (wantAssist) return base + assistCommand(query)
        }
        return base
    }

    private fun assistCommand(query: String) = CommandProcessor.Command(
        R.drawable.ic_chat,
        getString(R.string.cmd_ask),
        query,
        CommandProcessor.Action.Assist(query),
    )

    private fun openAllApps() {
        allAppsOpen = true
        closeDrawers(animate = true)
        onQueryChanged(binding.searchInput.text.toString())
        focusSearch(show = true)
    }

    private fun resetToHome() {
        agendaShownByGesture = false
        closeDrawers(animate = false)
        showHomeContent()
    }

    /** The home content in place of the results list: trio, agenda, music, hints. */
    private fun showHomeContent() {
        allAppsOpen = false
        if (binding.searchInput.text.isNotEmpty()) {
            binding.searchInput.setText("")
        }
        binding.results.visibility = View.GONE
        binding.suggestionsBlock.visibility = View.VISIBLE
        startHints()
        renderAgenda()
        renderMusic()
        updateNewAppSpot()
        if (prefs.keyboardAlways) {
            focusSearch(show = true)
        } else {
            hideKeyboard()
        }
    }

    private fun launchApp(entry: AppEntry, sourceView: View?) {
        haptic(sourceView ?: binding.root)
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(entry.packageName, entry.activityName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val options = if (prefs.animations && sourceView != null) {
            ActivityOptions.makeScaleUpAnimation(
                sourceView, 0, 0, sourceView.width, sourceView.height
            ).toBundle()
        } else {
            null
        }
        try {
            startActivity(intent, options)
        } catch (e: Exception) {
            // Stale entry (app updated/removed a second ago): refresh and bail.
            repo.load()
            Toast.makeText(this, entry.label, Toast.LENGTH_SHORT).show()
            return
        }
        if (prefs.predictions) {
            recordTrioCalibration(entry.packageName)
            PredictionEngine.logLaunch(this, entry.packageName)
            // Swiped the trio away, then launched something it didn't contain,
            // within seconds: the engine's pick was wrong for this moment — and so
            // was every further page that was looked at and passed over. A page
            // that did hold the launched app was right; it is left alone.
            val pkg = entry.packageName
            if (lastTrioSwipeTs > 0 &&
                System.currentTimeMillis() - lastTrioSwipeTs < TRIO_MISS_WINDOW_MS &&
                swipedTrios.isNotEmpty() && pkg !in swipedTrios[0]
            ) {
                val passedOver = LinkedHashSet<String>()
                for (trio in swipedTrios) if (pkg !in trio) passedOver += trio
                PredictionEngine.logTrioCorrection(this, passedOver, pkg)
            }
            lastTrioSwipeTs = 0
            swipedTrios.clear()
        }
        // Clear the query once we're out of sight so the return feels instant.
        binding.root.postDelayed({ resetToHome() }, 400)
    }

    /**
     * Hit-rate observability for the Insights screen: notes whether the engine's
     * page-0 trio contained the app that just launched (whatever surface it
     * launched from), plus a confidence-bucketed top-slot reliability table.
     * Pure bookkeeping in Prefs — never read back into the ranking.
     */
    private fun recordTrioCalibration(launchedPkg: String) {
        val trio = visibleSuggestionPool().take(3).map { it.packageName }
        if (trio.isEmpty()) return
        val scores = repo.usageBoost
        val mass = trio.map { (scores[it] ?: 0.0).coerceAtLeast(0.0) }
        val sum = mass.sum()
        val topShare = if (sum > 0.0) mass[0] / sum else -1.0
        val state = Calibration.record(
            Calibration.parse(prefs.calibration),
            topShare,
            top1Hit = trio.first() == launchedPkg,
            trioHit = launchedPkg in trio,
        )
        prefs.calibration = Calibration.encode(state)
    }

    /**
     * Opens the assistant. When [query] is given (Ask mode / "ask the assistant" row),
     * the text must travel with it — and Android has no "ask the assistant this
     * text" intent. ACTION_ASSIST with a query extra (the previous approach) always
     * "succeeds" and opens an EMPTY assistant: the extra is ignored and the
     * fallbacks behind it were never reached. So the text goes the one way every
     * chat assistant accepts it: shared as plain text straight to the assistant
     * app, then a web search carrying the query, and only then the bare assistant.
     */
    private fun launchAssistant(query: String? = null) {
        haptic(binding.modeBtn)
        val q = query?.trim().orEmpty()
        if (q.isNotEmpty()) {
            for (pkg in assistantPackages()) {
                val share = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, q)
                    .setPackage(pkg)
                if (tryStart(share)) return
            }
            if (tryStart(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q))) return
        }
        // No text to carry (or nobody took it): the system's own "show the
        // assistant" call — the same door as the power-button / corner gesture —
        // before the activity-based entry points, which can land on a chooser.
        try {
            if (showAssist(Bundle())) return
        } catch (e: Exception) {
            // fall through to the intents
        }
        for (intent in listOf(
            Intent(Intent.ACTION_VOICE_COMMAND),
            Intent(Intent.ACTION_ASSIST),
            Intent(Intent.ACTION_WEB_SEARCH),
        )) {
            if (tryStart(intent)) return
        }
    }

    private fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Apps to hand a typed question to, best first: the device's chosen assistant.
     * When that is the Google app (which hosts both the classic Assistant and
     * Gemini's overlay), the standalone Gemini app goes first — it takes shared
     * text as a prompt, where the Google app would only run a search. Packages
     * that are absent or take no text simply fail the start and are skipped.
     */
    private fun assistantPackages(): List<String> {
        val out = ArrayList<String>(3)
        for (key in listOf("assistant", "voice_interaction_service")) {
            val pkg = try {
                Settings.Secure.getString(contentResolver, key)
                    ?.let { android.content.ComponentName.unflattenFromString(it) }
                    ?.packageName
            } catch (e: Exception) {
                null // the key is not public API: unreadable on some builds
            }
            if (pkg != null && pkg !in out) out.add(pkg)
        }
        if (out.isEmpty() || GOOGLE_APP_PKG in out) {
            out.remove(GEMINI_PKG)
            out.add(0, GEMINI_PKG)
        }
        return out
    }

    // ------------------------------------------------------------- commands

    /** Quick actions and settings destinations, matched by name in the command bar. */
    private val commandCatalog: List<CommandProcessor.QuickAction> by lazy {
        listOf(
            // Toggles / actions
            CommandProcessor.QuickAction("lock", getString(R.string.cmd_lock), R.drawable.ic_lock, "lock secure screen"),
            CommandProcessor.QuickAction("quick_settings", getString(R.string.cmd_quick_settings), R.drawable.ic_tiles, "toggles panel"),
            CommandProcessor.QuickAction("notifications", getString(R.string.cmd_notifications), R.drawable.ic_bell, "shade alerts"),
            CommandProcessor.QuickAction("flashlight", getString(R.string.cmd_flashlight), R.drawable.ic_flashlight, "torch light lamp"),
            CommandProcessor.QuickAction("assistant", getString(R.string.cmd_assistant), R.drawable.ic_assistant, "gemini voice"),
            CommandProcessor.QuickAction("all_apps", getString(R.string.cmd_all_apps), R.drawable.ic_apps, "drawer list"),
            CommandProcessor.QuickAction("launcher_settings", getString(R.string.cmd_launcher_settings), R.drawable.ic_settings, "launcher lastlauncher home options preferences settings parametres paramètres reglages réglages"),
            // Settings destinations
            CommandProcessor.QuickAction("wifi", getString(R.string.cmd_wifi), R.drawable.ic_wifi, "wifi network internet"),
            CommandProcessor.QuickAction("bluetooth", getString(R.string.cmd_bluetooth), R.drawable.ic_bluetooth, "bluetooth bt"),
            CommandProcessor.QuickAction("battery", getString(R.string.cmd_battery), R.drawable.ic_battery, "battery power"),
            CommandProcessor.QuickAction("display", getString(R.string.cmd_display), R.drawable.ic_settings, "display screen brightness"),
            CommandProcessor.QuickAction("sound", getString(R.string.cmd_sound), R.drawable.ic_settings, "sound volume audio"),
            CommandProcessor.QuickAction("apps_settings", getString(R.string.cmd_apps_settings), R.drawable.ic_settings, "apps applications"),
            CommandProcessor.QuickAction("storage", getString(R.string.cmd_storage), R.drawable.ic_settings, "storage space memory"),
            CommandProcessor.QuickAction("location", getString(R.string.cmd_location), R.drawable.ic_settings, "location gps"),
            CommandProcessor.QuickAction("security", getString(R.string.cmd_security), R.drawable.ic_lock, "security lock"),
            CommandProcessor.QuickAction("airplane", getString(R.string.cmd_airplane), R.drawable.ic_settings, "airplane flight mode"),
            CommandProcessor.QuickAction("datetime", getString(R.string.cmd_datetime), R.drawable.ic_clock, "date time clock"),
            CommandProcessor.QuickAction("language", getString(R.string.cmd_language), R.drawable.ic_settings, "language locale"),
            CommandProcessor.QuickAction("about", getString(R.string.cmd_about), R.drawable.ic_settings, "about phone device info"),
            CommandProcessor.QuickAction("settings", getString(R.string.cmd_settings), R.drawable.ic_settings, "system android settings"),
        )
    }

    private fun runCommand(command: CommandProcessor.Command) {
        haptic(binding.searchInput)
        when (val action = command.action) {
            is CommandProcessor.Action.Copy -> {
                val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(
                    android.content.ClipData.newPlainText("result", action.text)
                )
                Toast.makeText(
                    this, getString(R.string.cmd_copied, action.text), Toast.LENGTH_SHORT
                ).show()
            }
            is CommandProcessor.Action.OpenUrl -> openUrl(action.url)
            is CommandProcessor.Action.Quick -> runQuickAction(action.id)
            is CommandProcessor.Action.Assist -> launchAssistant(action.query)
        }
    }

    private fun runQuickAction(id: String) {
        when (id) {
            "lock" -> lockScreen()
            "quick_settings" -> if (!LockService.openQuickSettings()) LockService.openNotificationShade(this)
            "notifications" -> LockService.openNotificationShade(this)
            "flashlight" -> toggleFlashlight()
            "assistant" -> launchAssistant()
            "all_apps" -> openAllApps()
            "launcher_settings" -> SettingsActivity.open(this)
            "wifi" -> openSettingsAction(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> openSettingsAction(Settings.ACTION_BLUETOOTH_SETTINGS)
            "battery" -> openSettingsAction(Intent.ACTION_POWER_USAGE_SUMMARY)
            "display" -> openSettingsAction(Settings.ACTION_DISPLAY_SETTINGS)
            "sound" -> openSettingsAction(Settings.ACTION_SOUND_SETTINGS)
            "apps_settings" -> openSettingsAction(Settings.ACTION_APPLICATION_SETTINGS)
            "storage" -> openSettingsAction(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            "location" -> openSettingsAction(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "security" -> openSettingsAction(Settings.ACTION_SECURITY_SETTINGS)
            "airplane" -> openSettingsAction(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "datetime" -> openSettingsAction(Settings.ACTION_DATE_SETTINGS)
            "language" -> openSettingsAction(Settings.ACTION_LOCALE_SETTINGS)
            "about" -> openSettingsAction(Settings.ACTION_DEVICE_INFO_SETTINGS)
            "settings" -> openSettingsAction(Settings.ACTION_SETTINGS)
        }
        if (id != "all_apps") resetToHome()
    }

    private fun openSettingsAction(action: String) {
        try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                // no settings app resolvable
            }
        }
    }

    private var torchOn = false

    private fun toggleFlashlight() {
        val manager = getSystemService(CameraManager::class.java) ?: return
        try {
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            torchOn = !torchOn
            manager.setTorchMode(cameraId, torchOn)
        } catch (e: Exception) {
            torchOn = false
        }
    }

    private fun startActivitySafely(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // nothing resolves this intent on the device
        }
    }

    private fun openUrl(url: String) {
        startActivitySafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    /** Tapping the clock opens the configured app (system clock by default). */
    private fun launchClockTarget() {
        haptic(binding.clock)
        val target = prefs.clockTapTarget
        if (target.isNotEmpty()) {
            repo.byComponentKey(target)?.let {
                launchApp(it, binding.clock)
                return
            }
        }
        startActivitySafely(Intent(AlarmClock.ACTION_SHOW_ALARMS))
    }

    // -------------------------------------------------------------- weather

    private fun refreshWeather() {
        if (!prefs.weatherEnabled) {
            binding.weather.visibility = View.GONE
            styleClockForWeather(null)
            return
        }
        // Ask once; the user grants location from the Weather settings screen.
        WeatherProvider.request(this) { weather -> renderWeather(weather) }
        if (!WeatherProvider.hasLocationPermission(this) &&
            binding.weather.visibility != View.VISIBLE
        ) {
            binding.weather.visibility = View.GONE
        }
    }

    private fun renderWeather(weather: WeatherProvider.Weather?) {
        if (!prefs.weatherEnabled || weather == null) {
            binding.weather.visibility = View.GONE
            styleClockForWeather(null)
            return
        }
        placeWeatherChip()
        val fahrenheit = prefs.weatherUnits == "f"
        val temp = if (fahrenheit) weather.tempC * 9 / 5 + 32 else weather.tempC
        val degrees = "${Math.round(temp)}°"
        val night = WeatherProvider.isNight(
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        )
        val glyph = WeatherProvider.glyph(weather.code, night)
        binding.weather.text = when (prefs.weatherStyle) {
            "temp" -> degrees
            "icon" -> glyph
            else -> "$glyph $degrees"
        }
        binding.weather.setTextColor(accentColor())
        binding.weather.visibility = View.VISIBLE
        styleClockForWeather(if (prefs.weatherClockStyle) weather.code else null)
    }

    /**
     * Moves the weather chip beside the clock or back under the date, per setting.
     * On the clock line it grows into a real companion of the clock — big, thin
     * digits-style type — instead of a tiny footnote.
     */
    private fun placeWeatherChip() {
        val wantRow = prefs.weatherBesideClock
        val inRow = binding.weather.parent === binding.clockRow
        if (wantRow != inRow) {
            (binding.weather.parent as? android.view.ViewGroup)?.removeView(binding.weather)
            if (wantRow) {
                binding.clockRow.addView(binding.weather)
                (binding.weather.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                    marginStart = (16 * resources.displayMetrics.density).toInt()
                    topMargin = 0
                }
            } else {
                // Back to its original slot: right after the date line.
                val index = binding.content.indexOfChild(binding.date) + 1
                binding.content.addView(binding.weather, index)
                (binding.weather.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    topMargin = (8 * resources.displayMetrics.density).toInt()
                    marginStart = 0
                }
            }
        }
        sizeWeatherChip()
    }

    /**
     * Beside the clock the chip is a real companion: half the digits' size (32 sp,
     * or 22 sp while the clock is compact), nudged down so its glyphs sit on the
     * digits' OPTICAL center — geometric box-centering reads high next to thin
     * digits (their font metrics pad the top heavily). Under the date: 16 sp.
     */
    private fun sizeWeatherChip() {
        val inRow = binding.weather.parent === binding.clockRow
        val compact = clockCompact()
        val sp = if (!inRow) 16f else if (compact) CLOCK_SP_COMPACT / 2 else CLOCK_SP / 2
        binding.weather.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        binding.weather.translationY =
            if (inRow) (if (compact) 3f else 5f) * resources.displayMetrics.density else 0f
        binding.weather.typeface = android.graphics.Typeface.create(
            if (inRow) "sans-serif-light" else "sans-serif", android.graphics.Typeface.NORMAL
        )
    }

    /**
     * "Living clock": the digits take on the sky's hue — warm gold in sunshine, steel
     * blue in rain, icy white in snow, violet in storms — backed by a matching glow.
     * Static styling set once per weather refresh, so the battery cost is zero.
     */
    private fun styleClockForWeather(weatherCode: Int?) {
        if (weatherCode == null) {
            binding.clock.setShadowLayer(0f, 0f, 0f, 0)
            binding.clock.setTextColor(getColor(R.color.text_primary))
            return
        }
        // Every hue is saturated — a near-white "silver" blended into white digits was
        // invisible, which is why the effect looked dead in cloudy weather.
        val hue = when (weatherCode) {
            0, 1 -> 0xFFFFB733.toInt()          // sun: golden
            2, 3 -> 0xFF7E96C8.toInt()          // clouds: slate blue
            in 45..48 -> 0xFF8A93A6.toInt()     // fog: grey-blue
            in 51..67, in 80..82 -> 0xFF3D9BFF.toInt() // rain: azure
            in 71..77, in 85..86 -> 0xFF6FC5FF.toInt() // snow: ice blue
            in 95..99 -> 0xFF9E6FFF.toInt()     // storm: violet
            else -> 0xFF7E96C8.toInt()
        }
        // Color blend carries the effect (clearly visible); the glow reinforces it.
        // Radius stays ≤25px: larger text-shadow radii are unreliable when
        // hardware-accelerated on older devices.
        binding.clock.setTextColor(
            ColorUtils.blendARGB(getColor(R.color.text_primary), hue, 0.6f)
        )
        binding.clock.setShadowLayer(
            24f, 0f, 0f, ColorUtils.setAlphaComponent(hue, 0xD0)
        )
    }

    /** Tapping the weather chip opens the chosen app, else a weather web search. */
    private fun launchWeatherTarget() {
        haptic(binding.weather)
        val target = prefs.weatherTapTarget
        if (target.isNotEmpty()) {
            repo.byComponentKey(target)?.let {
                launchApp(it, binding.weather)
                return
            }
        }
        openUrl("https://www.google.com/search?q=" + Uri.encode(getString(R.string.weather_query)))
    }

    /**
     * One-time cold-start helper: lets the user pick go-to apps that fill the
     * suggestion slots until the prediction engine has learned enough. Pre-checks
     * sensible guesses (phone, SMS, browser, camera).
     */
    private fun showStarterPicker() {
        val apps = repo.visibleApps(prefs.hiddenApps)
        if (apps.isEmpty() || ioExecutor.isShutdown) return
        ioExecutor.execute {
            // defaultPicks resolves phone/SMS/browser/camera via PackageManager — IPC,
            // so not UI-thread work.
            val current = prefs.favorites.ifEmpty { PredictionEngine.defaultPicks(this) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val items = apps.map { AppPickerDialog.Item(it.label, repo.icon(it)) }
                val checked = BooleanArray(apps.size) { apps[it].packageName in current }
                AppPickerDialog.multiChoice(
                    this, getString(R.string.starter_dialog_title), items, checked
                ) {
                    prefs.favorites =
                        apps.indices.filter { checked[it] }.map { apps[it].packageName }
                    prefs.onboardingDone = true
                    updateStarterPill()
                    refreshSuggestions()
                }
            }
        }
    }

    // -------------------------------------------------------- gesture hints

    // Each edge cycles between its one- and two-finger bindings. One cycle = the hint
    // travels its short course in the swipe's direction while fading in, cruising,
    // then fading out at the end of the course; then the texts advance (`>` → `>>`).
    private val hintHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var hintStep = 0
    private var hintAnimator: android.animation.ValueAnimator? = null

    private fun startHints() {
        stopHints()
        // The hints advertise the swipe slots: nothing to show while those are off.
        val show = prefs.showGestureHints &&
            prefs.gestureMode != DrawnGestures.MODE_DRAWN &&
            binding.results.visibility != View.VISIBLE
        if (!show || !hasAnyHint()) {
            binding.hintLeft.visibility = View.GONE
            binding.hintRight.visibility = View.GONE
            return
        }
        hintStep = 0
        if (!prefs.animations) {
            // Static fallback: show the one-finger bindings, no motion, no cycling.
            setHintText(binding.hintLeft, leftEdgeText(Prefs.KEY_GESTURE_LR_1, 1), 0.85f)
            setHintText(binding.hintRight, rightEdgeText(Prefs.KEY_GESTURE_RL_1, 1), 0.85f)
            return
        }
        runHintCycle()
    }

    private fun stopHints() {
        hintHandler.removeCallbacksAndMessages(null)
        hintAnimator?.let {
            it.removeAllUpdateListeners()
            it.removeAllListeners()
            it.cancel()
        }
        hintAnimator = null
        binding.hintLeft.translationX = 0f
        binding.hintRight.translationX = 0f
    }

    private fun hasAnyHint(): Boolean = listOf(
        Prefs.KEY_GESTURE_LR_1, Prefs.KEY_GESTURE_LR_2,
        Prefs.KEY_GESTURE_RL_1, Prefs.KEY_GESTURE_RL_2,
    ).any { bindingLabel(prefs.gestureBinding(it)) != null }

    /**
     * One travel-and-fade pass for the current step, then advance. The alpha envelope
     * (in → cruise → out) plays over the same slow slide, so the hint dies exactly at
     * the end of its course — like a passing light trail.
     */
    private fun runHintCycle() {
        val arrows = if (hintStep == 0) 1 else 2
        val leftKey = if (hintStep == 0) Prefs.KEY_GESTURE_LR_1 else Prefs.KEY_GESTURE_LR_2
        val rightKey = if (hintStep == 0) Prefs.KEY_GESTURE_RL_1 else Prefs.KEY_GESTURE_RL_2
        // An open drawer owns its edge: no hint runs behind it. (The cycle keeps
        // running so the hint returns as soon as the drawer closes.)
        val hasLeft = if (binding.leftDrawer.isVisibleAtAll) {
            binding.hintLeft.visibility = View.GONE
            false
        } else {
            setHintText(binding.hintLeft, leftEdgeText(leftKey, arrows), 0f)
        }
        val hasRight = if (binding.rightDrawer.isVisibleAtAll) {
            binding.hintRight.visibility = View.GONE
            false
        } else {
            setHintText(binding.hintRight, rightEdgeText(rightKey, arrows), 0f)
        }
        if (!hasLeft && !hasRight) {
            // This step is unbound on both edges; show the other one next pass.
            hintStep = hintStep xor 1
            hintHandler.postDelayed({ runHintCycle() }, 250)
            return
        }
        val travel = 26 * resources.displayMetrics.density
        hintAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3600
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val alpha = 0.85f * when {
                    f < 0.22f -> f / 0.22f            // fade in at the start of the course
                    f > 0.72f -> (1f - f) / 0.28f     // fade out as it reaches the end
                    else -> 1f
                }
                if (hasLeft) {
                    binding.hintLeft.translationX = travel * f
                    binding.hintLeft.alpha = alpha
                }
                if (hasRight) {
                    binding.hintRight.translationX = -travel * f
                    binding.hintRight.alpha = alpha
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    hintStep = hintStep xor 1
                    hintHandler.postDelayed({ runHintCycle() }, 250)
                }
            })
            start()
        }
    }

    /** Applies text/color to a hint; null text hides it. Returns whether it is shown. */
    private fun setHintText(view: TextView, text: String?, alpha: Float): Boolean {
        if (text == null) {
            view.visibility = View.GONE
            return false
        }
        view.setTextColor(ColorUtils.setAlphaComponent(accentColor(), 0xB0))
        view.text = text
        view.alpha = alpha
        view.translationX = 0f
        view.visibility = View.VISIBLE
        return true
    }

    private fun leftEdgeText(key: String, arrows: Int): String? {
        val label = bindingLabel(prefs.gestureBinding(key)) ?: return null
        return "${">".repeat(arrows)} $label"
    }

    private fun rightEdgeText(key: String, arrows: Int): String? {
        val label = bindingLabel(prefs.gestureBinding(key)) ?: return null
        return "$label ${"<".repeat(arrows)}"
    }

    /** Human label for an encoded binding, or null for NONE (hint hidden). */
    private fun bindingLabel(encoded: String): String? {
        val spec = GestureBinding.decode(encoded)
        return when (spec.action) {
            GestureAction.NONE -> null
            GestureAction.OPEN_APP -> spec.appKey?.let { repo.byComponentKey(it) }?.label
            GestureAction.APP_DRAWER -> prefs.drawer(spec.drawerIndex).name
            else -> getString(spec.action.labelRes)
        }
    }

    private fun updateStarterPill() {
        binding.starterPill.visibility =
            if (prefs.predictions && !prefs.onboardingDone) View.VISIBLE else View.GONE
    }

    private fun lockScreen() {
        if (LockService.lockScreen()) {
            haptic(binding.root)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.lock_needs_service_title)
            .setMessage(R.string.lock_needs_service_message)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                LockService.openAccessibilitySettings(this)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAppMenu(entry: AppEntry, anchor: View) {
        haptic(anchor)
        val boosted = entry.packageName in prefs.boostedApps
        val noTrio = entry.packageName in prefs.noTrioApps
        fun icon(res: Int) = androidx.core.content.ContextCompat.getDrawable(this, res)
        val items = listOf(
            AppPickerDialog.Item(
                getString(if (boosted) R.string.menu_unboost else R.string.menu_boost),
                icon(R.drawable.ic_boost)
            ),
            AppPickerDialog.Item(
                getString(if (noTrio) R.string.menu_allow_trio else R.string.menu_no_trio),
                icon(R.drawable.ic_block)
            ),
            AppPickerDialog.Item(getString(R.string.menu_add_to_drawer), icon(R.drawable.ic_apps)),
            AppPickerDialog.Item(getString(R.string.menu_app_info), icon(R.drawable.ic_info)),
            AppPickerDialog.Item(getString(R.string.menu_hide), icon(R.drawable.ic_eye_off)),
            AppPickerDialog.Item(getString(R.string.menu_uninstall), icon(R.drawable.ic_delete)),
        )
        AppPickerDialog.singleChoice(this, entry.label, items, -1) { which ->
            when (which) {
                0 -> {
                    prefs.boostedApps =
                        if (boosted) prefs.boostedApps - entry.packageName
                        else prefs.boostedApps + entry.packageName
                    refreshSuggestions()
                }
                1 -> {
                    prefs.noTrioApps =
                        if (noTrio) prefs.noTrioApps - entry.packageName
                        else prefs.noTrioApps + entry.packageName
                    refreshSuggestions()
                }
                2 -> pickDrawerFor(entry)
                3 -> startActivitySafely(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${entry.packageName}")
                    )
                )
                4 -> {
                    prefs.hideApp(entry.packageName)
                    refreshSuggestions()
                    onQueryChanged(binding.searchInput.text.toString())
                }
                5 -> startActivitySafely(
                    Intent(Intent.ACTION_DELETE, Uri.parse("package:${entry.packageName}"))
                )
            }
        }
    }

    /** "Add to a drawer…": appends the app to the chosen drawer's list. */
    private fun pickDrawerFor(entry: AppEntry) {
        val drawers = prefs.drawers()
        val items = drawers.map {
            AppPickerDialog.Item(
                it.name, androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_apps)
            )
        }
        AppPickerDialog.singleChoice(this, getString(R.string.menu_add_to_drawer), items, -1) { which ->
            val drawer = drawers[which]
            if (drawer.apps.isEmpty()) {
                Toast.makeText(this, R.string.drawer_drop_needs_list, Toast.LENGTH_LONG).show()
            } else {
                prefs.saveDrawer(
                    drawer.index, drawer.name, (drawer.apps - entry.componentKey) + entry.componentKey
                )
                refreshOpenDrawers()
            }
        }
    }

    // ---------------------------------------------------------- predictions

    // A deeper ranking than the visible trio: swiping the row pages through it.
    private var suggestionPool: List<AppEntry> = emptyList()
    private var suggestionPage = 0

    private fun refreshSuggestions() {
        if (!prefs.predictions) {
            // Static mode: the user's go-to apps, nothing learned or logged.
            val hidden = prefs.hiddenApps
            val favs = prefs.favorites
                .filter { it !in hidden }
                .mapNotNull { repo.byPackage(it) }
            suggestionPool = favs
            suggestionPage = 0
            applySuggestions(visibleSuggestionPool().take(3), animate = false)
            return
        }
        PredictionEngine.computeSuggestions(this, SUGGESTION_POOL_SIZE) { ranked, scores ->
            repo.usageBoost = scores
            suggestionPool = ranked.mapNotNull { repo.byPackage(it) }
            suggestionPage = 0
            applySuggestions(visibleSuggestionPool().take(3), animate = true)
        }
    }

    private fun suggestionViews() =
        listOf(binding.suggestLeft, binding.suggestMain, binding.suggestRight)

    /** Pages the visible trio through the deeper ranking (wraps around). */
    private fun cycleSuggestions(direction: Int) {
        val pool = visibleSuggestionPool()
        val pages = (pool.size + 2) / 3
        if (pages <= 1) {
            // Nothing to page to; if a live lean had started, straighten back up.
            if (prefs.animations) {
                for (v in suggestionViews()) v.animate().rotationY(0f).setDuration(160).start()
            }
            return
        }
        haptic(binding.suggestionsBlock)
        // Remember what the engine proposed before the first swipe of this burst:
        // if a different app launches within seconds, that trio was wrong.
        if (System.currentTimeMillis() - lastTrioSwipeTs > TRIO_MISS_WINDOW_MS) {
            swipedTrios.clear()
            swipedTrios += suggestions.mapNotNull { it?.packageName }
        }
        lastTrioSwipeTs = System.currentTimeMillis()
        suggestionPage = (suggestionPage + direction + pages) % pages
        // Wrap-around window: a pool not divisible by 3 must not leave blank
        // slots on the last page (the music filter makes 12 into 11, e.g.).
        val next = (0 until 3).map { pool[(suggestionPage * 3 + it) % pool.size] }
        // Each page swiped to is a proposal too (bounded: a burst can't outgrow the pool).
        if (swipedTrios.size <= pages) swipedTrios += next.map { it.packageName }
        // Page direction is opposite the finger: the coin turns with the finger.
        if (prefs.animations) flipSuggestionsTo(next, -direction)
        else applySuggestions(next, animate = false)
    }

    /**
     * Coin-flip on the vertical axis toward [visualDir] (the finger's direction):
     * completes the turn from wherever the live lean left the trio, swaps it, and
     * rotates the new one back in.
     */
    private fun flipSuggestionsTo(entries: List<AppEntry>, visualDir: Int) {
        val views = suggestionViews()
        val camera = 9000 * resources.displayMetrics.density
        val out = 90f * visualDir
        for (v in views) {
            v.cameraDistance = camera
            v.animate().rotationY(out).setDuration(130)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .start()
        }
        binding.suggestMain.postDelayed({
            applySuggestions(entries, animate = false)
            for ((i, v) in views.withIndex()) {
                v.rotationY = -out
                v.animate().rotationY(0f).setDuration(190)
                    .setStartDelay(35L * i)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
        }, 140)
    }

    // ------------------------------------------------ suggestion swipe visuals

    // Live feedback while swiping the suggestions row: an accent glow rides under
    // the finger, blooming into sparkles as the swipe nears its trigger distance.
    private var suggSwipeActive = false
    private var suggSwipeArmed = false

    private fun suggTriggerPx(): Float = 56 * resources.displayMetrics.density

    private fun updateSuggestionSwipe(event: MotionEvent) {
        val dx = event.x - downX
        val dy = event.y - downY
        if (!suggSwipeActive) {
            val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
            if (abs(dx) < slop || abs(dx) < abs(dy) * 1.2f) return
            suggSwipeActive = true
            suggSwipeArmed = false
            binding.swipeGlow.setImageDrawable(glowDrawable(accentColor(), 48f))
            binding.swipeSparkle.setColor(accentColor())
            binding.swipeGlow.visibility = View.VISIBLE
        }
        val progress = (abs(dx) / suggTriggerPx()).coerceAtMost(1.3f)
        val glow = binding.swipeGlow
        val half = glow.layoutParams.width / 2f
        glow.x = event.x - half
        glow.y = event.y - half
        glow.alpha = 0.35f + 0.65f * progress.coerceAtMost(1f)
        val scale = 0.55f + 0.55f * progress
        glow.scaleX = scale
        glow.scaleY = scale
        if (prefs.animations) {
            // The coin flip starts with the finger: the trio leans further over as
            // the swipe builds, and the release animation completes the turn from
            // wherever the finger left it.
            val lean = LIVE_FLIP_DEG * progress.coerceAtMost(1f) * (if (dx < 0) -1 else 1)
            val camera = 9000 * resources.displayMetrics.density
            for (v in suggestionViews()) {
                v.cameraDistance = camera
                v.rotationY = lean
            }
            // Powder sparkles living around the finger, denser toward the trigger.
            binding.swipeSparkle.emit(event.x, event.y, progress.coerceAtMost(1f))
        }
        // A tick the moment the swipe is far enough to take.
        if (progress >= 1f && !suggSwipeArmed) {
            suggSwipeArmed = true
            haptic(binding.suggestionsBlock)
        } else if (progress < 1f) {
            suggSwipeArmed = false
        }
    }

    private fun finishSuggestionSwipe(dx: Float, x: Float, y: Float, confirmed: Boolean) {
        suggSwipeActive = false
        val taken = confirmed && abs(dx) >= suggTriggerPx()
        binding.swipeGlow.animate().alpha(0f).setDuration(160).withEndAction {
            binding.swipeGlow.visibility = View.GONE
        }.start()
        if (taken) {
            // Completion firework at the release point; leftover powder dies on its own.
            if (prefs.animations) binding.swipeSparkle.burst(x, y)
            cycleSuggestions(if (dx < 0) 1 else -1)
        } else if (prefs.animations) {
            // Cancelled: the trio leans back upright.
            for (v in suggestionViews()) v.animate().rotationY(0f).setDuration(160).start()
        }
    }

    private fun applySuggestions(entries: List<AppEntry>, animate: Boolean) {
        suggestions = listOf(entries.getOrNull(0), entries.getOrNull(1), entries.getOrNull(2))
        bindSuggestion(
            suggestions[0], binding.suggestMain,
            binding.suggestMainIcon, binding.suggestMainLabel, binding.suggestMainBadge
        )
        bindSuggestion(
            suggestions[1], binding.suggestLeft,
            binding.suggestLeftIcon, binding.suggestLeftLabel, binding.suggestLeftBadge
        )
        bindSuggestion(
            suggestions[2], binding.suggestRight,
            binding.suggestRightIcon, binding.suggestRightLabel, binding.suggestRightBadge
        )
        if (animate && prefs.animations) animateSuggestionsIn()
    }

    private fun bindSuggestion(
        entry: AppEntry?, container: View, icon: ImageView, label: TextView, badge: TextView,
    ) {
        container.rotationY = 0f // clear any leftover coin-flip lean
        if (entry == null) {
            container.visibility = View.INVISIBLE
            return
        }
        container.visibility = View.VISIBLE
        val drawable = repo.icon(entry)
        // A miss means the pack icon is still loading. Keep the icon already
        // shown for this same app; a different app must not inherit it.
        if (drawable != null || icon.tag != entry.componentKey) {
            icon.setImageDrawable(drawable)
        }
        icon.tag = entry.componentKey
        label.text = entry.label
        val count = badgeFor(entry.packageName)
        badge.visibility = if (count > 0) View.VISIBLE else View.GONE
        if (count > 0) badge.text = if (count > 99) "99+" else count.toString()
    }

    private fun animateSuggestionsIn() {
        for ((i, v) in listOf(
            binding.suggestMain, binding.suggestLeft, binding.suggestRight
        ).withIndex()) {
            if (v.visibility != View.VISIBLE) continue
            v.alpha = 0f
            v.translationY = 24f
            v.animate().alpha(1f).translationY(0f)
                .setDuration(220L)
                .setStartDelay(40L * i)
                .start()
        }
    }

    private fun onAppsChanged() {
        refreshSuggestions()
        updateNewAppSpot()
        refreshOpenDrawers()
        if (binding.results.visibility == View.VISIBLE) {
            onQueryChanged(binding.searchInput.text.toString())
        }
    }

    // ------------------------------------------------------------ now playing

    private var lastMusicPkg: String? = null

    private fun setupMusic() {
        // Pure text glyphs only: the ⏮⏸⏭ family renders as colored emoji on Pixel
        // even with the U+FE0E text-presentation selector, ignoring the accent
        // tint. « » ► ❚ have no emoji form — and match the CLI notation anyway.
        binding.musicPrev.text = "«"
        binding.musicNext.text = "»"
        binding.musicPlay.setOnClickListener {
            haptic(it)
            MediaWatch.playPause()
        }
        binding.musicNext.setOnClickListener {
            haptic(it)
            MediaWatch.next()
        }
        binding.musicPrev.setOnClickListener {
            haptic(it)
            MediaWatch.previous()
        }
        binding.musicInfo.setOnClickListener { v ->
            MediaWatch.current?.let { now ->
                repo.byPackage(now.pkg)?.let { launchApp(it, v) }
            }
        }
        // Long-press anywhere on the row jumps to its settings domain.
        fun View.opensMusicSettings() {
            setOnLongClickListener {
                haptic(this)
                SettingsActivity.open(this@MainActivity, SettingsActivity.SCREEN_NOTIFICATIONS)
                true
            }
        }
        binding.musicRow.opensMusicSettings()
        binding.musicInfo.opensMusicSettings()
    }

    /** Shows/refreshes the now-playing row; also re-derives the suggestion trio —
     *  the playing app steps out of it (row on) or jumps to its front (row off). */
    private fun renderMusic() {
        val session = MediaWatch.current
        val now = if (prefs.musicWidget) session else null
        val visible = now != null && binding.results.visibility != View.VISIBLE
        binding.musicRow.visibility = if (visible) View.VISIBLE else View.GONE
        if (now != null) {
            val label = fr.arichard.lastlauncher.notify.MediaState
                .displayLabel(now.artist, now.title)
                .ifBlank { repo.byPackage(now.pkg)?.label ?: now.pkg }
            binding.musicInfo.text = "♪ $label"
            binding.musicPlay.text = if (now.playing) "❚❚" else "►"
            val accent = accentColor()
            binding.musicPrev.setTextColor(accent)
            binding.musicPlay.setTextColor(accent)
            binding.musicNext.setTextColor(accent)
        }
        if (lastMusicPkg != session?.pkg) {
            lastMusicPkg = session?.pkg
            suggestionPage = 0
            // Skip while the ranking hasn't arrived yet (resume race): applying an
            // empty pool blanked the trio.
            if (suggestionPool.isNotEmpty()) {
                applySuggestions(visibleSuggestionPool().take(3), animate = false)
            }
        }
    }

    /**
     * The ranking, minus everything the home screen already shows elsewhere: the
     * app in the now-playing row, the new-app spotlight's apps, and the parked
     * apps — each of those is one tap away already, so suggesting it wastes a
     * slot. With the now-playing row off, the playing app instead jumps to the
     * trio's front (it's the single most likely next tap).
     */
    private fun visibleSuggestionPool(): List<AppEntry> {
        val excluded = HashSet<String>(prefs.noTrioApps)
        val music = MediaWatch.current?.pkg?.takeIf { it !in excluded }
        if (music != null && prefs.musicWidget) excluded += music
        if (prefs.newAppSpotEnabled) excluded += prefs.newApps()
        if (prefs.parkEnabled) {
            for (key in prefs.parkedApps()) {
                repo.byComponentKey(key)?.let { excluded += it.packageName }
            }
        }
        val pool = suggestionPool.filter { it.packageName !in excluded }
        return if (music != null && !prefs.musicWidget) {
            listOfNotNull(repo.byPackage(music)) + pool.filter { it.packageName != music }
        } else {
            pool
        }
    }

    // ------------------------------------------- notification badges & ticker

    /** Bubble count for a package; 0 when badges are off or access is missing. */
    private fun badgeFor(pkg: String): Int =
        if (prefs.notifBadges) NotifListener.count(pkg) else 0

    private var lastNotifPkgs: Set<String> = emptySet()

    /** Active-notification set changed: refresh every visible badge and the ticker. */
    private fun onNotificationsChanged() {
        // Which apps notify feeds the prediction ranking; recompute only when that
        // set changes (not on every count bump) to keep this cheap.
        val notifying = NotifListener.counts.filterValues { it > 0 }.keys
        if (notifying != lastNotifPkgs) {
            lastNotifPkgs = notifying
            if (prefs.predictions) refreshSuggestions()
        }
        // Suggestions: re-bind badges only, no re-prediction.
        for ((entry, badge) in listOf(
            suggestions.getOrNull(0) to binding.suggestMainBadge,
            suggestions.getOrNull(1) to binding.suggestLeftBadge,
            suggestions.getOrNull(2) to binding.suggestRightBadge,
        )) {
            if (entry == null) continue
            val count = badgeFor(entry.packageName)
            badge.visibility = if (count > 0) View.VISIBLE else View.GONE
            if (count > 0) badge.text = if (count > 99) "99+" else count.toString()
        }
        if (binding.results.visibility == View.VISIBLE) adapter.notifyDataSetChanged()
        binding.leftDrawer.refreshBadges()
        binding.rightDrawer.refreshBadges()
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            startTicker()
        }
    }

    // The ticker shows one unread message at a time: fade in, hold, fade to the next.
    private val tickerHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var tickerIndex = 0
    private val tickerRunnable = object : Runnable {
        override fun run() {
            showNextTickerMessage()
            tickerHandler.postDelayed(this, prefs.tickerSeconds * 1000L)
        }
    }

    private fun startTicker() {
        tickerHandler.removeCallbacks(tickerRunnable)
        val active = prefs.messageTicker && NotifListener.messages.isNotEmpty()
        if (!active) {
            binding.ticker.visibility = View.GONE
            return
        }
        tickerIndex = 0
        tickerHandler.post(tickerRunnable)
    }

    private fun stopTicker() {
        tickerHandler.removeCallbacks(tickerRunnable)
    }

    private var lastTickerKey: String? = null

    private fun showNextTickerMessage() {
        val messages = NotifListener.messages
        if (messages.isEmpty()) {
            binding.ticker.visibility = View.GONE
            lastTickerKey = null
            tickerHandler.removeCallbacks(tickerRunnable)
            return
        }
        val msg = messages[tickerIndex % messages.size]
        tickerIndex++
        binding.ticker.setOnClickListener {
            repo.byPackage(msg.pkg)?.let { entry -> launchApp(entry, binding.ticker) }
        }
        // A single notification "cycles" with itself: same content as last time
        // means rebind quietly, no fade — the blink was the crossfade to itself.
        val key = "${msg.pkg}|${msg.title}|${msg.text}"
        val unchanged = key == lastTickerKey && binding.ticker.visibility == View.VISIBLE
        lastTickerKey = key
        val bind = {
            val appLabel = repo.byPackage(msg.pkg)?.label ?: msg.pkg
            if (prefs.tickerTwoLines) {
                binding.tickerTitle.text = "$appLabel · ${msg.title}"
                binding.tickerText.text = msg.text
                binding.tickerText.visibility = View.VISIBLE
            } else {
                binding.tickerTitle.text = "$appLabel · ${msg.title} — ${msg.text}"
                binding.tickerText.visibility = View.GONE
            }
        }
        if (!prefs.animations || unchanged) {
            bind()
            binding.ticker.alpha = 0.92f
            binding.ticker.visibility = View.VISIBLE
            return
        }
        binding.ticker.animate().alpha(0f).setDuration(250).withEndAction {
            bind()
            binding.ticker.translationY = 6 * resources.displayMetrics.density
            binding.ticker.visibility = View.VISIBLE
            binding.ticker.animate().alpha(0.92f).translationY(0f).setDuration(350).start()
        }.start()
    }

    // ------------------------------------------------------------- updates

    private fun checkForUpdate() {
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            val version = try {
                UpdateManager.maybeDailyCheck(this)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                pendingUpdateVersion = version
                if (version != null) {
                    binding.updatePill.text = getString(R.string.update_pill, version)
                    binding.updatePill.visibility = View.VISIBLE
                } else {
                    binding.updatePill.visibility = View.GONE
                }
            }
        }
    }

    // ---------------------------------------------------------- status line

    private var statusReceiver: android.content.BroadcastReceiver? = null

    private fun setupStatusLine() {
        unregisterStatusReceiver()
        val enabled = prefs.statusTokens
        val statusOn = prefs.showStatusLine && enabled.isNotEmpty()
        if (!statusOn) {
            binding.statusLine.visibility = View.GONE
        } else {
            binding.statusLine.setTextColor(ColorUtils.setAlphaComponent(accentColor(), 0xC0))
            refreshStatusLine()
        }
        // The minute tick drives both the status line and the agenda countdown, so
        // it's registered when either is live. Only subscribe to the (frequent)
        // battery broadcasts when the battery token is actually shown.
        if (!statusOn && !prefs.agendaEnabled) return
        statusReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: Intent?) {
                if (statusOn) refreshStatusLine()
                if (i?.action == Intent.ACTION_TIME_TICK) renderAgenda()
            }
        }
        val filter = android.content.IntentFilter(Intent.ACTION_TIME_TICK)
        if (statusOn && StatusLine.BATTERY in enabled) {
            filter.addAction(Intent.ACTION_BATTERY_CHANGED)
            filter.addAction(Intent.ACTION_POWER_CONNECTED)
            filter.addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        // Rare, user-driven broadcasts: free to listen to while in front, and they
        // keep the token honest between two minute ticks.
        if (statusOn && StatusLine.RINGER in enabled) {
            filter.addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
            filter.addAction(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        }
        if (statusOn && StatusLine.BT in enabled) {
            filter.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            filter.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(statusReceiver, filter)
    }

    private fun unregisterStatusReceiver() {
        statusReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // already unregistered
            }
        }
        statusReceiver = null
    }

    private fun refreshStatusLine() {
        if (!prefs.showStatusLine) return
        val enabled = prefs.statusTokens
        if (enabled.isEmpty()) {
            binding.statusLine.visibility = View.GONE
            return
        }
        if (ioExecutor.isShutdown) return
        // The agenda's cached events are a main-thread field; the pure row pass is
        // the same one renderAgenda does on every tick.
        val event = if (StatusLine.EVENT in enabled) nextAgendaEvent() else null
        val uptime = if (StatusLine.UPTIME in enabled) android.os.SystemClock.elapsedRealtime() else 0L
        // Brain fields: a prefs parse, two in-memory reads — main thread is fine.
        val hitRate = if (StatusLine.HITRATE in enabled) {
            Calibration.parse(prefs.calibration).let { if (it.globalN > 0) it.globalEma else null }
        } else null
        val contextEvent = if (StatusLine.CONTEXT in enabled) ContextSignals.activeEvent() else null
        val satiated = if (StatusLine.SATIATED in enabled) PredictionEngine.satiatedCount() else 0
        // This runs every minute while the launcher is in front, and each field is a
        // binder or disk read — gather them off-thread, render back on main.
        ioExecutor.execute {
            // Compute only the fields that are actually shown.
            var percent = 0
            var charging = false
            if (StatusLine.BATTERY in enabled) {
                val battery = registerReceiver(
                    null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
                val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                percent = if (level >= 0 && scale > 0) level * 100 / scale else 0
                val status = battery?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
                charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == android.os.BatteryManager.BATTERY_STATUS_FULL
            }
            val net = if (StatusLine.NETWORK in enabled) currentNet() else StatusLine.Net.OFFLINE
            val alarm = if (StatusLine.ALARM in enabled) nextAlarmText() else null
            val storage = if (StatusLine.STORAGE in enabled) freeStorageGb() else 0.0
            val dbBytes = if (StatusLine.DB in enabled) {
                try {
                    getDatabasePath("usage.db").length()
                } catch (e: Exception) {
                    0L
                }
            } else 0L
            val wifiName = if (StatusLine.WIFI_NAME in enabled && net == StatusLine.Net.WIFI) {
                ContextSignals.currentSsid(this)
            } else null
            val bt = StatusLine.BT in enabled && AmbientState.btAudioConnected(this)
            val ringer = if (StatusLine.RINGER in enabled) currentRinger() else StatusLine.Ringer.NORMAL
            val ram = if (StatusLine.RAM in enabled) freeRamGb() else 0.0

            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                fun render(launches: Int, remembered: Int, days: Int) {
                    if (isDestroyed) return
                    binding.statusLine.text = clickableStatusText(
                        StatusLine.segments(
                            enabled,
                            StatusLine.Values(
                                percent, charging, net, alarm, launches, storage, dbBytes,
                                wifiName = wifiName, btAudio = bt, ringer = ringer,
                                nextEventMinutes = event?.first, nextEventTitle = event?.second,
                                freeRamGb = ram, uptimeMs = uptime,
                                hitRate = hitRate, launchesRemembered = remembered,
                                historyDays = days, contextEvent = contextEvent,
                                satiatedCount = satiated,
                            )
                        ),
                        net
                    )
                    binding.statusLine.movementMethod =
                        android.text.method.LinkMovementMethod.getInstance()
                    binding.statusLine.visibility = View.VISIBLE
                }
                // The two DB-backed fields go through the predict executor and post back.
                fun withMemory(launches: Int) {
                    if (StatusLine.MEMORY in enabled) {
                        PredictionEngine.memoryStats(this) { count, days -> render(launches, count, days) }
                    } else render(launches, 0, 0)
                }
                if (StatusLine.LAUNCHES in enabled) PredictionEngine.launchesToday(this) { withMemory(it) }
                else withMemory(0)
            }
        }
    }

    /** Each token becomes tappable, opening its related app or settings screen. */
    private fun clickableStatusText(
        segments: List<Pair<String, String>>, net: StatusLine.Net,
    ): CharSequence {
        val text = android.text.SpannableStringBuilder("› ")
        for ((i, segment) in segments.withIndex()) {
            if (i > 0) text.append("  ·  ")
            val start = text.length
            text.append(segment.second)
            val span = object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) {
                    haptic(binding.statusLine)
                    when (segment.first) {
                        StatusLine.BATTERY ->
                            openSettingsAction(Intent.ACTION_POWER_USAGE_SUMMARY)
                        StatusLine.NETWORK ->
                            if (net == StatusLine.Net.WIFI) onWifiTokenTapped()
                            else openSettingsAction(Settings.ACTION_WIRELESS_SETTINGS)
                        StatusLine.WIFI_NAME -> onWifiTokenTapped()
                        StatusLine.BT -> openSettingsAction(Settings.ACTION_BLUETOOTH_SETTINGS)
                        StatusLine.RINGER -> openSettingsAction(Settings.ACTION_SOUND_SETTINGS)
                        StatusLine.ALARM ->
                            startActivitySafely(Intent(AlarmClock.ACTION_SHOW_ALARMS))
                        StatusLine.EVENT -> startActivitySafely(
                            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
                        )
                        StatusLine.STORAGE ->
                            openSettingsAction(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                        StatusLine.RAM, StatusLine.UPTIME ->
                            openSettingsAction(Settings.ACTION_DEVICE_INFO_SETTINGS)
                        // Brain tokens (launch count, DB size, hit rate…) live in the insights screen.
                        else -> startActivity(Intent(this@MainActivity, InsightsActivity::class.java))
                    }
                }

                override fun updateDrawState(ds: android.text.TextPaint) {
                    // Keep the terminal look: no underline, no link color.
                }
            }
            text.setSpan(span, start, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return text
    }

    private fun freeStorageGb(): Double = try {
        val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
        stat.availableBytes.toDouble() / 1_000_000_000.0
    } catch (e: Exception) {
        0.0
    }

    private fun freeRamGb(): Double = try {
        val info = android.app.ActivityManager.MemoryInfo()
        getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(info)
        info.availMem.toDouble() / 1_000_000_000.0
    } catch (e: Exception) {
        0.0
    }

    /** Do-not-disturb wins over the ringer switch: it is what actually silences. */
    private fun currentRinger(): StatusLine.Ringer = try {
        val filter = getSystemService(android.app.NotificationManager::class.java)
            ?.currentInterruptionFilter
        if (filter != null && filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        ) {
            StatusLine.Ringer.DND
        } else {
            when (getSystemService(android.media.AudioManager::class.java)?.ringerMode) {
                android.media.AudioManager.RINGER_MODE_VIBRATE -> StatusLine.Ringer.VIBRATE
                android.media.AudioManager.RINGER_MODE_SILENT -> StatusLine.Ringer.SILENT
                else -> StatusLine.Ringer.NORMAL
            }
        }
    } catch (e: Exception) {
        StatusLine.Ringer.NORMAL
    }

    /**
     * (minutes until it starts, title) of the agenda's next timed event, from the
     * events already cached for the stream — all-day events have no countdown.
     */
    private fun nextAgendaEvent(): Pair<Int, String>? {
        if (!prefs.agendaEnabled || agendaEvents.isEmpty()) return null
        val now = System.currentTimeMillis()
        val rows = Agenda.rows(
            agendaEvents.filter { !it.allDay }, now, horizonDays = prefs.agendaDays,
        )
        val row = rows.firstOrNull { it is Agenda.Row.Event } as? Agenda.Row.Event ?: return null
        val minutes = ((row.event.begin - now) / 60_000L).toInt()
        return minutes to row.event.title
    }

    private fun currentNet(): StatusLine.Net {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
            ?: return StatusLine.Net.OFFLINE
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return StatusLine.Net.OFFLINE
        return when {
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> StatusLine.Net.WIFI
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> StatusLine.Net.CELLULAR
            else -> StatusLine.Net.OFFLINE
        }
    }

    private fun nextAlarmText(): String? {
        // Two flawed sources, reconciled: AlarmClockInfo.triggerTime is authoritative
        // and timezone-safe but some clock apps schedule it earlier than the alarm
        // they display (smart-wake / pre-wake offsets); NEXT_ALARM_FORMATTED matches
        // the Clock app but is a deprecated string some ROMs leave stale or format
        // oddly. Trusting it verbatim showed plainly wrong times, so it is only
        // believed when it lands within the pre-wake window after the trigger.
        // (Raw values from both sources are visible in the Insights screen.)
        val am = getSystemService(android.app.AlarmManager::class.java) ?: return null
        val info = am.nextAlarmClock ?: return null // framework says no alarm: show none
        val formatted = try {
            @Suppress("DEPRECATION")
            Settings.System.getString(contentResolver, Settings.System.NEXT_ALARM_FORMATTED)
        } catch (e: Exception) {
            null
        }
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = info.triggerTime }
        val triggerMinutes =
            cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val display =
            StatusLine.reconcileAlarmMinutes(StatusLine.parseTimeOfDay(formatted), triggerMinutes)
        if (display != triggerMinutes) {
            // Pre-wake case: re-time the trigger instant to the Clock app's hour.
            cal.set(java.util.Calendar.HOUR_OF_DAY, display / 60)
            cal.set(java.util.Calendar.MINUTE, display % 60)
        }
        return android.text.format.DateFormat.getTimeFormat(this).format(cal.time)
    }

    // --------------------------------------------------------------- agenda

    private var agendaEvents: List<Agenda.EventInstance> = emptyList()
    private var agendaObserver: android.database.ContentObserver? = null
    private val agendaHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val agendaReload = Runnable { refreshAgenda() }
    // "Show only on gesture" mode: the stream stays hidden until summoned.
    private var agendaShownByGesture = false

    /** The AGENDA gesture: summon/dismiss in gesture mode, refresh in always-on. */
    private fun toggleAgenda() {
        if (!prefs.agendaEnabled || !CalendarFeed.hasPermission(this)) {
            // Not set up yet: land on the agenda settings rather than a dead swipe.
            SettingsActivity.open(this, SettingsActivity.SCREEN_AGENDA)
            return
        }
        if (prefs.agendaOnGesture) {
            agendaShownByGesture = !agendaShownByGesture
            if (agendaShownByGesture) refreshAgenda() else renderAgenda()
        } else {
            refreshAgenda()
        }
    }

    private fun setupAgenda() {
        binding.agenda.haptic = { v -> haptic(v) }
        binding.agenda.onLocationClick = { location ->
            // Straight into navigation: any maps app resolves the geo query.
            startActivitySafely(
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(location)))
            )
        }
        binding.agenda.onOpenEvent = { event ->
            // All-day instances must carry their raw UTC begin + the all-day flag,
            // or the calendar app can't resolve them and slowly opens its main view.
            startActivitySafely(
                Intent(Intent.ACTION_VIEW)
                    .setData(
                        android.content.ContentUris.withAppendedId(
                            android.provider.CalendarContract.Events.CONTENT_URI, event.eventId
                        )
                    )
                    .putExtra(
                        android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME,
                        event.providerBegin
                    )
                    .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, event.end)
                    .putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, event.allDay)
            )
        }
        // The stream forwards what it doesn't use, like the drawers do.
        binding.agenda.onSwipe = { dx, dy, dtMs, fingers ->
            handleSwipe(dx, dy, dtMs, fingers.coerceIn(1, 2), fromDrawer = true)
        }
        // Header: tap opens the calendar app, + creates an event, long-press = settings.
        binding.agendaHeaderTitle.text = "▤ " + getString(R.string.agenda_header_title)
        binding.agendaHeaderTitle.setOnClickListener {
            haptic(it)
            startActivitySafely(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
            )
        }
        binding.agendaNewEvent.setOnClickListener {
            haptic(it)
            startActivitySafely(
                Intent(Intent.ACTION_INSERT)
                    .setData(android.provider.CalendarContract.Events.CONTENT_URI)
            )
        }
        fun View.opensAgendaSettings() {
            setOnLongClickListener {
                haptic(this)
                SettingsActivity.open(this@MainActivity, SettingsActivity.SCREEN_AGENDA)
                true
            }
        }
        binding.agendaHeader.opensAgendaSettings()
        binding.agendaHeaderTitle.opensAgendaSettings()
        binding.agenda.opensAgendaSettings() // empty area below the last row
    }

    private fun refreshAgenda() {
        if (!prefs.agendaEnabled || !CalendarFeed.hasPermission(this)) {
            binding.agenda.visibility = View.GONE
            binding.agendaHeader.visibility = View.GONE
            return
        }
        CalendarFeed.load(this, prefs.agendaDays, prefs.agendaExcludedCalendars) { events ->
            if (isDestroyed) return@load
            agendaEvents = events
            renderAgenda()
        }
    }

    /** Re-derives rows from cached events — cheap, also runs on the minute tick. */
    private fun renderAgenda() {
        if (!prefs.agendaEnabled || !CalendarFeed.hasPermission(this)) {
            binding.agenda.visibility = View.GONE
            binding.agendaHeader.visibility = View.GONE
            return
        }
        val source =
            if (prefs.agendaShowAllDay) agendaEvents else agendaEvents.filter { !it.allDay }
        val rows = Agenda.rows(
            source, System.currentTimeMillis(),
            allDayHighlight = prefs.agendaAllDayHighlight, horizonDays = prefs.agendaDays,
        )
        binding.agenda.tapOpensApp = prefs.agendaTapOpensApp
        binding.agenda.configure(
            prefs.agendaTextSizeSp, prefs.agendaLines, prefs.agendaShowCountdown
        )
        binding.agenda.setAccent(accentColor())
        binding.agenda.submit(rows)
        val hidden = rows.isEmpty() ||
            binding.results.visibility == View.VISIBLE ||
            anyDrawerOpen || // the wheel needs the width; the stream yields
            (prefs.agendaOnGesture && !agendaShownByGesture)
        binding.agenda.visibility = if (hidden) View.GONE else View.VISIBLE
        binding.agendaHeader.visibility = binding.agenda.visibility
        if (!hidden) {
            val accent = accentColor()
            binding.agendaHeaderTitle.setTextColor(ColorUtils.setAlphaComponent(accent, 0x99))
            binding.agendaNewEvent.setTextColor(ColorUtils.setAlphaComponent(accent, 0xCC))
        }
    }

    private fun registerAgendaObserver() {
        if (!prefs.agendaEnabled || !CalendarFeed.hasPermission(this)) return
        val observer = object : android.database.ContentObserver(agendaHandler) {
            override fun onChange(selfChange: Boolean) {
                // Provider syncs fire bursts of change events; coalesce to one reload.
                agendaHandler.removeCallbacks(agendaReload)
                agendaHandler.postDelayed(agendaReload, 500)
            }
        }
        contentResolver.registerContentObserver(
            android.provider.CalendarContract.CONTENT_URI, true, observer
        )
        agendaObserver = observer
    }

    private fun unregisterAgendaObserver() {
        agendaHandler.removeCallbacks(agendaReload)
        agendaObserver?.let { contentResolver.unregisterContentObserver(it) }
        agendaObserver = null
    }

    private fun maybeRequestCalendarPermission() {
        if (!prefs.agendaEnabled || prefs.calendarPermissionAsked) return
        if (CalendarFeed.hasPermission(this)) return
        prefs.calendarPermissionAsked = true
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 2)
    }

    // ------------------------------------------------------ new-app spotlight

    // A freshly installed app shines on one edge for a configurable while; several
    // new apps rotate through the same spot.
    private val spotHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var spotIndex = 0
    private var spotPulse: android.animation.ObjectAnimator? = null
    private val spotRunnable = object : Runnable {
        override fun run() {
            showNextSpotApp()
            spotHandler.postDelayed(this, SPOT_ROTATE_MS)
        }
    }

    /** Rising soda bubbles around BOTH floating slots — same life for both. */
    private val slotBubbles = object : Runnable {
        override fun run() {
            var alive = false
            for (spot in listOf(binding.newAppSpot, binding.parkSpot)) {
                if (spot.visibility != View.VISIBLE || spot.alpha < 0.5f) continue
                alive = true
                val loc = IntArray(2)
                spot.getLocationInWindow(loc)
                val rootLoc = IntArray(2)
                binding.root.getLocationInWindow(rootLoc)
                binding.swipeSparkle.setColor(accentColor())
                binding.swipeSparkle.bubble(
                    (loc[0] - rootLoc[0]) + spot.width / 2f,
                    (loc[1] - rootLoc[1]) + spot.height * 0.5f,
                )
            }
            if (alive) spotHandler.postDelayed(this, 300L)
        }
    }

    private fun refreshSlotBubbles() {
        spotHandler.removeCallbacks(slotBubbles)
        if (prefs.animations) spotHandler.post(slotBubbles)
    }

    /**
     * Bottom margin placing the floating slots just above the suggestion trio,
     * measured against the ROOT bottom (inset-independent) from the block's live
     * position — keyboard up included, so the slots ride above the IME instead
     * of hiding behind it. A stale snapshot can't stick: the middle area's layout
     * listener re-places the slots whenever the keyboard shifts the trio
     * (that shift used to freeze into the margin when the search closed before
     * the IME insets settled).
     */
    private fun spotBottomMargin(): Int {
        val loc = IntArray(2)
        binding.suggestionsBlock.getLocationInWindow(loc)
        val rootLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        val blockTop = loc[1] - rootLoc[1]
        return if (blockTop > 0) {
            binding.root.height - blockTop + (18 * resources.displayMetrics.density).toInt()
        } else {
            // Pre-layout: roughly above where the trio rests.
            (binding.root.height * 0.24f).toInt()
                .coerceAtLeast((170 * resources.displayMetrics.density).toInt())
        }
    }

    /** Applies the shared floating-slot geometry: bottom-anchored by the trio,
     *  pulled in from the screen border — or, with [pastDrawer], in past the
     *  drawer band on its side so it stays reachable while that drawer is out. */
    private fun placeSlot(spot: View, left: Boolean, pastDrawer: Boolean = false) {
        val lp = spot.layoutParams as android.widget.FrameLayout.LayoutParams
        val gravity = android.view.Gravity.BOTTOM or
            (if (left) android.view.Gravity.START else android.view.Gravity.END)
        val bottom = spotBottomMargin()
        var inset = (22 * resources.displayMetrics.density).toInt()
        if (pastDrawer) inset += drawerForSide(if (left) -1 else 1).layoutParams.width
        // Only touch the params when something moved: assigning them always
        // requests a layout, and this runs from a layout-change listener.
        if (lp.gravity == gravity && lp.bottomMargin == bottom && lp.topMargin == 0 &&
            lp.leftMargin == inset && lp.rightMargin == inset
        ) return
        lp.gravity = gravity
        lp.bottomMargin = bottom
        lp.topMargin = 0
        lp.leftMargin = inset
        lp.rightMargin = inset
        spot.layoutParams = lp
    }

    /** Re-anchors the slots currently shown after the middle area moved (keyboard, agenda). */
    private fun repositionSlots() {
        val left = prefs.newAppSide == "left"
        if (binding.newAppSpot.visibility == View.VISIBLE) placeSlot(binding.newAppSpot, left)
        if (binding.parkSpot.visibility == View.VISIBLE && binding.parkSpot.alpha > 0f) {
            val parkLeft = !left
            val drawerOnSide =
                if (parkLeft) binding.leftDrawer.isVisibleAtAll else binding.rightDrawer.isVisibleAtAll
            placeSlot(binding.parkSpot, parkLeft, pastDrawer = drawerOnSide)
        }
    }

    private fun updateNewAppSpot() {
        spotHandler.removeCallbacks(spotRunnable)
        stopSpotPulse()
        updateParkSpot() // the park slot shares every trigger the spotlight has
        val left = prefs.newAppSide == "left"
        val drawerOnSide =
            if (left) binding.leftDrawer.isVisibleAtAll else binding.rightDrawer.isVisibleAtAll
        val apps = if (prefs.newAppSpotEnabled) {
            prefs.newApps().mapNotNull { repo.byPackage(it) }
        } else {
            emptyList()
        }
        if (apps.isEmpty() || drawerOnSide || binding.results.visibility == View.VISIBLE) {
            binding.newAppSpot.visibility = View.GONE
            refreshSlotBubbles()
            return
        }
        // Down by the suggestion trio: that's where the eyes and the thumb live.
        placeSlot(binding.newAppSpot, left)
        binding.newAppGlow.setImageDrawable(glowDrawable(accentColor(), 42f))
        binding.newAppSpot.visibility = View.VISIBLE
        spotIndex = 0
        spotHandler.post(spotRunnable)
        startSpotPulse()
        refreshSlotBubbles()
    }

    private fun showNextSpotApp() {
        val apps = prefs.newApps().mapNotNull { repo.byPackage(it) }
        if (apps.isEmpty()) {
            binding.newAppSpot.visibility = View.GONE
            spotHandler.removeCallbacks(spotRunnable)
            stopSpotPulse()
            return
        }
        val entry = apps[spotIndex % apps.size]
        spotIndex++
        val bindIcon = { binding.newAppIcon.setImageDrawable(repo.icon(entry)) }
        if (prefs.animations && apps.size > 1 && binding.newAppIcon.drawable != null) {
            coinFlipIcon(binding.newAppIcon, bindIcon)
        } else {
            bindIcon()
        }
        // Launching does NOT dismiss: the spotlight lasts its configured hours
        // ("Hours it stays"), otherwise the first tap made the app vanish.
        binding.newAppSpot.setOnClickListener { launchApp(entry, binding.newAppIcon) }
        binding.newAppSpot.setOnLongClickListener {
            startAppDrag(entry, binding.newAppIcon, fromDrawer = -1)
            true
        }
    }

    /** The "shine": a slow glow breath. Runs only while the spot is on screen. */
    private fun startSpotPulse() {
        if (!prefs.animations) return
        spotPulse = android.animation.ObjectAnimator.ofFloat(
            binding.newAppGlow, View.ALPHA, 0.55f, 1f
        ).apply {
            duration = 1600
            repeatCount = android.animation.ObjectAnimator.INFINITE
            repeatMode = android.animation.ObjectAnimator.REVERSE
            start()
        }
    }

    private fun stopSpotPulse() {
        spotPulse?.cancel()
        spotPulse = null
        binding.newAppGlow.alpha = 1f
    }

    private fun stopNewAppSpot() {
        spotHandler.removeCallbacks(spotRunnable)
        spotHandler.removeCallbacks(slotBubbles)
        stopSpotPulse()
        stopParkPulse()
        parkHandler.removeCallbacks(parkRotate)
    }

    // ------------------------------------------------------------- park slot

    // Drop any app into this slot (opposite side of the spotlight) to pin it for
    // a few hours. Hidden until something is parked or a drag is in flight.
    private val parkHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var parkIndex = 0
    private var dragInFlight = false
    private val parkRotate = object : Runnable {
        override fun run() {
            showNextParked()
            parkHandler.postDelayed(this, SPOT_ROTATE_MS)
        }
    }

    private fun setupPark() {
        binding.parkSpot.setOnDragListener { _, event ->
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> prefs.parkEnabled
                android.view.DragEvent.ACTION_DRAG_ENTERED -> {
                    parkHover(engaged = true)
                    true
                }
                android.view.DragEvent.ACTION_DRAG_EXITED -> {
                    parkHover(engaged = false)
                    true
                }
                android.view.DragEvent.ACTION_DROP -> {
                    // The slot participates in every drag (it must be VISIBLE at
                    // drag start to receive events) but only takes drops it shows.
                    if (binding.parkSpot.alpha < 0.5f) return@setOnDragListener false
                    val payload = event.localState as? WheelDrawer.DragPayload
                        ?: return@setOnDragListener false
                    // The pinned app lifted and set back down: menu, not a re-pin.
                    if (payload.fromPark && dragIsInPlace()) {
                        parkHover(engaged = false)
                        return@setOnDragListener true
                    }
                    haptic(binding.parkSpot)
                    prefs.addParkedApp(payload.componentKey)
                    parkHover(engaged = false)
                    updateParkSpot()
                    popParkedIcon()
                    // The parked app leaves the trio immediately.
                    if (suggestionPool.isNotEmpty()) {
                        suggestionPage = 0
                        applySuggestions(visibleSuggestionPool().take(3), animate = false)
                    }
                    true
                }
                else -> true
            }
        }
    }

    /** Snap feedback while the drag is over the slot itself. */
    private fun parkHover(engaged: Boolean) {
        val scale = if (engaged) 1.25f else 1f
        binding.parkSpot.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
    }

    /** Gentle attraction as the drag approaches: the slot grows toward the finger. */
    private fun parkAttract(x: Float, y: Float) {
        if (binding.parkSpot.visibility != View.VISIBLE || binding.parkSpot.alpha < 0.5f) return
        val loc = IntArray(2)
        binding.parkSpot.getLocationInWindow(loc)
        val rootLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        val cx = (loc[0] - rootLoc[0]) + binding.parkSpot.width / 2f
        val cy = (loc[1] - rootLoc[1]) + binding.parkSpot.height / 2f
        val radius = PARK_ATTRACT_DP * resources.displayMetrics.density
        val d = kotlin.math.hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
        val pull = (1f - d / radius).coerceIn(0f, 1f)
        binding.parkSpot.scaleX = 1f + 0.18f * pull
        binding.parkSpot.scaleY = 1f + 0.18f * pull
        binding.parkGlow.alpha = 0.55f + 0.45f * pull
    }

    private fun updateParkSpot() {
        parkHandler.removeCallbacks(parkRotate)
        // Opposite side of the new-app spotlight.
        val left = prefs.newAppSide != "left"
        val drawerOnSide =
            if (left) binding.leftDrawer.isVisibleAtAll else binding.rightDrawer.isVisibleAtAll
        val parked =
            if (prefs.parkEnabled) prefs.parkedApps().mapNotNull { repo.byComponentKey(it) }
            else emptyList()
        // At rest the slot yields to a drawer on its side and to the results
        // panel; during a drag it stays available whatever is on screen — an app
        // lifted from the results list (all-apps, search) must find it too — and
        // simply moves in past the drawer band. The suggestions block is only
        // INVISIBLE behind the results, so it still anchors the slot's height.
        val show = prefs.parkEnabled && (!drawerOnSide || dragInFlight) &&
            (binding.results.visibility != View.VISIBLE || dragInFlight) &&
            (parked.isNotEmpty() || dragInFlight)
        // Views that are GONE when a drag starts never receive that drag's events,
        // so the slot hides via alpha and stays a live drop target: enabled →
        // VISIBLE (possibly transparent), disabled → truly GONE.
        binding.parkSpot.visibility = if (prefs.parkEnabled) View.VISIBLE else View.GONE
        binding.parkSpot.alpha = if (show) 1f else 0f
        if (!show) {
            binding.parkSpot.setOnClickListener(null)
            binding.parkSpot.setOnLongClickListener(null)
            binding.parkSpot.isClickable = false
            binding.parkSpot.isLongClickable = false
            stopParkPulse()
            refreshSlotBubbles()
            return
        }
        placeSlot(binding.parkSpot, left, pastDrawer = drawerOnSide)
        val accent = accentColor()
        binding.parkGlow.setImageDrawable(glowDrawable(accent, 42f))
        binding.parkGlow.alpha = if (dragInFlight) 1f else 0.55f
        // The dashed ring reads as "drop zone": always while empty, and during a
        // drag even when occupied (the drop will replace or join).
        binding.parkRing.visibility = if (parked.isEmpty() || dragInFlight) {
            binding.parkRing.setImageDrawable(parkRingDrawable(accent))
            View.VISIBLE
        } else {
            View.GONE
        }
        if (parked.isEmpty()) {
            binding.parkIcon.setImageDrawable(null)
            binding.parkSpot.setOnClickListener(null)
            binding.parkSpot.setOnLongClickListener(null)
        } else {
            parkIndex = 0
            showNextParked()
            if (prefs.parkMulti && parked.size > 1) {
                parkHandler.postDelayed(parkRotate, SPOT_ROTATE_MS)
            }
        }
        binding.parkSpot.visibility = View.VISIBLE
        // Same breath as the spotlight — the two slots must feel like siblings.
        if (dragInFlight) stopParkPulse() else startParkPulse()
        refreshSlotBubbles()
    }

    private var parkPulse: android.animation.ObjectAnimator? = null

    private fun startParkPulse() {
        stopParkPulse()
        if (!prefs.animations) return
        parkPulse = android.animation.ObjectAnimator.ofFloat(
            binding.parkGlow, View.ALPHA, 0.55f, 1f
        ).apply {
            duration = 1600
            repeatCount = android.animation.ObjectAnimator.INFINITE
            repeatMode = android.animation.ObjectAnimator.REVERSE
            start()
        }
    }

    private fun stopParkPulse() {
        parkPulse?.cancel()
        parkPulse = null
    }

    /**
     * Coin-flip swap for a single floating-slot icon: turns away on the vertical
     * axis, swaps the drawable at the midpoint, and turns back in — the same
     * motion as the suggestion trio's page flip ([flipSuggestionsTo]), just on
     * one icon instead of three.
     */
    private fun coinFlipIcon(icon: View, bind: () -> Unit) {
        icon.cameraDistance = 9000 * resources.displayMetrics.density
        icon.animate().rotationY(90f).setDuration(130)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                bind()
                icon.rotationY = -90f
                icon.animate().rotationY(0f).setDuration(190)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }.start()
    }

    /**
     * Which floating slot a touch-down at ([x], [y]) can turn by swiping: only a
     * slot that is really showing and holds more than one app — a single-app slot
     * keeps its plain tap / long-press handling, untouched.
     */
    private fun slotUnder(x: Float, y: Float): Int = when {
        dragInFlight -> SLOT_NONE
        downInView(binding.newAppSpot, x, y) &&
            prefs.newApps().count { repo.byPackage(it) != null } > 1 -> SLOT_NEW_APP
        binding.parkSpot.alpha >= 0.5f && downInView(binding.parkSpot, x, y) &&
            prefs.parkedApps().count { repo.byComponentKey(it) != null } > 1 -> SLOT_PARK
        else -> SLOT_NONE
    }

    /**
     * The swipe on a slot: shows its next (or previous) app now instead of waiting
     * for the timer, and restarts that timer so the chosen app gets a full stay.
     * The index fields point at the app that comes NEXT, hence the −2 to go back.
     */
    private fun turnSlot(slot: Int, forward: Boolean) {
        if (slot == SLOT_NEW_APP) {
            val n = prefs.newApps().count { repo.byPackage(it) != null }
            if (n < 2) return
            haptic(binding.newAppSpot)
            if (!forward) spotIndex = Math.floorMod(spotIndex - 2, n)
            spotHandler.removeCallbacks(spotRunnable)
            showNextSpotApp()
            spotHandler.postDelayed(spotRunnable, SPOT_ROTATE_MS)
        } else if (slot == SLOT_PARK) {
            val n = prefs.parkedApps().count { repo.byComponentKey(it) != null }
            if (n < 2) return
            haptic(binding.parkSpot)
            if (!forward) parkIndex = Math.floorMod(parkIndex - 2, n)
            parkHandler.removeCallbacks(parkRotate)
            showNextParked()
            if (prefs.parkMulti) parkHandler.postDelayed(parkRotate, SPOT_ROTATE_MS)
        }
    }

    private fun showNextParked() {
        val parked = prefs.parkedApps().mapNotNull { repo.byComponentKey(it) }
        if (parked.isEmpty()) {
            updateParkSpot()
            return
        }
        val entry = parked[parkIndex % parked.size]
        parkIndex++
        val bindIcon = { binding.parkIcon.setImageDrawable(repo.icon(entry)) }
        if (prefs.animations && parked.size > 1 && binding.parkIcon.drawable != null) {
            coinFlipIcon(binding.parkIcon, bindIcon)
        } else {
            bindIcon()
        }
        binding.parkSpot.setOnClickListener { launchApp(entry, binding.parkIcon) }
        binding.parkSpot.setOnLongClickListener {
            startAppDrag(entry, binding.parkIcon, fromDrawer = -1, fromPark = true)
            true
        }
    }

    /** Landing pop when a drop settles into the slot. */
    private fun popParkedIcon() {
        if (!prefs.animations) return
        binding.parkIcon.scaleX = 0.3f
        binding.parkIcon.scaleY = 0.3f
        binding.parkIcon.animate().scaleX(1f).scaleY(1f)
            .setDuration(280)
            .setInterpolator(android.view.animation.OvershootInterpolator())
            .start()
    }

    /** Dashed accent circle marking the drop zone. */
    private fun parkRingDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        val density = resources.displayMetrics.density
        setStroke(
            (1.5f * density).toInt().coerceAtLeast(2),
            ColorUtils.setAlphaComponent(color, 0xAA),
            6 * density, 5 * density,
        )
    }

    // ----------------------------------------------------------- appearance

    private fun applyAppearance() {
        binding.scrim.alpha = prefs.dim / 100f
        val visible = if (prefs.showClock) View.VISIBLE else View.GONE
        binding.clock.visibility = visible
        binding.date.visibility = visible
        applyClockCompaction()

        val accent = accentColor()
        binding.mainGlow.setImageDrawable(glowDrawable(accent, 60f))
        binding.updatePill.setTextColor(accent)
        binding.starterPill.setTextColor(accent)
        updateModeUi()
    }

    /** Accent radial glow used behind the main suggestion and the new-app spotlight. */
    private fun glowDrawable(color: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, radiusDp, resources.displayMetrics
            )
            colors = intArrayOf(
                ColorUtils.setAlphaComponent(color, 0x5E),
                ColorUtils.setAlphaComponent(color, 0x00),
            )
        }

    private fun accentColor(): Int = getColor(prefs.accentColorRes)

    // -------------------------------------------------------------- helpers

    private fun focusSearch(show: Boolean) {
        binding.searchInput.requestFocus()
        if (show) {
            binding.searchInput.post {
                val imm = getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        binding.searchInput.clearFocus()
    }

    private fun haptic(view: View) {
        if (prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun maybeRequestBluetoothPermission() {
        if (Build.VERSION.SDK_INT < 31) return
        if (!prefs.predictions || !prefs.btSignal || prefs.btPermissionAsked) return
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        prefs.btPermissionAsked = true
        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
    }

    private fun hasFineLocation(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Something the user turned on needs the joined Wi-Fi's name. */
    private fun wantsWifiName(): Boolean = prefs.ssidSignal &&
        ((prefs.showStatusLine && StatusLine.WIFI_NAME in prefs.statusTokens) || prefs.predictions)

    /**
     * Reading the Wi-Fi name needs precise location, which until now was only
     * requested when the place-signal switch was flipped ON — and that switch
     * defaults to on, so most installs never saw the dialog. Asked once here.
     */
    private fun maybeRequestWifiNamePermission() {
        if (prefs.wifiNamePermissionAsked || !wantsWifiName() || hasFineLocation()) return
        prefs.wifiNamePermissionAsked = true
        requestWifiNamePermission()
    }

    private fun requestWifiNamePermission() {
        Toast.makeText(this, R.string.ssid_needs_location, Toast.LENGTH_LONG).show()
        // FINE and COARSE together: Android 12+ silently drops a request for FINE alone.
        requestPermissions(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
            3,
        )
    }

    /** Wi-Fi token tapped: ask for the missing permission if the name is wanted, else Wi-Fi settings. */
    private fun onWifiTokenTapped() {
        if (StatusLine.WIFI_NAME in prefs.statusTokens && prefs.ssidSignal && !hasFineLocation() &&
            (!prefs.wifiNamePermissionAsked ||
                shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION))
        ) {
            prefs.wifiNamePermissionAsked = true
            requestWifiNamePermission()
        } else {
            openSettingsAction(Settings.ACTION_WIFI_SETTINGS)
        }
    }

    private companion object {
        const val SUGGESTION_POOL_SIZE = 12
        const val SPOT_ROTATE_MS = 4500L
        /** Clock digits, and their size while the keyboard compacts the line. */
        const val CLOCK_SP = 64f
        const val CLOCK_SP_COMPACT = 44f
        /** Gesture hint width at rest (keyboard down); tighter beside the trio. */
        const val HINT_MAX_WIDTH_DP = 150
        // Max live lean of the trio while the finger drags; the release animation
        // finishes the coin turn from there to 90°.
        const val LIVE_FLIP_DEG = 55f
        // Swipe distance (dp) on the now-playing row that skips a track.
        const val MUSIC_SKIP_PX = 48
        // Radius (dp) inside which a drag makes the park slot lean toward the finger.
        const val PARK_ATTRACT_DP = 120
        const val GOOGLE_APP_PKG = "com.google.android.googlequicksearchbox"
        const val GEMINI_PKG = "com.google.android.apps.bard"
        const val SLOT_NONE = 0
        const val SLOT_NEW_APP = 1
        const val SLOT_PARK = 2
        const val SLOT_SWIPE_DP = 22       // travel on a floating slot that turns it
        const val DRAWN_LONE_STROKE_DP = 90 // drawn-only mode: a one-stroke shape needs a real swipe's travel
        const val DRAG_MENU_DP = 18        // lift travel below this = long-press → menu
        const val DRAG_EDGE_OPEN_DP = 48   // finger this close to an edge opens its drawer
        const val REMOVE_ZONE_DP = 120     // top/bottom depth where a drop removes
        const val REMOVE_REACH_DP = 260    // the bands start surfacing from this far
        // A launch this soon after cycling the trio counts as "the trio was wrong".
        const val TRIO_MISS_WINDOW_MS = 15_000L
    }
}
