# LastLauncher

**The last launcher you'll ever need.** A one-page Android home screen that learns your habits and puts the right app under your thumb before you even look for it.

No app drawers to organize, no pages to swipe through, no widgets to babysit. Just a clock, the three apps you're most likely to want right now, and a command bar where typing two letters launches anything.

<p align="center">
  <img src="docs/home.png" width="240" alt="LastLauncher home screen: clock, status line, the three suggested apps and the command bar">
  <img src="docs/search.png" width="240" alt="Typing two letters in the command bar lists the matching apps">
  <img src="docs/quick-math.png" width="240" alt="Quick math in the command bar: 12*7 gives 84">
  <img src="docs/settings.png" width="240" alt="LastLauncher settings categories">
</p>

<p align="center"><sub>The one-page home screen · two letters find any app · quick math in the command bar · the settings.</sub></p>

## Why it feels like the future

LastLauncher keeps a small on-device memory of *when* you open *what*: the hour, the day, the app you came from, and what your phone was doing (Bluetooth just connected? headphones plugged in? charger attached?). From that it predicts your next app:

- Plug in your headphones → your music app glows in the center.
- Connect to your car's Bluetooth → navigation is one tap away.
- Every evening you open the same reader after the same messenger → it's already waiting.

The most likely app is the big glowing button; two runners-up flank it. Everything is computed on your phone with a few milliseconds of math over a tiny SQLite table. **Nothing ever leaves your device.**

## Features

- 🧠 **Launcher memory** — on-device prediction from time of day, weekday rhythm, app-to-app sequences, and context triggers (Bluetooth, headphones, charging, joining/leaving Wi-Fi, losing/regaining signal, starting to move — via the ultra-low-power significant-motion sensor, never the raw accelerometer). Optionally it can tell home from office by Wi-Fi *network*: the name is stored only as a salted hash that nothing outside the app can reproduce (needs precise location). Bluetooth works the same way per *device*: the car, the headphones and a watch are three different triggers, each remembered only as a salted hash of the device's address. What was learned before the launcher could tell networks and devices apart keeps counting. A device *disconnecting* (leaving the car, taking the headphones off, switching Bluetooth off) is a trigger too. It also learns from your corrections: swipe the suggestions away and open something else within seconds, and the wrongly-shown apps — the first trio and every page you swiped past — take a lasting, context-aware penalty while the app you reached for gets extra credit — swiping just to play changes nothing, and *How suggestions work* lists the apps currently paying for a correction. Apps you open about once a day (a gym pass, the Play Store) stop being proposed for the rest of the day once you've used them, and the pages behind the trio (swipe it sideways) put the apps you tend to open *at this hour* first — a nightly video app reaches the first swipe instead of rank 13. The whole learning history can be exported as a JSON file from settings for your own analysis (each launch also carries a small ambient snapshot — Do Not Disturb, charging, next alarm, Wi-Fi, Bluetooth audio — recorded for that offline analysis only).
- 📌 **Drop-to-pin slot** — drag any app toward the circle that appears above the trio and drop it: it stays pinned there for a few hours (duration, manual pick, and a rotating multi-app mode in settings). When the slot — or the new-app spotlight opposite — holds several apps, swipe it to turn to the next one right away (left or up = next, right or down = back) instead of waiting for the rotation. The slot leans toward your finger as the drag approaches, and slides in past an open drawer so it is always reachable.
- ✋ **Lift anything** — long-press any app anywhere (suggestions, search results, the spotlight, the pin slot, a drawer) to pick it up: let go in place for its menu, or carry it. Carried out of the app list or search results, the list steps aside and the home screen shows through, so the pin slot and drawers are right where you expect them. Nearing a screen edge opens that side's drawer to receive it; carrying a drawer or pinned app to the top or bottom of the screen reveals a **remove** band — drop there to take it out of the drawer or unpin it.
- ⌨️ **Command bar with modes** — the wheel on its left cycles **Smart · Apps · Settings · Ask**. Smart mode launches apps *and* jumps to settings by name (`wifi` → Wi‑Fi settings, no prefix), does quick math (`12*7` → tap to copy) and opens URLs; a `>` prefix forces the quick-action palette. Long or question-like text is handed to your assistant app as shared text (Gemini, or whichever assistant the phone is set to), falling back to a web search carrying the question when the assistant takes no text. App search even matches package keywords (`music` finds Spotify).
- 🖐️ **Configurable edge gestures** — one- and two-finger swipes on each side (`>`, `>>`, `<`, `<<` in the launcher's CLI notation), each mappable to any action or app. Monospace hints on the screen edges travel the way you should swipe, fading in and out as they cycle.
- ✍️ **Drawn gestures** — trace a shape of straight strokes on the empty home screen (`↓ →`, `↑ ↓`, `→ ↓ ←`…) to run any action, open an app or pull out a drawer, the way mouse gestures work in a desktop browser. Only the order of the directions counts, never the size or the place. The trail stays on screen with the stroke under your finger lit up, and a caption names what the shape will do before you lift. In *Settings → Gestures* you draw a shape, the launcher shows the clean version it read, and you bind it. *Gesture style* decides how they live with the swipes: both together (a straight swipe stays a swipe, a path that turns is a drawn gesture), swipes only, or drawn gestures only (one-stroke shapes included) — switching never erases either set.
- 🗄️ **Wheel app drawers** — create several named drawers (each with its own apps) and bind any of them to an edge swipe. Background-less and non-modal: apps trace a half-circle arc (first and last hugging the edge, the middle one bulging toward the screen center) that always fills the drawer's height — few apps spread out, many roll like a wheel on vertical drags. Opening rolls the icons in from the bottom. Both edges can be open at once, and the clock, command bar and gestures stay usable while they are. Close with a tap on empty space, a swipe toward the edge, or back.
- 🎯 **Notification-aware suggestions** — apps with unread notifications get a capped boost in the guessed trio, so what demands attention is one tap away without drowning your habits.
- 🌤️ **Weather by the clock** *(opt-in)* — a tap-to-open weather chip, beside the clock or under the date, configurable in units (°C/°F) and what it shows (icon, temperature, or both). An optional **living clock** tints the clock's glow with the sky — golden sun, steel-blue rain, violet storms — as a static effect with zero battery cost. Uses your approximate last-known location and a key-less service (Open-Meteo), refreshed hourly; off by default.
- 🧭 **Transparent brain** — *Settings → How suggestions work* shows a live terminal-style report of the engine: its signal weights, how much data it keeps (and the database's size on disk, also available as a status-line field), the current context, and the live top-10 ranking. It also **grades itself**: a live hit-rate (how often the trio contained what you actually launched, plus a confidence-reliability table) and a **backtest** that replays your whole history walk-forward and scores the engine against frequency-only and recency-only baselines. Long-press any app to **boost** it in the suggestions, or to **never suggest** it (it stays in search and lists); long-press a home-screen element to jump straight to its settings.
- 🎵 **Now-playing controls** — while music plays (or pauses), a compact terminal-style player line appears under the clock: `♪ artist — title` with previous/play-pause/next, tap the title to open the app. Since the row already covers it, the playing app politely steps out of the suggestion trio. Uses the same notification access as badges; can be turned off.
- 🔔 **Notification bubbles & message ticker** *(opt-in)* — a count bubble on app icons for unread notifications, and an optional ticker under the clock that cycles your unread messages one at a time, fading between them. Reads notifications on-device only; nothing is stored or sent.
- 🖥️ **Customizable CLI status line** — an optional terminal-style readout under the date; pick which fields show: battery, network (optionally with the Wi-Fi name — `wifi:Home`), Bluetooth audio connected (`bt`), ringer / do-not-disturb state (`vib` / `mute` / `dnd`, nothing when normal), next alarm, a countdown to your next calendar event (`▸ 1h20 Dentist`, from the agenda's cache), apps launched today, free storage, free RAM, launcher memory size and uptime — plus four readouts from the brain itself: the live hit rate of the trio (`◎ 71%`), how much it remembers (`⌘ 4.8k·58d`), the context trigger in effect (`⚡ bt`, only while one is) and how many apps are resting under once-a-day satiation (`☾ 2`). Every field is read on resume and the minute tick — no polling, no sensors — and taps through to its settings screen (the brain ones to *How suggestions work*).
- 📅 **Agenda stream** — your next calendar events as quiet terminal lines under the status line: the next one leads in the accent color with a live countdown, later days get a `┄ tomorrow` separator, a trip or a three-day event shows up on every day it covers (`day 2/5`), and the whole stream scrolls through the days ahead (3/7/14, configurable). Tap an event to unfold it in place — the location is one tap from navigation — or long-press to open it in your calendar app. Choose which calendars appear, or flip on *Show only on gesture* and bind **Agenda** to an edge swipe to summon it on demand. A same-day birthday or holiday never gets lost behind a later timed event either — pick how the two share the spotlight (highlight both, give all-day its own marker, or let whichever is soonest win). Read-only; events never leave the phone.
- 👆 **Double-tap to lock** the screen (tiny accessibility service, never reads screen content)
- 📲 **One page, zero friction** — swipe up for all apps (keyboard opens with it), swipe down for notifications (two fingers for quick settings), long-press for settings
- ⌨️ **Keyboard always ready — agenda included** — with the keyboard up, the clock line shrinks to make room (setting, on by default), the agenda gives a few lines back to your three apps when the screen is short, and hints and floating slots move up with them. Nothing overlaps, nothing hides behind the keyboard.
- ✦ **Assistant button** — summons Gemini / Google Assistant from the command bar
- 🕶️ **Futuristic glass UI** over your wallpaper — accent colors, wallpaper dimming, subtle animations (all optional)
- 🎨 **Icon packs** — *Settings → Appearance → Icon pack* lists packs installed on the phone (the usual ADW, Nova, and GO theme format). Mapped apps take the pack icon; calendar apps can change with the date; apps the pack does not name keep a system icon, composed with the pack's background, mask, and overlay when it provides them.
- 🚀 **Starter picks** — on first run, choose your go-to apps (smart guesses pre-checked); they fill the suggestion slots until the launcher has learned your habits, and become a static-favorites mode if you turn predictions off
- 🕐 **Clock tap** opens the clock app — or any app you choose in settings
- 🫥 **Hidden apps**, app info / uninstall on long-press, web-search fallback when nothing matches
- 📰 **What's new after updates** — a short popup lists the changes of every version you installed (skipped ones too); switch it off in *Settings → Updates*.
- 🔄 **Auto-updates** straight from GitHub releases — checked once a day, downloaded on Wi-Fi, installed after your tap
- 💾 **Export/import your settings** — *Settings → General → Export settings* saves a file with your gestures, drawers, appearance and everything else; share it straight to Google Drive, email, or wherever from the standard share sheet. *Import settings* reads it back — handy when moving to a new phone. Only settings, never usage history; nothing is uploaded by the app itself, you choose where it goes.
- 🪶 **Lightweight & battery-friendly** — a single ~1.8 MB APK, no background services, no wakelocks, no trackers, no network calls except the update check

## Install (the simple way)

1. On your phone, open [the latest release](https://github.com/Purgator/LastLauncher/releases/latest) and download **`LastLauncher.apk`**.
2. Open the downloaded file. If Android asks, allow your browser to *install unknown apps* (Settings does this in two taps — it's the normal flow for apps outside the Play Store).
3. Open LastLauncher, long-press an empty area → **Settings** → **Set as default launcher**.
4. Optional but recommended: enable **double-tap to lock** — the app guides you to the accessibility toggle it needs.

That's it. Give it a few days of normal use and the suggestions start feeling telepathic. Updates arrive by themselves.

### Good to know

- **Privacy:** launch history stays in a local database. You can wipe it anytime (*Settings → Forget everything learned*) or turn predictions off entirely.
- The Bluetooth permission is only used to notice "a device just connected" as a prediction signal. Deny it and everything else still works.
- Requires Android 8.0 (API 26) or newer.

## For developers

### Build

```bash
git clone https://github.com/Purgator/LastLauncher.git
cd LastLauncher
# point local.properties at your Android SDK (API 34), e.g.:
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # unit tests
./gradlew lintDebug            # lint
```

Requirements: JDK 21 or 25 (25 LTS is what CI-less local builds use here; JDK 26 is not yet
supported by the Android toolchain), Android SDK platform 34 + build-tools 34.0.0. Gradle
9.5.1 / AGP 8.13.2 / Kotlin 2.2.21 come via the wrapper. On Windows, escape the drive colon
in `local.properties` (`sdk.dir=C\:/path/to/android-sdk`) or lint fails with PropertyEscape.

### Release signing

`assembleRelease` signs automatically when a `keystore.properties` file exists at the repo root (it is gitignored):

```properties
storeFile=release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

Without it, the release build is unsigned. Auto-update relies on Android's same-signature rule, so released APKs must always be signed with the same key.

### Architecture (single module, ~15 classes, no third-party runtime deps)

| Package | Role |
|---|---|
| `apps/` | `AppRepository` — in-memory app catalog, icon cache warm-up, fuzzy search; `IconPacks` applies an installed icon pack |
| `predict/` | The launcher memory: `UsageDb` (pruned SQLite log), `PredictionEngine` (recency-decayed frequency × time affinity × transitions × context triggers), `ContextSignals` (Bluetooth / headset / charger receivers) |
| `lock/` | `LockService` — accessibility service for lock-screen & notification-shade global actions |
| `update/` | `UpdateManager` (GitHub releases check, throttled, Wi-Fi-only download) + `ApkInstaller` (PackageInstaller session with installer-intent fallback) |
| `settings/` | `Prefs` + `SettingsActivity` (PreferenceFragmentCompat) |
| root | `MainActivity` — the one-page home screen; `LauncherApp` — wiring |

Design rules: everything heavier than a map lookup runs off the main thread; the UI thread only reads immutable snapshots. No coroutines, no DI framework, no Compose — plain Views keep the APK under 2 MB and cold start instant.

### Releasing a new version

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. `./gradlew assembleRelease`
3. Publish the APK as a release asset named exactly **`LastLauncher.apk`** with tag `vX.Y.Z`:
   ```bash
   cp app/build/outputs/apk/release/app-release.apk LastLauncher.apk
   gh release create vX.Y.Z LastLauncher.apk --title "..." --notes "..."
   ```
   Installed apps pick it up within a day (checks are throttled to daily and downloads happen on unmetered networks).

## License

[GNU General Public License v3.0 or later](LICENSE) (`GPL-3.0-or-later`)
