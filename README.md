# Rig

A floating robot assistant for Android. Rig sits on top of your other apps; tap him to chat with Claude.

## What v0.1 does

- Draggable floating Rig bubble over any app
- Tap to open a chat panel, tap again or Close to hide it
- Animations: idle, listening (panel open), thinking (waiting on Claude)
- Conversation memory for the current session (last 20 messages)

Not built yet: looking at the screen, voice input.

## Build

**Without a computer (GitHub Actions):** push this folder to a GitHub repo. The "Build APK" workflow runs on every push; download `rig-debug-apk` from the run's Artifacts and install the APK on your phone.

**With Android Studio:** open the folder, let it sync, press Run.

**Command line:** with Gradle 8.7+ and the Android SDK installed, run `gradle assembleDebug`.

## First run

1. Open Rig, paste your Claude API key (from console.anthropic.com), tap Save.
2. Tap "Allow Rig over other apps" and turn the permission on.
3. Tap "Start Rig".

## Notes

- The API key is stored in the app's private preferences, unencrypted. Fine for a personal build; don't ship it this way.
- The model name is editable on the main screen if the default is rejected.
