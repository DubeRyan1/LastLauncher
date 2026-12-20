# Project status — read this first in a new conversation

This file exists so a new conversation about LastLauncher can pick up with full
context instead of re-discovering it. **Read this, then `CLAUDE.md`** (project
rules, architecture map, environment setup, release recipe — the operating
manual) before doing anything else. This file is the *history and current
state*; `CLAUDE.md` is the *rules*; `README.md` is the *user-facing feature
list*; `docs/BRAIN_IDEAS.md` is the *prediction-engine roadmap*.

**Keep this file current.** After any significant piece of work (a shipped
feature, a fixed bug, an infra change), add or update a bullet here before
ending the conversation — that's the whole point of the file.

## What this is

A one-page Android launcher (single Kotlin module, no third-party runtime
deps) that predicts the user's next app from on-device usage patterns and
puts three guesses under the thumb. Built conversationally over ~3 months
(first commit 2026-07-11), currently at **v1.33.1**. Owner tests
on a **Pixel 8 Pro, English system language** — no emulator/device available
in the dev environment, so verification is always compile + unit tests +
lint + reasoning, with real-device confirmation coming back from the owner
in a later message.

## Timeline (condensed — see `git log` for full detail)

- **v1.0–v1.9**: core launcher shipped — the wheel wobble/drag home screen,
  suggestion trio, command bar with modes (Smart/Apps/Settings/Ask), edge
  gesture drawers, weather chip, notification badges/ticker, status line,
  now-playing media controls, double-tap-to-lock. Along the way: alarm-time
  reconciliation work (see "Open threads" below), haptics pass, drawer
  gesture pass-through fixes.
- **v1.10**: agenda stream (calendar events on the home screen) shipped as a
  new feature — compact centered block, gesture-summon mode, scroll rail,
  tap-to-unfold. Several follow-up polish/bugfix releases (1.10.1–1.10.6).
- **v1.11–v1.12**: now-playing row (media session transport controls) shipped
  and polished. Floating slots (new-app spotlight + drop-to-pin park slot)
  redesigned as visual siblings with shared geometry/glow/bubbles. Context
  senses added (Bluetooth/headset/charger/Wi-Fi/motion triggers).
- **v1.12–v1.13**: prediction engine reworked — corrections (swipe-away +
  launch-something-else feedback) became real persisted memory instead of a
  temporary patch; per-network Wi-Fi place signal (salted-hash SSID); a full
  "brain export" feature to dump the engine's whole world as shareable JSON
  for offline analysis.
- **v1.13→v1.14 (2026-08-07)**: the owner's real 27-day usage export was used
  to **backtest the entire roadmap** (`docs/BRAIN_IDEAS.md` "researched &
  critiqued prediction-engine ideas" → "backtest verdicts from the owner's
  real export"). This re-priced several planned Tier-2 ideas as flat-or-
  negative on real data and reordered priorities. **Tier 0 shipped in
  v1.14.0**: `predict/ScoreMath.kt` (single shared scoring formula used by
  both the live engine and any replay), `predict/Backtester.kt` (walk-forward
  replay + LRU/MFU baselines, auto-runs and shows in Insights),
  `predict/Calibration.kt` (trio-hit-rate EMA + reliability bins), and
  `tools/backtest_brain.py` (standalone Python analysis script for a fresh
  export). See `docs/BRAIN_IDEAS.md`'s "BACKTEST VERDICTS" section for the
  actual measured results — don't re-derive them from first principles.
- **v1.15.0 (2026-09-07)**: drag & drop overhauled into one consistent model
  everywhere (suggestions trio, search results, spotlight, pin slot, drawer
  items): long-press lifts the app into a system drag; releasing near the
  lift point opens the app menu instead. New: remove-by-dragging (drag a
  drawer/pinned app to the top or bottom of the screen to take it out/unpin
  it), edges auto-open their drawer when a dragged app nears them, the pin
  slot stays reachable during a drag even with a drawer open on its side.
  Fixed a real bug found along the way: the command bar (an `EditText`)
  would have swallowed a dropped app as typed text.
- **v1.16.0 (2026-09-08)**: pure toolchain modernization, no app behavior
  change. The dev machine's only usable JDKs had rotted (PATH `java` was a
  32-bit Java 8; JetBrains runtimes were Java 25). Downloaded and wired
  **Temurin 25 LTS** as the default JDK (user-scope `JAVA_HOME` + PATH, no
  per-command export needed in a fresh shell), which forced upgrading
  **Gradle 8.7→9.5.1, AGP 8.5.2→8.13.2, Kotlin 1.9.24→2.2.21** (both upper
  bounds are deliberate — see `CLAUDE.md`'s Environment section for why).
  Verified the release APK's signing certificate is byte-identical to
  v1.15.0's before publishing, since auto-update depends on that. Full
  rationale and gotchas are in the `build-jdk-location` memory and in
  `CLAUDE.md`.
- **v1.16.1 (2026-09-09)**: fixed the agenda stream only showing the owner's
  main calendar. `CalendarFeed.query()` was hard-filtering on the provider's
  `Instances.VISIBLE` column on top of our own `agendaExcludedCalendars`
  picker (Settings → Agenda → Calendars); some account types sync
  secondary/imported calendars' events without ever setting that flag, so
  they never reached the stream even with nothing excluded in our settings.
  The picker (already present since the agenda feature's original commit,
  lists every calendar on the device with per-calendar checkboxes) is now
  the sole source of truth for what shows, default unchanged (empty
  exclusion = show every calendar).
- **v1.17.0 (2026-09-09)**: two-finger swipe down now opens quick settings
  (falls back to the notification shade if the accessibility service can't
  reach it directly) — the vertical swipe branch in `handleSwipe()` used to
  ignore finger count entirely, so one and two fingers both just opened the
  shade. Also replaced the plain cross-fade the park (pinned-app) slot and
  new-app spotlight used when rotating between several apps with the same
  coin-flip turn (`rotationY`) the suggestion trio already uses, via a new
  shared `coinFlipIcon()` helper — reviewed the rotation logic itself while
  investigating an owner report that it "didn't work" and found it
  structurally sound (same pattern as the park slot); the much more visible
  flip should make actual rotation obvious, but this is unconfirmed on-device
  — revisit if the owner still sees it stuck on one app.
- **v1.18.0 (2026-09-10)**: fixed a real gap the owner spotted — a same-day
  birthday/holiday (all-day event) could sit unhighlighted while a later
  timed event that day took the agenda's single "next" arrow, easy to miss.
  `Agenda.rows()` (`nextEvent = live.firstOrNull { !it.allDay } ?: live.first()`)
  always favored the first timed event. Presented three fix options and the
  owner asked for all three as a user-facing choice with a strong default,
  so it shipped as `Agenda.AllDayHighlight` (BOTH / DISTINCT / SMART) behind
  Settings → Agenda → "Highlight today's all-day events", default **BOTH**
  (today's all-day event(s) and the next timed event both get the
  arrow/accent). DISTINCT gives all-day its own `●` marker independent of
  the timed "next" arrow; SMART keeps one highlight but lets all-day win it
  when the next timed event is 3+ hours off. All pure logic in `Agenda.kt`,
  5 new unit tests.
- **v1.19.0 (2026-09-11)**: settings export/import, for moving to a new phone.
  New `backup/ConfigBackup.kt` (pure, unit-tested — `PORTABLE_KEYS` allowlist +
  `buildPayload`/`resolveImport`) and `backup/ConfigBackupIO.kt` (the Android
  side: JSON file in the cache dir, shared via the same FileProvider as the
  brain export; read back via `ActivityResultContracts.OpenDocument()`).
  Settings → General → *Export/Import settings*. Deliberately an **allowlist**
  of portable keys, not a denylist, so a forgotten future setting silently
  isn't exported rather than leaking device-local state — excludes caches,
  "have we asked" permission flags, the Wi-Fi hashing salt, timestamps, and
  the prediction engine's own signals (that has its own separate export
  already). The one setting stored as a device-local id — calendar exclusions,
  a `CalendarContract` row id — travels as display names and gets re-matched
  against the destination device's calendars on import; unmatched ones are
  reported to the owner, not silently dropped. No Google Drive SDK or any new
  dependency: export uses the normal Android share sheet (Drive already
  appears there as a target, like any file-sharing app), import uses the
  system document picker (browses into Drive/Downloads/etc. the same way).
  Schema-versioned (`"schema": 1` in the file) but no migration machinery
  built yet — nothing has needed one; the flat allowlisted-key-map shape is
  naturally forward/backward compatible for additions on its own.
- **v1.20.0 (2026-09-11)**: PWAs installable with LastLauncher as home. Owner's
  test: Chrome offered "Install app" for https://purgator.github.io/Momen2m/
  only while Microsoft Launcher was default; switching back, the installed
  WebAPK launched and even hit the new-app spotlight. Root cause: Chrome gates
  the install/add-to-home menu on `ShortcutManager.isRequestPinShortcutSupported()`,
  which Android answers by looking for an activity handling
  `android.content.pm.action.CONFIRM_PIN_SHORTCUT` in the default launcher's
  package — we had none. New `apps/PinShortcutActivity` (translucent, toasts
  "we don't keep shortcuts", finishes without `accept()`): its presence flips
  the gate; installable PWAs become WebAPKs = real packages, caught by the
  existing catalog + spotlight. Deliberately no pinned-shortcut rendering
  (owner: "no need to pin it"). Also fixed the spotlight tap-dismiss (see
  Open threads). **Unverified on-device**: owner to re-test "Install app" on
  a fresh site with LastLauncher as default.
- **v1.21.0 (2026-09-28)**: keyboard-up layout fixed. Owner's screenshots
  (keyboard_always + agenda + music row): the trio overflowed up into the
  music row, the gesture hints (screen-centered) sat on the trio labels, and
  a 6-row search result list painted past its panel over the status line.
  Three root causes, three fixes: (1) `ui/HomeColumn` — the content column
  now lets the agenda yield height to the trio inside one measure pass (min
  2 lines; `AgendaView.heightBudget`); (2) `placeHints` re-anchors the hints
  to the trio's icon line while the IME is up, width-capped to the free
  margin, and `repositionSlots` (middle-area layout listener) keeps the
  floating slots above the trio — which also means they now show above the
  keyboard instead of hiding behind it (spotBottomMargin used a fixed 24 %
  fallback whenever the IME was up); (3) `results.clipToOutline = true` —
  the column/middle run clipChildren=false for the trio glow, so the
  RecyclerView's render node never clipped to its own bounds. Plus the
  owner's space ask: the clock line compacts while typing (64 → 44 sp,
  weather chip beside it 32 → 22 sp; setting `clock_compact_keyboard`,
  default on, backed up). **Unverified on-device**: the whole thing is
  layout math — owner to confirm on the Pixel with keyboard_always + agenda.
- **v1.22.0 (2026-10-12)**: multi-day events on every day they cover. Owner:
  "an event during several days is displayed only the first day." Cause:
  `Agenda.rows` treated an instance as one row on `dayStart(begin)`, and an
  all-day instance as ended after its first day (`eventEnd` = begin's day
  end), so a 5-day all-day trip vanished from day 2 on. Now each instance is
  split into per-day segments (pure logic, 5 new tests): past days dropped,
  continuation days cut at `agenda_days` (first day never), continuation
  sorts first among the day's timed events, today's slice of an all-day span
  counts as a "today all-day" for highlighting, only the slice containing now
  is `ongoing`. Rows carry `dayIndex/dayCount`; the instance stays untouched
  (view intents). AgendaView: "day 2/5" for all-day spans, "⋯" / "→10:00"
  for a timed event's later days, fold key includes the day. Safety cap of
  62 days per span. **Unverified on-device**: rendering of the new time
  column, and that Google Calendar's "+1 day" all-day end convention matches
  (the provider stores end as the UTC midnight after the last day — the
  code assumes that; if a trip shows one day too many, that assumption is off).

- **v1.23.0 (2026-10-14)**: prediction-engine research + data collection. The
  owner asked for "once-a-day apps shouldn't be re-proposed after their launch"
  (gym app after leaving home Wi-Fi) and "help rare apps without triggers"
  (NewPipe before bed). Backtested on a fresh 86-day export — verdicts are in
  `docs/BRAIN_IDEAS.md` ("2026-10-14 ANALYSIS"): a generic launched-today damp
  is clearly negative; a once-a-day class damp (repeat-within-12h ≤ 0.2, ×0.25
  for 12 h) is metric-neutral and only ever removes the gym app; NewPipe is the
  3rd most launched app at 0–2 h but ranks 10–13 because the hour term is weak,
  and strengthening it globally costs 2.5 pp; a pages-only hour re-rank gets it
  to rank 4 for free. **Neither A (satiation) nor B (pages re-rank) is shipped
  yet — owner was still deciding.** Shipped: `predict/AmbientState` — every
  launch/miss row now carries a state snapshot (DND filter, charging, minutes to
  next alarm, Wi-Fi, BT audio), DB schema 3 (`state` column), export schema 2
  (`state` object per row), Insights shows the live state + stamped-row count,
  `tools/backtest_brain.py` prints per-state app lifts. Purpose: decide in a few
  weeks whether a bedtime/wind-down *state* predicts the "last app of the day".
  Scoring does not read it. **Unverified on-device**: the ALTER TABLE upgrade
  path and that `getCurrentInterruptionFilter` reports the Pixel's bedtime mode
  (if Bedtime mode doesn't enable DND, `dnd` stays 1 and the alarm/charging keys
  carry the signal instead).

- **v1.24.0 (2026-10-14)**: the two engine changes from the same analysis,
  owner's go after the explanation. **A — once-a-day satiation**
  (`predict/Satiation.kt`): per app, the share of launches followed by the
  same app 45 min–12 h later (rebounds inside the 45-min crush keep the launch
  open; < 5 s reinforcement rows skipped); ≤ 0.2 over ≥ 10 settled launches →
  score × 0.25 between the end of the crush and 12 h after the last launch,
  history-derived score only. On the export it changes 3 of 4289 trios (all
  the gym app, never the launched one) — a perceived-relevance fix, not a
  hit-rate win. **B — swipe-page re-rank**: ranks 1–3 unchanged, ranks 4–12
  sorted by score × hour concentration (share of decayed launches within ±1 h
  vs uniform, α = 2, cap 3, ≥ 3 launches), computed before the 12-cut. NewPipe
  median rank 13 → 4 at night; hit@3 untouched, hit@12 +0.2 pp. Both mirrored
  in `Backtester` (satiation learns from the whole log there vs the engine's
  60-day scan — noted in its KDoc). Insights: "once a day, opened 3h12 ago:
  X" lines in the context block, `⌚×1.8` marks in the ranking + a note.
  9 new unit tests. **Unverified on-device**: that the gym app really leaves
  the trio on the second outing (the replay says ×0.25 is enough against the
  Wi-Fi trigger bonus), and the night-time first-swipe content.
- **v1.24.1 (2026-10-23)**: pin slot missing during a drag from the
  results list. Owner's screenshot: long-press an app in all-apps/search →
  no drop circle. `updateParkSpot` hid the slot whenever the results panel
  was visible, and the drag-started refresh goes through the same gate, so
  only trio/spotlight/drawer lifts ever revealed it. Now a drag in flight
  overrides the results gate (as it already did the drawer-on-side gate);
  at rest the slot still yields to results. Geometry needed no change: the
  suggestions block sits INVISIBLE behind the results, so `spotBottomMargin`
  still anchors the slot above the trio's line, keyboard up or not.
- **v1.24.2 (2026-10-26)**: a drag out of the results list reveals the
  home screen. Owner on v1.24.1: the slot appeared, but over the list, with
  the keyboard up — "lacks elegance". Now `revealHomeForDrag` (from
  trackDrag) fades the list out once the finger has travelled past the
  long-press threshold and calls `showHomeContent` (the results→home half of
  `resetToHome`, split out; drawers are left alone so an auto-opened one
  doesn't snap shut): keyboard down, trio/slots/agenda back. A set-down
  before travel still opens the menu over the list. A refused drop after a
  reveal dissolves at the drop point (`dissolveGhost`) — the source row is
  gone, so the fly-back had nowhere to go — and the lifted row is undimmed
  at reveal time so a recycled row can't resurface dimmed. Unverified
  on-device: the IME hide mid-drag re-layouting under a live system drag.

- **v1.25.0 (2026-10-26)**: brain size cap + flat refresh cost, owner's
  "the brain keeps growing" concern. Diagnosis: rows were already capped
  (5000 launches / 1500 misses) but the SQLite *file* only ever grew (deleted
  pages are never returned without VACUUM; the schema-3 `state` column fattened
  every row), the every-200-inserts prune never ran at startup, and every
  suggestion refresh re-read up to 5000 rows from disk. Shipped, all
  score-neutral by construction (the engine never read past 60 days):
  time-based prune at the 60-day horizon (`UsageDb.RETENTION_DAYS`, count caps
  kept as belts) + housekeeping once per process on first DB open; `VACUUM`
  when the free list holds ≥ 64 pages (`compactIfFragmented`); an in-memory
  row cache on the predict executor (loaded once, appended on insert, expired
  from the front, dropped by prune/sweep/clear) so a refresh never touches
  disk after the first scan; a scoring projection without the `state` column;
  uninstall hygiene (roadmap 1.7, rows only — boosts/favorites untouched):
  `ACTION_PACKAGE_FULLY_REMOVED` → `forgetPackage`, plus a sweep during
  housekeeping that skips itself when > 10 packages read as absent (a
  PackageManager hiccup must never empty the log). Insights "Your data" gained
  a "last scan: N rows in X ms (disk read Y ms, Z free pages)" line so the
  owner can confirm the refresh cost stays flat. **Unverified on-device**: the
  VACUUM running cleanly on the owner's file, and the sweep finding nothing to
  delete on a healthy catalog (watch logcat `PredictionEngine: Housekeeping`).

- **v1.26.0 (2026-10-26)**: six more status-line fields, owner's "more
  options" ask (picked from an eight-candidate list; week/day-of-year and
  unread-notification count were declined). All read on resume + the minute
  tick, nothing polled, no sensors: **Wi-Fi name** (`wifi:Home`, suffixes the
  network token — or stands alone when network is off; needs the existing
  SSID sense + precise location, shares `ContextSignals.currentSsid`),
  **Bluetooth audio** (`bt`, `AmbientState.btAudioState` extracted for it),
  **ringer / DND** (`vib` / `mute` / `dnd`, silent when normal; DND wins; the
  ringer-mode and interruption-filter broadcasts refresh it between ticks),
  **next event countdown** (`▸ 1h20 Dentist`, title cut at 14 chars, from the
  agenda's cached events via the same pure `Agenda.rows` pass — all-day
  events have no countdown and are skipped), **free RAM** (`⌁ 2.1G`) and
  **uptime** (`up 3d4h`). `StatusLine.formatDuration` is the shared compact
  duration (two units max). Tap actions: Wi-Fi / Bluetooth / sound /
  device-info settings, the calendar app for the event. **Unverified
  on-device**: the SSID read on Android 14+ through `transportInfo`, and
  whether `ACTION_DEVICE_INFO_SETTINGS` lands somewhere useful on the Pixel.

- **v1.27.0 (2026-10-26)**: four brain fields for the status line, owner's
  follow-up to v1.26.0 ("not only phone state"). Same refresh path (resume +
  minute tick), never `snapshot()` (it scores + backtests): **hit rate**
  (`◎ 71%`, `Calibration.parse(prefs.calibration).globalEma`, hidden until a
  launch has been graded), **memory** (`⌘ 4.8k·58d`, `COUNT(*)` + `MIN(ts)`
  through `PredictionEngine.memoryStats` on the predict executor, posting to
  main like `launchesToday`), **context** (`⚡ bt` / `chg` / `wifi` / `jack`
  / `moving`…, `ContextSignals.activeEvent`, nothing outside the 5-minute
  window; a hashed Wi-Fi place reads as plain `wifi`), **satiated** (`☾ 2`,
  the count cached by the last suggestion scan — `PredictionEngine.
  satiatedCount`, no rescan). Top-confidence bucket skipped as redundant
  with the trio. Brain tokens (`StatusLine.BRAIN_TOKENS`) tap into Insights.
  **Unverified on-device**: nothing beyond the usual — all reads are
  existing, exercised paths.

- **v1.28.0 (2026-11-21)**: three owner asks. **(1) "Is the Wi-Fi SSID really a
  criterion, and Bluetooth?"** — audit: the SSID is one, but only as a
  *just-joined* trigger (`wifi:<hash>`, 5-minute window, exact-token match in
  `ScoreMath.rowScore`); "which network am I on right now" is not scored
  (AmbientState's `wifi` is on/off and unscored). Two real holes found and
  fixed: the system hides the SSID from a non-foreground app, so joins seen
  with the screen off — most of them — were logged as generic `wifi_joined`
  (now `ContextSignals.refineWifiJoin` upgrades the pending join from the
  engine's executor once the home screen shows); and `currentSsid` without
  callback caps used the synchronous `getNetworkCapabilities()`, which always
  redacts the name on 12+ — so v1.26.0's status-line Wi-Fi name likely never
  showed (now `WifiManager.connectionInfo`). **Bluetooth is NOT per-device**:
  one `bt_connected` token for any device (car, headphones, a watch
  reconnecting). Left as is — owner to decide (see Open threads). **(2)** Swipe
  a floating slot holding several apps to turn it now (`turnSlot`, dispatch-
  level claim tested before the suggestion band). **(3)** "Ask the assistant"
  with typed text did nothing useful: `ACTION_ASSIST` + query extra starts
  fine and ignores the text, so the fallbacks never ran. Now the text is
  shared (ACTION_SEND text/plain) to the assistant app (Gemini first when the
  assistant is the Google app), then ACTION_WEB_SEARCH; no-text path uses
  `showAssist()`. **Unverified on-device**: all three — that Gemini takes the
  shared text as a prompt (and whether it submits it or only prefills), that
  `Settings.Secure "assistant"` is readable on the Pixel, that the status
  line now shows the network name, and the slot swipe's feel.

- **v1.29.0 (2026-11-21)**: owner's follow-up — "yes, per device; join/leave
  already works well, I just want it better; I don't see the Wi-Fi name".
  **Per-device Bluetooth**: ACL connect records `bt:<salted hash of the
  address>` (same salt as Wi-Fi). **No learning lost, by construction**:
  `ScoreMath.triggerMatches` lets a generic token match its family's specific
  ones in both directions, so legacy `bt_connected` / `wifi_joined` rows keep
  full weight until they age out; only two different specific tokens miss.
  This also repairs a regression v1.28.0 introduced for a day: upgrading the
  active join to `wifi:<hash>` had stopped it matching the (many) generic
  `wifi_joined` rows. **Wi-Fi name not showing**, two causes: the manifest
  never declared `ACCESS_WIFI_STATE`, so v1.28.0's `WifiManager` read threw
  and returned null; and precise location was only ever requested when the
  place switch was flipped ON (it defaults to on → never asked), with a
  FINE-only request that Android 12+ drops silently. Now requested FINE +
  COARSE, once from the home screen when the place signal or the Wi-Fi-name
  field wants it (one permission dialog per resume), and again by tapping the
  status line's network token. **Unverified on-device**: that the name now
  shows once precise location is granted (location services must be ON too),
  and that `bt:` tokens appear in Insights' "trigger" line on a connect.

- **Icon packs (unreleased, branch `cursor/icon-packs-2496`)**: Settings → Appearance
  picks an installed ADW/Nova/GO-style pack. `AppFilter` parses `appfilter.xml`
  (unit-tested). `AppRepository` owns the loaded pack and the icon cache, so every
  `repo.icon()` caller (trio, drawers, search, slots, pickers) updates together.
  Unmapped apps keep the system icon, composed with iconback/mask/upon when the
  pack ships them. Calendar prefixes refresh on `DATE_CHANGED`. The chosen package
  is backed up. Verified on an API 34 emulator with a local test pack: Settings
  used the mapped icon, Calendar used the day-20 drawable, other apps used the
  composed icon, Appearance listed the pack, and choosing System icons restored
  the stock trio. Not yet tried on the Pixel.

## Current state (as of v1.33.1)

- **Toolchain**: JDK 25 (Temurin, `C:/dev/tools/jdk-25`, user `JAVA_HOME`) /
  Gradle 9.5.1 / AGP 8.13.2 / Kotlin 2.2.21. App still targets Java 17
  bytecode. Do not bump Gradle past 9.5.x or Kotlin past 2.2.x without also
  moving AGP — see `CLAUDE.md` for exactly why both ceilings exist.
- **APK size**: 1,638,590 bytes at v1.33.1 (was 2,072,004 at v1.33.0), back
  under the 2 MB ceiling (rule #1 in `CLAUDE.md`: no third-party runtime deps,
  by design). The 21 % came from packaging only (`app/build.gradle.kts`, "APK
  diet" comment): `localeFilters` en + fr dropped the ~80 other translations
  AndroidX/Material ship for their own strings (resources.arsc 931 → 527 KB),
  plus Kotlin builtins / inspector stamps / the Play dependency block.
  classes.dex and the R8 mapping are byte-identical to v1.33.0, same resource
  files, same densities, same signing certificate. **A third app language must
  be added to `localeFilters` too.** What is left is ~740 KB of dex (mostly
  Material + AppCompat) and the arsc; going further means dropping or replacing
  a library — a real change, not a packaging one.
- **Prediction engine**: Tier 0 of the roadmap is shipped and self-grading in
  Settings → Insights (live hit-rate + backtest scoreboard vs. frequency/
  recency baselines). Tier 2 priorities were re-ordered based on real-data
  backtest results, not guesses — read `docs/BRAIN_IDEAS.md` before changing
  any scoring weight. Since v1.23.0 rows carry an ambient-state snapshot that
  scoring ignores (collect-first; judge the bedtime-state question on a fresh
  export after a few weeks). v1.24.0 added once-a-day satiation and the
  hour-concentration swipe-page order — both metric-neutral by design.
  v1.25.0 bounded the log for real (60-day retention + VACUUM) and made the
  refresh disk-free after the first scan (row cache); if a future feature
  must read older rows than 60 days, raise `UsageDb.RETENTION_DAYS` first.
- **Drag & drop**: fully unified across every draggable surface as of
  v1.15.0; the interaction contract is documented in detail in `CLAUDE.md`'s
  "Interaction contracts" section (search "Drag & drop, one model
  everywhere").

## Open threads (unresolved, not yet closed out)

- **Alarm display saga**: the status-line "next alarm" field has shown the
  wrong hour on the owner's Pixel three times across different fixes
  (pre-1.9.3 naive trust in the system string; v1.9.3 reconciliation logic;
  still reported 1h early afterward). v1.9.4 added a raw-diagnostics block
  to Settings → Insights (timezone, raw trigger time, the *owning package*
  of the alarm, the system's formatted string, and what we finally show).
  **Next step, still pending**: get the owner to open that Insights block and
  report what it says — the owning package is the key fact: if it isn't the
  stock clock app, another app (sleep tracker, bedtime schedule, wearable
  companion) owns the alarm slot and we need to filter or pick differently.
  This has not been followed up on since v1.9.4 shipped.
- **Place/device as a state, not an event** (from the 2026-11-21 audit): the
  network you are ON and the device that IS connected are not scored — only
  the 5 minutes after a join/connect are. Needs a backtest first
  (`docs/BRAIN_IDEAS.md`); the brain export does not carry the hashed
  network/device in its state snapshot yet, so collecting it is step one.
  Also noticed: the `bt_signal` switch only gates the permission prompt —
  `ContextSignals` records Bluetooth events whatever its value.
- **New-app spotlight "vanishing" — resolved in v1.20.0.** The v1.17.0
  rotation investigation was chasing the wrong thing: the owner's "apps
  disappear from the spotlight quickly" was the tap handler calling
  `prefs.removeNewApp()` — launching from the spot dismissed it, contradicting
  the "Hours it stays" setting. Removed; the spotlight now only expires by
  time. If rotation still looks off after this, re-open the v1.17.0 note.

- **Never-suggested apps (1.30.0):** per-app
  "Never suggest" in the long-press menu + Settings → Suggestions list
  (`Prefs.noTrioApps`, backed up). Filtered in `MainActivity.visibleSuggestionPool`
  only — the engine still learns from the app, search/lists are untouched, and it
  also keeps the app out of the now-playing front slot. Not device-tested.

- **What's new popup (1.31.0, modelled on Upupup):** `update/ReleaseNotes.kt` +
  per-release arrays in `release_notes.xml` (EN/FR). Shown once in
  `MainActivity.onResume` (skipped on a resume that raised a permission request)
  after an update, listing every unseen version; fresh installs see nothing;
  baseline 1.29.0 so 1.30.0 is covered on the first run. Toggle + history in
  Settings → Updates. Not device-tested.

- **v1.32.0 (2026-11-30), four owner asks.** **(1) "No mention of the penalty for
  trio apps when another app is launched; maybe it doesn't work."** It worked,
  but only after a swipe, within 8 s, for the first trio — and Insights showed
  one weight line and a count. The blanket version (penalise on any all-apps /
  drawer launch) was replayed on the 2026-10-21 export and is negative at every
  weight (`docs/BRAIN_IDEAS.md`, 2026-11-30 table) → **not shipped, owner to
  decide**. Shipped: every page swiped to is penalised too (`swipedTrios`),
  window 8 → 15 s, and Insights gained a "Corrections in effect" block (how it
  works + per-app points off) and a `⊖` mark in the ranking. **(2) Remove-by-
  drag failing "at the edge":** a finger over the status / navigation bar is
  over another window, so the drop reaches nobody; DRAG_ENDED now treats a
  refused, never-delivered drop that left through a remove zone as the remove.
  Diagnosis by reasoning, **unverified on-device**. **(3) Bluetooth-off
  trigger:** `btoff:<hash>` per device on ACL disconnect, generic
  `bt_disconnected` when Bluetooth is switched off; own trigger family.
  **(4) Dev updates like Upupup:** `beta_updates` switch (Settings → Updates →
  Early versions) reads all releases, pre-releases included. 1.32.0 itself went
  out as a normal release (1.31.0 has no switch to opt in with); **from the next
  one on, releases are published `--prerelease` and promoted on the owner's
  word** — see the recipe in `CLAUDE.md`. Owner must turn the switch on once.

- **v1.33.0 (2026-11-30): drawn gestures**, owner's ask ("like Vivaldi's mouse
  gestures"). A shape = its sequence of strokes in four directions
  (`gesture/DrawnGestures`, pure, 13 tests); size and position are ignored, which
  is what makes a sloppy drawing land on the intended shape. Four directions, not
  eight: diagonals were left out on purpose (a thumb is not a mouse) — add them
  only if the owner asks. Trail overlay `ui/GestureTrailView` (current stroke
  lit, caption naming the action). Settings → Gestures: recorder pad that answers
  with the clean shape, then the usual action picker; per-shape change action /
  redraw / delete. **Coexistence** (the owner uses 4 drawers on the swipe slots):
  `gesture_mode` = both (default) / swipes / drawn — see the contract in
  `CLAUDE.md`. In `both` a swipe stays a swipe until the path turns into the
  start of a defined shape; a drawer already following the finger then closes.
  Either set of bindings survives any mode change (separate keys, both backed
  up). **Unverified on-device, all of it**: the recognizer thresholds (12 dp
  hops, 40 dp minimum stroke) on a real thumb, the feel of a drawer starting to
  slide out then closing when a `→ ↓` shape turns (the owner's exact setup — if
  it is annoying, the fix is shapes that start with a vertical stroke, or the
  drawn-only mode), and the recorder dialog's layout. Shapes start on empty home
  only — not on the agenda, the trio or an open drawer.

## Environment quick facts (full detail in `CLAUDE.md`)

- Fresh shell already has `JAVA_HOME` pointed at Temurin 25; only a shell
  that predates 2026-09-08's setup needs a manual export.
- No Android emulator/device available here; all verification is
  build+test+lint+reasoning, with the owner confirming on-device afterward.
  Setting up an emulator was discussed but deferred — the owner said they'll
  handle disk cleanup for it "later," not now.
- Signing keystore is reused from the sibling `AdBlocker4Android` repo
  (gitignored, never printed). Release asset must be named exactly
  `LastLauncher.apk`, tag `vX.Y.Z` matching `versionName`.
