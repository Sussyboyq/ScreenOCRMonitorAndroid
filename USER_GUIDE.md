# Screen OCR Automator — User Guide

## What it does
The app reads the text on your screen (OCR) and can tap, hold, swipe and wait for you. You build **sequences** (lists of actions). A sequence either runs **all the time** (a loop) or runs **when certain words appear** on screen (for example a Pokémon's name).

## Install
1. In GitHub open **Actions → Build Android APK → Run workflow** (or push to `main`). When it finishes, download the artifact **Screen-OCR-Automator-and-Companion-APKs**.
2. Unzip it and copy `app-debug.apk` to your phone. Open it and allow "Install unknown apps" for your file manager/browser when asked.
3. No Android Studio is needed on the phone.

## One-time setup (main screen shows each item's status)
1. **Accessibility** — Android Settings → Accessibility → *Screen OCR Automator input control* → On. Required for tapping, swiping, recording and picking positions. On Android 13+ if the switch is greyed out: App info → ⋮ → *Allow restricted settings*, then try again.
2. **Notifications** — allow, so Android can show the "monitoring" notification.
3. **Screen capture** — Android asks every time you press START. Choose *Start now*. (A token is only valid once; this is an Android rule.)
4. *(Optional)* **Draw over other apps** — only for the red region box and quick buttons.

## Your first automation (tap the middle every 5 seconds)
1. Main screen → **Automation Studio** → **Create sequence**. Name it, choose *All the time*, Create.
2. **+ Add action** → Tap → leave 50% / 50% → Save.
3. **+ Add action** → Wait → 5 seconds → Save.
4. Back, then on the main screen press **START MONITORING**, choose *Start now*, open your game.
5. **Pause** freezes the current step; **STOP ALL** ends it at once. Pressing START again runs automations again.

Use **Test this sequence once** to try it safely: it starts after 5 seconds so you can switch apps.

## Recording instead of building
Open a sequence → **Start recording** → the app goes Home → open your game and play → tap **STOP** in the red bar. Each tap, long press and swipe appears as an action (with the waits between). Edit, reorder or delete them freely.
*How it works / limits:* Android doesn't let apps read other apps' touches, and games don't report taps to accessibility. While recording, a see-through layer catches your touch, saves it, then replays the same touch to the game a split second later. Curved drags become straight swipes; one finger only; some apps block injected touches (you'll see a message).

## Picking positions
In the action editor press **Pick by tapping on the screen** (or dragging, for swipes). The app goes Home, you open your game and touch the spot. Positions are percentages, so they adapt to different screens. Record and run in the same rotation.

## Actions
Tap · Long press · Swipe · Wait · **Wait for text** (match ANY/ALL phrases, capital letters, time limit, how often to look, and what to do if found / if time runs out) · Tap a button by its label (works only in apps that expose buttons) · Play / stop sound · Stop sequence. Each action can repeat and pause afterwards (Advanced).

## Words to watch for (OCR triggers)
Choose *When text appears*, type words separated by commas (`Pikachu, Charmander, Squirtle`), choose **ANY** or **ALL**. Advanced: contains / exact / pattern / number comparisons, capital letters, wait time before it can run again, high priority (may interrupt another trigger), whether to go back to the loop afterwards, play a sound.
The OCR check interval, alarm and region box are in **OCR Settings**.

## Pokémon
* **Names & starters:** type names or press *Add Pokémon starters…*. OCR must read the name the game shows, spelled the same way.
* **Shiny check (colour):** OCR can't tell a shiny from a normal Pokémon with the same name, so the app can also compare colours. In the sequence: *Pokémon shiny check* → turn on → choose the area covering only the Pokémon → with monitoring running, press *Learn this as the SHINY look* while a shiny is on screen (and optionally *…NORMAL look* with a normal one) → press *Check now* on different Pokémon to see the percentages → adjust the strictness slider.
  It is a colour fingerprint, not object recognition. It works best when the Pokémon appears in the same place and size against a similar background, and shiny colours differ clearly. **Accuracy has not been measured on real games; test before relying on it.**
* Turn on *Play a sound when it starts*, and turn off *Go back to the all-the-time sequence afterwards* if you want everything to stop once you find your Pokémon.

## Known limitations
See `TESTING_AND_STATUS.md`.
