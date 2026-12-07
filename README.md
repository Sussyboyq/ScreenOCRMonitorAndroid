# Screen OCR Automator

A separate-install Android app built from the Screen OCR Monitor project. The original app ID remains `com.screenocr.monitor`; this app uses `com.screenocr.monitor.automator`, so both can be installed side by side.

## Preserved OCR features

- MediaProjection screen capture and ML Kit on-device OCR
- Existing multi-target OCR matching and match modes
- Existing alarms, overlay controls, and local preferences
- Existing companion app module remains separate

## User-configurable automation

Open **Automation Studio** from the main screen.

- Create any number of named sequences.
- Create OCR triggers with comma-separated phrases.
- Choose Contains, Exact, Regex, numeric greater-than, numeric less-than, or numeric-equal matching.
- Choose whether any phrase or all phrases must match.
- Configure case sensitivity, enabled state, priority, and whether normal automation resumes afterward.
- Create one optional continuous normal sequence.
- Add/edit/delete/reorder actions: Tap, Long Press, Swipe, Wait, OCR Wait, Alarm, Stop Alarm, and Stop.
- Configure repeat counts, delays, coordinates, and OCR wait timeouts.
- Coordinates are normalized to the screen (0.0 to 1.0), so they scale with display size.

### Accessibility setup

Android requires the user to explicitly enable **Screen OCR Automator input control** under Android Settings → Accessibility. The service uses Android's accessibility gesture API to dispatch configured taps and swipes. The app does not use root or attempt to bypass game protections.

The optional recorder listens for accessibility click/long-click events and scroll events from other apps. It saves normalized tap/long-press coordinates and approximates accessible scroll events as swipes. It works only when the target app exposes accessible controls. Many games draw their own touch surfaces and do not expose individual taps or raw swipe paths; for those, enter coordinates manually and configure swipes manually. The recorder does not intercept or replay every raw touchscreen motion.

### Running sequences

The OCR service feeds each recognized frame to the automation coordinator, including blank frames. This allows an enabled continuous normal sequence to start even when the screen contains no recognized text. A newly matched trigger sequence pauses a running normal sequence. Priority sequences can interrupt another triggered sequence. When a triggered sequence finishes, normal automation resumes only if that sequence's **Resume normal sequence** option is enabled. Use **Stop all automation** to pause execution and **Resume normal** to allow the continuous sequence to start again.

## Firebase

The original main app's `google-services.json` was not copied into this new app because it belongs to the old application ID. The Google Services Gradle plugin is intentionally not applied to this new app, so it starts in local mode instead of trying to initialize Firebase with the old identity. The companion module retains its own Firebase configuration. To restore cloud sync for the new main app, register `com.screenocr.monitor.automator` as a separate Android app in the Firebase project, download its matching `google-services.json`, place it at `app/google-services.json`, and apply `com.google.gms.google-services` to the app module.

## Build

The GitHub Actions workflow builds the new main APK and the companion APK. From GitHub: Actions → Build Android APK → Run workflow. Download the generated artifact after the workflow succeeds.

## Safety and compatibility

- Screen capture and Accessibility permissions are separate Android permissions and must be granted by the user.
- Android, the target app, or a game may reject or ignore injected gestures.
- Automated input may violate a game's or service's rules. Use only where permitted.
- The app does not include any hardcoded Pokémon, shiny, starter, or game-specific trigger.


## Version 1.2 changes (summary)
* New main **dashboard** (start/stop, status checklist, automation status, last OCR text, trigger history).
* **Automation Studio** list + one-screen **sequence editor** with autosave; shared `AutomationRepository` is the single source of truth (fixes recorded actions not appearing).
* **Recording** via a touch-capture overlay with pass-through replay (works on game surfaces), plus on-screen position picking.
* Runner: pausing, exact waits, OCR WAIT outcomes, cooldown, test runs, permission checks and visible errors.
* Pokémon helpers: starter presets, sound alert, optional colour-based shiny check.
* See `USER_GUIDE.md` and `TESTING_AND_STATUS.md`.
