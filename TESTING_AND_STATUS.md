# Status, testing and known limitations

Legend: **Implemented** = code written. **Build-tested** = a successful GitHub Actions run (compile + unit tests). **Device-tested** = confirmed on a real phone.
At the time of writing **nothing is build-tested or device-tested**: the code was written without access to Gradle, the Android SDK or a device. Update this table after your first Actions run.

| Area | Implemented | Build-tested | Device-tested |
|---|---|---|---|
| MediaProjection callback registered before capture | yes (already present) | pending | pending (earlier builds ran) |
| Start without any OCR word if a sequence is enabled | yes | pending | pending |
| Static screen keeps feeding automation (cached frame) | yes | pending | pending |
| Single shared sequence store (fixes recorder not showing) | yes | pending | pending |
| Touch-capture recording + pass-through replay | yes | pending | **needs device** |
| Pick position on screen | yes | pending | **needs device** |
| TAP / SWIPE / WAIT / continuous loop (existing) | preserved | pending | earlier build: worked |
| LONG PRESS, repeat, per-action pause | yes | pending | pending |
| OCR WAIT with ANY/ALL, case, timeout, poll, found/timeout outcomes | yes | pending | pending |
| Tap by label (accessibility node click) | yes | pending | pending |
| Pause / resume / Stop all, triggers, priority, cooldown | yes | pending | pending |
| Test action / Test sequence | yes | pending | pending |
| Studio: create, rename, duplicate, delete+confirm, enable, reorder | yes | pending | pending |
| Dashboard, setup checklist, history, dark/light | yes | pending | pending |
| Starter presets, sound alert on trigger | yes | pending | pending |
| Shiny colour check | yes | pending | **needs device + real game screens** |
| Unit tests (matcher, models, step text, colour profile) | written | pending | n/a |

## Not automatable here (needs a real device)
Installation and first launch, permission flows, screen capture, OCR, rotation, backgrounding/reopening, Android 16 behaviour, whether a given game accepts injected touches, accuracy of the shiny check, Home-key/return-to-app behaviour after recording or picking (Android may block an app from reopening itself; return manually if so).

## Known limitations
* Recording replays gestures slightly late; curved drags become straight; one finger only.
* Some apps/games ignore or cancel injected touches; protected screens may not be readable.
* Shiny check is colour-only; may confuse shinies with similar colours or change with backgrounds/animations.
* OCR reads text, not images, and can mis-read stylised game fonts.
* Coordinates are fractions of the screen; sequences recorded in one rotation may misalign in another.
* The OCR Settings screen keeps its earlier layout (only title/insets changed); everything else is new.
* Firebase cloud sync still needs its own `google-services.json` (see README).
